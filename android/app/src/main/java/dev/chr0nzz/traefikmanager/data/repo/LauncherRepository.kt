package dev.chr0nzz.traefikmanager.data.repo

import kotlinx.coroutines.CancellationException
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.CustomGroup
import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.LauncherBuilder
import dev.chr0nzz.traefikmanager.data.model.LauncherGroup
import dev.chr0nzz.traefikmanager.data.model.RouteOverride
import dev.chr0nzz.traefikmanager.data.model.UiPrefs
import dev.chr0nzz.traefikmanager.data.model.UiPrefsRequest
import javax.inject.Inject
import javax.inject.Singleton
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.di.ApplicationScope
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

data class LauncherSnapshot(
    val server: ApiState.Ready? = null,
    val groups: List<LauncherGroup> = emptyList(),
    val config: DashboardConfig = DashboardConfig(),
    val baseUrl: String = "",
    val hidden: List<dev.chr0nzz.traefikmanager.data.model.LauncherApp> = emptyList(),
    val density: String = "list",
)

@Serializable
data class LauncherCache(
    val config: DashboardConfig = DashboardConfig(),
    val density: String = "",
)

@Singleton
class LauncherRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val routesRepository: RoutesRepository,
    private val snapshots: SnapshotStore,
    serverScope: ServerScope,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    private val _density = kotlinx.coroutines.flow.MutableStateFlow("list")

    val density: kotlinx.coroutines.flow.StateFlow<String> = _density

    private val _snapshot = MutableStateFlow<LauncherSnapshot?>(null)
    val snapshot: StateFlow<LauncherSnapshot?> = _snapshot.asStateFlow()

    private val generation = AtomicInteger(0)

    private val inFlightLock = Any()
    private var inFlight: Pair<Int, Deferred<LauncherSnapshot>>? = null

    init {
        scope.launch { restore() }
        scope.launch {
            apiProvider.state.filterIsInstance<ApiState.Disconnected>().collect {
                generation.incrementAndGet()
                _snapshot.value = null
            }
        }
        serverScope.onServerChanged {
            generation.incrementAndGet()
            _snapshot.value = null
            scope.launch { restore() }
        }
    }

    suspend fun restore() {
        val started = generation.get()
        val ready = runCatching { apiProvider.ready() }.getOrNull() ?: return
        if (ready.demo || generation.get() != started) return
        val key = snapshots.keyFor(ready.baseUrl, ready.agentId)
        val routes = snapshots.read(RoutesRepository.SNAPSHOT, key, RoutesSnapshot.serializer()) ?: return
        val cache = snapshots.read(SNAPSHOT, key, LauncherCache.serializer()) ?: return
        val restored = build(routes.routes, cache.config, ready.baseUrl, cache.density)
        if (generation.get() != started) return
        if (_snapshot.compareAndSet(null, restored)) {
            if (generation.get() != started) {
                _snapshot.compareAndSet(restored, null)
                return
            }
            if (cache.density.isNotEmpty()) _density.value = cache.density
        }
    }

    suspend fun refresh(): LauncherSnapshot {
        val job = synchronized(inFlightLock) {
            val current = generation.get()
            inFlight?.takeIf { it.first == current && it.second.isActive }?.second
                ?: scope.async { fetch(current) }.also { inFlight = current to it }
        }
        return job.await()
    }

    private suspend fun fetch(started: Int): LauncherSnapshot = coroutineScope {
        val ready = apiProvider.ready()
        val config = async { runCatching { ready.api.dashboardConfig(ready.agentId) }.getOrNull() }
        val routes = async { routesRepository.load().routes }
        val prefs = async { runCatching { ready.api.uiPrefs() }.getOrNull() }
        val loaded = config.await()
        val all = routes.await()
        val fetchedDensity = prefs.await()?.uiPrefs?.dashPodDensity.orEmpty()
        val previous = _snapshot.value
        val usedConfig = loaded ?: previous?.config ?: DashboardConfig()
        val result = build(all, usedConfig, ready.baseUrl, fetchedDensity)
            .copy(server = ready.takeIf { loaded != null })
        if (generation.get() == started) {
            _snapshot.value = result
            if (fetchedDensity.isNotEmpty()) _density.value = fetchedDensity
            if (!ready.demo && loaded != null) {
                snapshots.write(
                    SNAPSHOT,
                    snapshots.keyFor(ready.baseUrl, ready.agentId),
                    LauncherCache(loaded, fetchedDensity.ifEmpty { previous?.density.orEmpty() }),
                    LauncherCache.serializer(),
                )
            }
        }
        result
    }

    private fun build(all: List<Route>, config: DashboardConfig, baseUrl: String, density: String) = LauncherSnapshot(
        groups = LauncherBuilder.build(all, config, includeHidden = false),
        config = config,
        baseUrl = baseUrl,
        hidden = all.filter { config.routeOverrides[it.id]?.hidden == true }
            .map { LauncherBuilder.app(it, config) },
        density = density,
    )

    private suspend fun save(shown: LauncherSnapshot, change: (DashboardConfig) -> DashboardConfig) {
        val server = apiProvider.stillOn(shown.server ?: fail(null, R.string.dashboard_not_loaded))
        val saved = try {
            server.api.dashboardConfig(server.agentId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fail(null, R.string.dashboard_not_loaded)
        }
        val next = change(saved)
        if (next == saved) return
        val response = apiProvider.stillOn(server).api.saveDashboardConfig(
            body = next.copy(server = server.agentId.orEmpty(), groupOrder = null),
            server = server.agentId,
        )
        if (!response.ok) fail(response.error ?: response.message, R.string.error_could_not_save_the_dashboard)
    }

    private fun DashboardConfig.with(routeId: String, override: RouteOverride): DashboardConfig = copy(
        routeOverrides = if (override == RouteOverride()) routeOverrides - routeId else routeOverrides + (routeId to override),
    )

    suspend fun saveOverride(shown: LauncherSnapshot, routeId: String, override: RouteOverride) =
        save(shown) { it.with(routeId, override) }

    suspend fun addGroup(shown: LauncherSnapshot, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        save(shown) { config ->
            if (config.customGroups.any { it.name.equals(trimmed, true) }) {
                config
            } else {
                config.copy(customGroups = config.customGroups + CustomGroup(trimmed))
            }
        }
    }

    suspend fun removeGroup(shown: LauncherSnapshot, name: String) = save(shown) { config ->
        config.copy(
            customGroups = config.customGroups.filterNot { it.name == name },
            routeOverrides = config.routeOverrides.mapValues { (_, override) ->
                if (override.group == name) override.copy(group = "") else override
            },
        )
    }

    suspend fun server(): ApiState.Ready = apiProvider.ready()

    suspend fun setDensity(density: String, on: ApiState.Ready?) {
        val ready = apiProvider.stillOn(on ?: fail(null, R.string.dashboard_not_loaded))
        _density.value = density
        val current = runCatching { ready.api.uiPrefs().uiPrefs }.getOrDefault(UiPrefs())
        apiProvider.stillOn(ready).api.saveUiPrefs(UiPrefsRequest(current.copy(dashPodDensity = density)))
    }

    suspend fun setHidden(shown: LauncherSnapshot, routeId: String, hidden: Boolean) = save(shown) { config ->
        config.with(routeId, (config.routeOverrides[routeId] ?: RouteOverride()).copy(hidden = hidden))
    }

    companion object {
        const val SNAPSHOT = "launcher"
    }
}
