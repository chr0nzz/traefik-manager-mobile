package dev.chr0nzz.traefikmanager.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.repo.DashboardBuilder
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.DashboardSnapshot
import dev.chr0nzz.traefikmanager.data.model.AdvisoryNotice
import dev.chr0nzz.traefikmanager.data.model.TraefikAdvisories
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class DashboardUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val snapshot: DashboardSnapshot? = null,
    val error: UiText? = null,
    val advisory: AdvisoryNotice? = null,
    val pq: dev.chr0nzz.traefikmanager.data.model.PqShare = dev.chr0nzz.traefikmanager.data.model.PqShare(),
    val pqLines: Int = 0,
    val pqSteps: List<Int> = dev.chr0nzz.traefikmanager.data.repo.LineSteps.DEFAULT,
    val pqPicked: Int = 0,
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: DashboardRepository,
    routesRepository: dev.chr0nzz.traefikmanager.data.repo.RoutesRepository,
    private val preferencesStore: PreferencesStore,
    private val logsRepository: dev.chr0nzz.traefikmanager.data.repo.LogsRepository,
) : ViewModel() {

    init {
        viewModelScope.launch {
            routesRepository.changes.drop(1).collect { load(initial = false) }
        }
    }

    private val providerFilter = MutableStateFlow<String?>(null)
    private val loadState = MutableStateFlow(DashboardUiState())

    val state: StateFlow<DashboardUiState> =
        combine(repository.raw, providerFilter, loadState, preferencesStore.advisoryDismissals) { raw, filter, load, dismissed ->
            val loading = load.loading || (raw == null && load.error == null)
            load.copy(
                snapshot = raw?.let { DashboardBuilder.build(it, filter) },
                advisory = raw?.let {
                    TraefikAdvisories.notice(it.version?.version, it.middlewares?.all.orEmpty(), dismissed)
                },
                loading = loading,
                refreshing = load.refreshing && !loading,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    init {
        viewModelScope.launch {
            logsRepository.cachedPq()?.let { cached ->
                if (loadState.value.pq.tls == 0) {
                    loadState.update {
                        it.copy(
                            pq = dev.chr0nzz.traefikmanager.data.model.PqShare(tls = cached.tls, pq = cached.pq),
                            pqLines = cached.lines,
                            pqSteps = dev.chr0nzz.traefikmanager.data.repo.LineSteps.clean(cached.steps),
                            pqPicked = cached.picked,
                        )
                    }
                }
            }
        }
        load(initial = true)
    }

    fun refresh() = load(initial = false)

    fun dismissAdvisory(notice: AdvisoryNotice) {
        viewModelScope.launch { preferencesStore.dismissAdvisory(notice.advisory.id, notice.version) }
    }

    fun onProviderClick(provider: String) {
        providerFilter.update { current -> if (current == provider) null else provider }
    }

    fun setPqLines(lines: Int) {
        if (lines !in loadState.value.pqSteps || lines == loadState.value.pqPicked) return
        loadState.update { it.copy(pqPicked = lines) }
        viewModelScope.launch {
            logsRepository.saveLines(pqLines = lines)
            loadPq(lines)
        }
    }

    private suspend fun loadPq(picked: Int? = null) {
        val lines = picked ?: logsRepository.lineSteps().let { steps ->
            loadState.update { it.copy(pqSteps = steps.steps, pqPicked = steps.pqOrLast()) }
            steps.pqOrLast()
        }
        val snapshot = runCatching { logsRepository.load(lines) }.getOrNull()
        val curves = if (snapshot == null || snapshot.error != null) emptyList() else snapshot.lines.mapNotNull { it.entry?.tlsCurve }
        if (snapshot == null || snapshot.error != null) return
        val share = dev.chr0nzz.traefikmanager.data.model.TransportTls.pqShare(curves)
        loadState.update { it.copy(pq = share, pqLines = snapshot.lines.size) }
        val now = loadState.value
        logsRepository.savePq(
            dev.chr0nzz.traefikmanager.data.repo.PqCardCache(
                tls = share.tls, pq = share.pq, lines = snapshot.lines.size, steps = now.pqSteps, picked = lines,
            ),
        )
    }

    private fun load(initial: Boolean) {
        loadState.update {
            it.copy(loading = initial && repository.raw.value == null, refreshing = !initial, error = null)
        }
        viewModelScope.launch { loadPq() }
        viewModelScope.launch {
            runCatching { repository.refresh() }.fold(
                onSuccess = {
                    loadState.update { state -> state.copy(loading = false, refreshing = false, error = null) }
                },
                onFailure = { throwable ->
                    loadState.update { state ->
                        state.copy(
                            loading = false,
                            refreshing = false,
                            error = UiText.failure(throwable, R.string.dashboard_error_load),
                        )
                    }
                },
            )
        }
    }
}
