package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.ServerAccent
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AccentState(val known: Boolean = false, val accent: ServerAccent? = null)

@Singleton
class AccentRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val snapshots: SnapshotStore,
    @Suppress("unused") serverScope: ServerScope,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(AccentState())
    val state: StateFlow<AccentState> = _state.asStateFlow()

    private val fetching = Mutex()
    private var shownFor: String? = null

    init {
        scope.launch {
            apiProvider.state
                .filter { it !is ApiState.Loading }
                .distinctUntilChangedBy { state -> live(state)?.let { it.baseUrl to it.apiKey } }
                .collectLatest { show(live(it)) }
        }
    }

    fun refresh() {
        scope.launch { live(apiProvider.state.value)?.let { fetch(it) } }
    }

    private fun live(state: ApiState): ApiState.Ready? = (state as? ApiState.Ready)?.takeUnless { it.demo }

    private suspend fun show(server: ApiState.Ready?) {
        if (server == null || server.baseUrl != shownFor) {
            val kept = server?.let { snapshots.read(SNAPSHOT, key(it), ServerAccent.serializer()) }
            shownFor = server?.baseUrl
            _state.value = AccentState(known = true, accent = kept?.valid())
        }
        server?.let { fetch(it) }
    }

    private suspend fun fetch(server: ApiState.Ready) = fetching.withLock {
        val answer = try {
            server.api.uiPrefs()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock
        }
        if (live(apiProvider.state.value)?.baseUrl != server.baseUrl) return@withLock
        val accent = ServerAccent.from(answer.accent)
        _state.value = AccentState(known = true, accent = accent)
        snapshots.write(SNAPSHOT, key(server), accent ?: ServerAccent(), ServerAccent.serializer())
    }

    private suspend fun key(server: ApiState.Ready): String = snapshots.keyFor(server.baseUrl, null)

    companion object {
        const val SNAPSHOT = "accent"
    }
}
