package dev.chr0nzz.traefikmanager.ui.services

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.ServiceHealth
import dev.chr0nzz.traefikmanager.data.model.ServiceProtocol
import dev.chr0nzz.traefikmanager.data.model.ServiceRow
import dev.chr0nzz.traefikmanager.data.model.ServiceEnvelope
import dev.chr0nzz.traefikmanager.data.model.ServiceRows
import dev.chr0nzz.traefikmanager.data.model.TraefikService
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.InUseException
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

enum class ServiceStatusFilter(@StringRes val label: Int) {
    All(R.string.common_all),
    Success(R.string.services_health_ok),
    Warnings(R.string.services_filter_warnings),
    Errors(R.string.services_errors_title),
}

data class BlockedDelete(
    val name: String,
    val reason: UiText,
    val routers: List<String>,
    val parents: List<String>,
    val row: ServiceRow,
)

data class ServiceMove(val from: String, val to: String?)

data class ServicesUiState(
    val server: ApiState.Ready? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val services: List<ServiceRow> = emptyList(),
    val reachable: Boolean = true,
    val query: String = "",
    val status: ServiceStatusFilter = ServiceStatusFilter.All,
    val protocol: ServiceProtocol? = null,
    val provider: String? = null,
    val error: UiText? = null,
    val authorable: Boolean = false,
    val raw: Map<String, TraefikService> = emptyMap(),
    val editing: ServiceDraft? = null,
    val editor: Int = 0,
    val editError: UiText? = null,
    val editRefusals: Int = 0,
    val busy: Boolean = false,
    val pendingDelete: ServiceRow? = null,
    val blockedDelete: BlockedDelete? = null,
    val message: UiText? = null,
    val moved: ServiceMove? = null,
) {
    val protocols: List<ServiceProtocol>
        get() = ServiceProtocol.entries.filter { proto -> services.any { it.proto == proto } }

    val providers: List<String>
        get() = services.map { it.provider }.distinct().sorted()

    val filtersActive: Boolean
        get() = status != ServiceStatusFilter.All || protocol != null || provider != null

    val visible: List<ServiceRow>
        get() {
            val needle = query.trim().lowercase()
            return services.filter { service ->
                val matchesQuery = needle.isEmpty() || service.name.lowercase().contains(needle)
                val matchesStatus = when (status) {
                    ServiceStatusFilter.All -> true
                    ServiceStatusFilter.Success -> service.health == ServiceHealth.Ok
                    ServiceStatusFilter.Warnings -> service.health == ServiceHealth.Warning
                    ServiceStatusFilter.Errors -> service.health == ServiceHealth.Error
                }
                val matchesProtocol = protocol == null || service.proto == protocol
                val matchesProvider = provider == null || service.provider == provider
                matchesQuery && matchesStatus && matchesProtocol && matchesProvider
            }
        }

    val backendsUp: Int get() = services.sumOf { it.backendsUp }

    val backendsTotal: Int get() = services.sumOf { it.backendsTotal }
}

