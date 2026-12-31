package dev.chr0nzz.traefikmanager.ui.dashboard

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.LauncherApp
import dev.chr0nzz.traefikmanager.data.model.RouteOverride
import dev.chr0nzz.traefikmanager.data.repo.LauncherRepository
import dev.chr0nzz.traefikmanager.data.repo.LauncherSnapshot
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class LauncherUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val snapshot: LauncherSnapshot = LauncherSnapshot(),
    val editing: LauncherApp? = null,
    val settingsOpen: Boolean = false,
    val message: UiText? = null,
) {
    val density: LauncherDensity
        get() = if (snapshot.density == "icons") LauncherDensity.Icons else LauncherDensity.List

    val ready: Boolean get() = !loading || snapshot.groups.isNotEmpty()
}

@HiltViewModel
class LauncherViewModel @Inject constructor(
    private val repository: LauncherRepository,
    serverScope: ServerScope,
    routesRepository: RoutesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(LauncherUiState())
    private val writes = Mutex()
    private var waiting = 0
    private var failed: UiText? = null
    val state: StateFlow<LauncherUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.snapshot.collect { cached ->
                _state.update { current ->
                    val next = cached ?: LauncherSnapshot()
                    current.copy(
                        loading = current.loading && next.groups.isEmpty(),
                        snapshot = next.copy(density = next.density.ifEmpty { current.snapshot.density }),
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.density.collect { value ->
                _state.update { it.copy(snapshot = it.snapshot.copy(density = value)) }
            }
        }
        load()
        viewModelScope.launch { serverScope.generation.drop(1).collect { load() } }
        viewModelScope.launch { routesRepository.changes.drop(1).collect { load() } }
    }

    fun refresh() = load()

    fun edit(app: LauncherApp?) = _state.update { it.copy(editing = app) }

    fun openSettings(open: Boolean) = _state.update { it.copy(settingsOpen = open) }

    fun consumeMessage() {
        failed = null
        _state.update { it.copy(message = null) }
    }

    private fun load() {
        _state.update { it.copy(loading = it.snapshot.groups.isEmpty()) }
        viewModelScope.launch {
            runCatching { repository.refresh() }
            _state.update { it.copy(loading = false) }
        }
    }

    fun setDensity(density: LauncherDensity) = write(UiText.of(R.string.dashboard_saved_layout)) { shown ->
        repository.setDensity(if (density == LauncherDensity.Icons) "icons" else "list", shown.server)
    }

    fun saveOverride(routeId: String, override: RouteOverride) = write(UiText.of(R.string.dashboard_saved_card), closes = routeId) { shown ->
        repository.saveOverride(shown, routeId, override)
    }

    fun setHidden(routeId: String, hidden: Boolean) = write(UiText.of(if (hidden) R.string.dashboard_saved_hidden else R.string.dashboard_saved_shown), closes = routeId) { shown ->
        repository.setHidden(shown, routeId, hidden)
    }

    fun addGroup(name: String) = write(UiText.of(R.string.dashboard_saved_group_added)) { shown ->
        repository.addGroup(shown, name)
    }

    fun removeGroup(name: String) = write(UiText.of(R.string.dashboard_saved_group_removed)) { shown ->
        repository.removeGroup(shown, name)
    }

    private fun write(success: UiText, closes: String? = null, block: suspend (LauncherSnapshot) -> Unit) {
        val shown = _state.value.snapshot
        waiting++
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val result = writes.withLock { runCatching { block(shown) } }
            waiting--
            val failure = result.exceptionOrNull()?.let { UiText.failure(it, R.string.error_could_not_save_the_dashboard) }
            if (failure != null) failed = failure
            _state.update {
                it.copy(
                    saving = waiting > 0,
                    editing = it.editing?.takeIf { app -> app.id != closes },
                    message = failed ?: success,
                )
            }
            if (waiting == 0) load()
        }
    }
}
