package dev.chr0nzz.traefikmanager.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.AgentCompose
import dev.chr0nzz.traefikmanager.data.model.AgentConfig
import dev.chr0nzz.traefikmanager.data.model.ConfirmAction
import dev.chr0nzz.traefikmanager.data.model.ConfirmRefusal
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.repo.ServerEntry
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class IssuedKey(
    val agentName: String,
    val key: String,
    val rotated: Boolean,
)

data class ServersUiState(
    val loading: Boolean = true,
    val servers: List<ServerEntry> = emptyList(),
    val activeId: String? = null,
    val busy: Boolean = false,
    val issuedKey: IssuedKey? = null,
    val message: UiText? = null,
    val confirmPrompt: ConfirmPrompt? = null,
) {
    val agents: List<ServerEntry> get() = servers.filterNot { it.isHost }
}

@HiltViewModel
class ServersViewModel @Inject constructor(
    private val repository: ServersRepository,
    private val serverScope: ServerScope,
) : ViewModel() {

    private val _state = MutableStateFlow(ServersUiState())
    val state: StateFlow<ServersUiState> = _state.asStateFlow()

    private val gate = ConfirmGate<UiText>()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = it.servers.isEmpty()) }
        viewModelScope.launch {
            repository.confirmCapability()?.let { gate.capability = it }
            runCatching { repository.servers() }.fold(
                onSuccess = { servers ->
                    val cleared = repository.reconcileActive(servers.mapNotNull { it.agent })
                    _state.update {
                        it.copy(
                            loading = false,
                            servers = servers,
                            activeId = serverScope.activeAgentId.value,
                            message = if (cleared) {
                                UiText.of(R.string.servers_switched_to_host)
                            } else {
                                it.message
                            },
                        )
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(loading = false, message = UiText.failure(throwable, R.string.servers_error_load))
                    }
                },
            )
        }
    }

    fun add(name: String, url: String) = guarded(ConfirmAction.AGENT_CREATE) { confirmation ->
        val key = repository.create(name, url, confirmation)
        _state.update {
            it.copy(issuedKey = key?.let { raw -> IssuedKey(name.trim(), raw, rotated = false) })
        }
        UiText.of(R.string.servers_added, name.trim())
    }

    fun rename(id: String, name: String) = mutate {
        repository.update(id, mapOf("name" to JsonPrimitive(name.trim())))
        UiText.of(R.string.servers_renamed, name.trim())
    }

    fun delete(entry: ServerEntry) {
        val id = entry.id ?: return _state.update { it.copy(message = UiText.of(R.string.servers_error_host_remove)) }
        guarded(ConfirmAction.AGENT_DELETE) { confirmation ->
            repository.delete(id, confirmation)
            UiText.of(R.string.servers_removed, entry.name)
        }
    }

    fun rotateKey(entry: ServerEntry) {
        val id = entry.id ?: return _state.update { it.copy(message = UiText.of(R.string.servers_error_host_key)) }
        guarded(ConfirmAction.AGENT_ROTATE_KEY) { confirmation -> rotated(entry, id, confirmation) }
    }

    fun confirm(password: String, code: String) {
        val (block, confirmation) = gate.take(password, code) ?: return
        _state.update { it.copy(confirmPrompt = null) }
        mutate { block(confirmation) }
    }

    fun cancelConfirm() {
        gate.clear()
        _state.update { it.copy(confirmPrompt = null) }
    }

    private fun guarded(action: String, block: suspend (Confirmation?) -> UiText) {
        val prompt = gate.start(action, block)
        if (prompt != null) {
            _state.update { it.copy(confirmPrompt = prompt) }
        } else {
            mutate { block(null) }
        }
    }

    private suspend fun rotated(
        entry: ServerEntry,
        id: String,
        confirmation: Confirmation?,
    ): UiText {
        val key = repository.rotateKey(id, confirmation)
        _state.update { it.copy(issuedKey = IssuedKey(entry.name, key, rotated = true)) }
        return UiText.of(R.string.servers_key_rotated)
    }

    fun composeFor(entry: ServerEntry, key: String?): String {
        val agent = entry.agent
        val config = AgentConfig(
            id = agent?.id.orEmpty(),
            name = entry.name,
            url = entry.url,
            certResolver = agent?.certResolver.orEmpty(),
            crowdsecLapiUrl = agent?.crowdsecLapiUrl.orEmpty(),
            domains = agent?.domains.orEmpty(),
        )
        return AgentCompose.compose(config, key)
    }

    fun dismissKey() = _state.update { it.copy(issuedKey = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun mutate(block: suspend () -> UiText) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { block() }.fold(
                onSuccess = { message ->
                    gate.clear()
                    _state.update { it.copy(busy = false, message = message) }
                    load()
                },
                onFailure = { throwable ->
                    val prompt = (throwable as? ConfirmRefusal)?.let(gate::refused)
                    if (prompt == null) gate.clear()
                    _state.update {
                        if (prompt != null) {
                            it.copy(busy = false, confirmPrompt = prompt)
                        } else {
                            it.copy(busy = false, message = UiText.failure(throwable, R.string.servers_error_generic))
                        }
                    }
                },
            )
        }
    }
}