@HiltViewModel
class ServicesViewModel @Inject constructor(
    private val repository: ServicesRepository,
    private val serverScope: ServerScope,
) : ViewModel() {

    private val _state = MutableStateFlow(ServicesUiState())
    val state: StateFlow<ServicesUiState> = _state.asStateFlow()

    val queryState = TextFieldState()

    private var editors = 0
    private var editedKey = ""
    private var visits = 0

    init {
        val cached = repository.cached()
        if (cached != null) {
            _state.update {
                it.copy(
                    loading = false,
                    services = ServiceRows.from(cached),
                    reachable = cached.reachable,
                )
            }
        }
        load(initial = cached == null)
        watchServerChanges()
    }

    private fun rawByName(envelope: ServiceEnvelope): Map<String, TraefikService> =
        envelope.http.associateBy { it.name.substringBefore('@') }

    fun refresh() = load(initial = false)

    fun startCreate() {
        val editor = ++editors
        _state.update { it.copy(editing = ServiceDraft(), editor = editor, editError = null, editRefusals = 0) }
        showStreamBody()
    }

    fun startEdit(row: ServiceRow) {
        if (!_state.value.authorable) return
        val definition = _state.value.raw[row.shortName] ?: return
        val editor = ++editors
        editedKey = row.key
        _state.update {
            it.copy(editing = ServiceDraft.of(row.name, definition), editor = editor, editError = null, editRefusals = 0)
        }
        showStreamBody()
    }

    private fun showStreamBody() {
        viewModelScope.launch {
            if (!repository.supports38()) return@launch
            _state.update { it.copy(editing = it.editing?.copy(streamBodyShown = true)) }
        }
    }

    fun onDraftChange(draft: ServiceDraft) = _state.update { it.copy(editing = draft) }

    fun cancelEdit() = _state.update { it.copy(editing = null, editError = null) }

    fun askDelete(row: ServiceRow?) = _state.update { it.copy(pendingDelete = row) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun consumeMove() = _state.update { it.copy(moved = null) }

    fun save() {
        val server = _state.value.server ?: return
        if (_state.value.busy) return
        val draft = _state.value.editing ?: return
        val problem = draft.problem()
        if (problem != null) {
            _state.update { it.copy(editError = problem, editRefusals = it.editRefusals + 1) }
            return
        }
        val editor = _state.value.editor
        val visit = visits
        val from = editedKey
        _state.update { it.copy(busy = true, editError = null) }
        viewModelScope.launch {
            val result = runCatching { repository.save(draft.payload(), server) }
            _state.update {
                val current = if (visit == visits) it.copy(busy = false) else it
                val open = visit == visits && it.editing != null && it.editor == editor
                result.fold(
                    onSuccess = { name ->
                        if (visit != visits) return@fold current
                        current.copy(
                            editing = it.editing.takeUnless { open },
                            message = UiText.of(R.string.services_saved, name),
                        )
                    },
                    onFailure = { throwable ->
                        val problem = UiText.failure(throwable, R.string.services_error_save)
                        if (open) {
                            current.copy(editError = problem, editRefusals = it.editRefusals + 1)
                        } else {
                            current.copy(message = UiText.join(listOf(UiText.Raw(draft.name.trim()), problem), ": "))
                        }
                    },
                )
            }
            if (result.isSuccess && repository.isOn(server)) {
                val name = result.getOrThrow()
                load(initial = false) { rows ->
                    ServiceMove(from, rows.singleOrNull { it.proto == ServiceProtocol.Http && it.provider == "file" && it.shortName == name }?.key)
                        .takeUnless { draft.adding || draft.originalName == name }
                }
            }
        }
    }

    fun delete(row: ServiceRow, force: Boolean = false) {
        val server = _state.value.server ?: return
        if (_state.value.busy) return
        _state.update { it.copy(pendingDelete = null, blockedDelete = null, busy = true) }
        viewModelScope.launch {
            runCatching { repository.delete(row.shortName, server, force) }.fold(
                onSuccess = {
                    _state.update { it.copy(busy = false, message = UiText.of(R.string.services_deleted, row.shortName), moved = ServiceMove(row.key, null)) }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    if (throwable is InUseException) {
                        _state.update {
                            if (it.server?.place != server.place) return@update it
                            it.copy(
                                busy = false,
                                blockedDelete = BlockedDelete(
                                    name = row.shortName,
                                    reason = throwable.reason,
                                    routers = throwable.routers,
                                    parents = throwable.parents,
                                    row = row,
                                ),
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(busy = false, message = UiText.failure(throwable, R.string.services_error_delete))
                        }
                    }
                },
            )
        }
    }

    fun dismissBlockedDelete() = _state.update { it.copy(blockedDelete = null) }

    fun setOwnership(row: ServiceRow, adopt: Boolean) {
        val server = _state.value.server ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { repository.setOwnership(row.shortName, adopt, server) }.fold(
                onSuccess = { owned ->
                    _state.update {
                        it.copy(
                            busy = false,
                            message = UiText.of(
                                if (owned) R.string.services_now_managed else R.string.services_no_longer_managed,
                                row.shortName,
                            ),
                        )
                    }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(busy = false, message = UiText.failure(throwable, R.string.services_error_ownership))
                    }
                },
            )
        }
    }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    fun onStatusChange(value: ServiceStatusFilter) = _state.update { it.copy(status = value) }

    fun onProtocolChange(value: ServiceProtocol?) = _state.update { it.copy(protocol = value) }

    fun onProviderChange(value: String?) = _state.update { current ->
        current.copy(provider = if (current.provider == value) null else value)
    }

    fun clearFilters() = _state.update {
        it.copy(status = ServiceStatusFilter.All, protocol = null, provider = null)
    }

    fun applyDeepLink(status: String?, provider: String?) {
        if (status == null && provider == null) return
        _state.update { current ->
            current.copy(
                status = when (status) {
                    "success" -> ServiceStatusFilter.Success
                    "warning" -> ServiceStatusFilter.Warnings
                    "error" -> ServiceStatusFilter.Errors
                    else -> current.status
                },
                provider = provider ?: current.provider,
            )
        }
    }

    private fun load(initial: Boolean, move: (List<ServiceRow>) -> ServiceMove? = { null }) {
        _state.update { it.copy(loading = initial, refreshing = !initial, error = null) }
        viewModelScope.launch {
            val server = repository.server()
            val result = runCatching { repository.load(server) }
            if (!repository.isOn(server)) return@launch
            result.fold(
                onSuccess = { envelope ->
                    val rows = ServiceRows.from(envelope)
                    _state.update {
                        it.copy(
                            moved = move(rows) ?: it.moved,
                            server = server,
                            loading = false,
                            refreshing = false,
                            services = rows,
                            raw = rawByName(envelope),
                            authorable = true,
                            reachable = envelope.reachable,
                            error = null,
                        )
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = describeFailure(throwable),
                        )
                    }
                },
            )
        }
    }

    private fun describeFailure(throwable: Throwable): UiText {
        val detail = (throwable as? LocalizedException)?.text
            ?: UiText.messageOr(throwable.message ?: throwable::class.simpleName, R.string.common_error_unknown)
        return when (throwable) {
            is kotlinx.serialization.SerializationException -> UiText.of(R.string.services_error_unreadable, detail)
            else -> detail
        }
    }

    private fun watchServerChanges() {
        viewModelScope.launch {
            serverScope.generation.drop(1).collect {
                visits++
                _state.value = ServicesUiState()
                load(initial = true)
            }
        }
    }
}
