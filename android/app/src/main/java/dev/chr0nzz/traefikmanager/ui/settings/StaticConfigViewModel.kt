package dev.chr0nzz.traefikmanager.ui.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.ApiForm
import dev.chr0nzz.traefikmanager.data.model.HeaderStrategy
import dev.chr0nzz.traefikmanager.data.model.LogForm
import dev.chr0nzz.traefikmanager.data.model.ObservabilityForm
import dev.chr0nzz.traefikmanager.data.model.ProvidersForm
import dev.chr0nzz.traefikmanager.data.model.StaticEntries
import dev.chr0nzz.traefikmanager.data.model.SystemForm
import dev.chr0nzz.traefikmanager.data.model.TransportTlsGate
import dev.chr0nzz.traefikmanager.data.repo.StaticConfigRepository
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class StaticConfigUiState(
    val closed: Boolean = false,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val restarting: Boolean = false,
    val path: String = "",
    val loadError: UiText? = null,
    val saveError: UiText? = null,
    val message: UiText? = null,
    val restartPending: Boolean = false,
    val staged: String = "",
    val parsed: JsonObject? = null,
    val pending: Boolean = false,
    val busy: Boolean = false,
    val traefikVersion: String? = null,
    val traefik38: Boolean = false,
    val transportTlsGate: TransportTlsGate = TransportTlsGate(),
) {
    val headerStrategy: HeaderStrategy get() = HeaderStrategy.forVersion(traefikVersion)
    val supportsGlobalAlias: Boolean get() = HeaderStrategy.supportsGlobal(traefikVersion)
    val entrypoints: List<Pair<String, JsonObject>> get() = StaticEntries.entrypoints(parsed)
    val resolvers: List<Pair<String, JsonObject>> get() = StaticEntries.resolvers(parsed)
    val plugins: List<Triple<String, String, Boolean>> get() = StaticEntries.plugins(parsed)
    val providers: ProvidersForm get() = ProvidersForm.read(parsed?.get("providers") as? JsonObject)
    val otherProviders: List<String> get() = ProvidersForm.others(parsed?.get("providers") as? JsonObject)
    val api: ApiForm get() = ApiForm.read(parsed)
    val log: LogForm get() = LogForm.read(parsed)
    val observability: ObservabilityForm get() = ObservabilityForm.read(parsed)
    val system: SystemForm get() = SystemForm.read(parsed)
}

@HiltViewModel
class StaticConfigViewModel @Inject constructor(
    private val repository: StaticConfigRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(StaticConfigUiState())
    val state: StateFlow<StaticConfigUiState> = _state.asStateFlow()

    val content = TextFieldState()

    private var original: String = ""

    val dirty: Boolean get() = content.text.toString() != original

    private val server = viewModelScope.async { repository.server() }

    init {
        load()
        viewModelScope.launch {
            repository.awaitLeft(server.await())
            _state.update { it.copy(closed = true) }
        }
    }

    fun load() {
        _state.update { it.copy(loading = true, loadError = null) }
        viewModelScope.launch {
            val version = async { repository.traefikVersion() }
            val supports38 = async { repository.supports38() }
            val tlsGate = async { repository.transportTlsGate() }
            runCatching { repository.read() }.fold(
                onSuccess = { doc ->
                    val traefikVersion = version.await()
                    val traefik38 = supports38.await()
                    val transportTlsGate = tlsGate.await()
                    original = doc.raw
                    content.setTextAndPlaceCursorAtEnd(doc.raw)
                    _state.update {
                        it.copy(
                            loading = false,
                            path = doc.path,
                            staged = doc.raw,
                            parsed = doc.parsed,
                            pending = false,
                            loadError = null,
                            traefikVersion = traefikVersion,
                            traefik38 = traefik38,
                            transportTlsGate = transportTlsGate,
                        )
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            loading = false,
                            loadError = UiText.failure(throwable, R.string.static_error_load),
                        )
                    }
                },
            )
        }
    }

    fun discard() {
        content.setTextAndPlaceCursorAtEnd(original)
        _state.update { it.copy(saveError = null) }
        load()
    }

    fun applySection(
        section: String,
        action: String,
        name: String = "",
        oldName: String = "",
        data: JsonObject = JsonObject(emptyMap()),
        onDone: (UiText?) -> Unit = {},
    ) {
        val currentRaw = content.text.toString().ifBlank { _state.value.staged }
        _state.update { it.copy(busy = true, saveError = null) }
        viewModelScope.launch {
            runCatching {
                repository.applySection(section, action, name, oldName, data, currentRaw)
            }.fold(
                onSuccess = { response ->
                    content.setTextAndPlaceCursorAtEnd(response.raw)
                    _state.update {
                        it.copy(
                            busy = false,
                            staged = response.raw,
                            parsed = response.parsed,
                            pending = true,
                        )
                    }
                    onDone(null)
                },
                onFailure = { throwable ->
                    val message = UiText.failure(throwable, R.string.static_error_apply)
                    _state.update { it.copy(busy = false) }
                    onDone(message)
                },
            )
        }
    }

    fun save() {
        if (_state.value.saving) return
        val body = content.text.toString()
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            runCatching { repository.write(body, server.await()) }.fold(
                onSuccess = {
                    original = body
                    _state.update {
                        it.copy(
                            saving = false,
                            restartPending = true,
                            pending = false,
                            staged = body,
                            message = UiText.of(R.string.static_saved),
                        )
                    }
                    load()
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(saving = false, saveError = UiText.failure(throwable, R.string.static_error_save))
                    }
                },
            )
        }
    }

    fun restart() {
        _state.update { it.copy(restarting = true) }
        viewModelScope.launch {
            runCatching {
                repository.stillOn(server.await())
                repository.restart()
            }.fold(
                onSuccess = {
                    _state.update {
                        it.copy(restarting = false, restartPending = false, message = UiText.of(R.string.common_traefik_restarted))
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(restarting = false, message = UiText.failure(throwable, R.string.common_error_restart))
                    }
                },
            )
        }
    }

    fun dismissRestart() = _state.update { it.copy(restartPending = false) }

    fun consumeMessage() = _state.update { it.copy(message = null) }
}
