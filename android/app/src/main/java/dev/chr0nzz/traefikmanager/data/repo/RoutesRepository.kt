package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.model.chosen
import dev.chr0nzz.traefikmanager.data.model.failHttp
import androidx.annotation.StringRes
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import kotlinx.serialization.Serializable
import dev.chr0nzz.traefikmanager.data.model.ConfigsResponse
import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.PingResult
import dev.chr0nzz.traefikmanager.data.model.RawRoute
import dev.chr0nzz.traefikmanager.data.model.RawRouteSave
import dev.chr0nzz.traefikmanager.data.model.RawSaveQuestion
import dev.chr0nzz.traefikmanager.data.model.ConfigError
import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.TransportTlsGate
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.RoutesResponse
import dev.chr0nzz.traefikmanager.data.model.ServerRules
import dev.chr0nzz.traefikmanager.data.model.copyOf
import dev.chr0nzz.traefikmanager.data.model.exactly
import dev.chr0nzz.traefikmanager.data.model.inFile
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.model.place
import dev.chr0nzz.traefikmanager.data.model.RouteFormEncoder
import dev.chr0nzz.traefikmanager.data.model.ServerSettings
import dev.chr0nzz.traefikmanager.data.model.ServicesByProtocol
import dev.chr0nzz.traefikmanager.data.model.TlsOptionProfile
import dev.chr0nzz.traefikmanager.data.model.ServicePicker
import dev.chr0nzz.traefikmanager.data.model.ToggleRequest
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Singleton
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody

data class IconContext(
    val enabled: Boolean = false,
    val config: DashboardConfig = DashboardConfig(),
    val baseUrl: String = "",
)

@Serializable
data class RoutesSnapshot(
    val routes: List<Route>,
    val middlewares: List<MiddlewareDef>,
    val configErrors: List<ConfigError>,
    val services: ServicesByProtocol = ServicesByProtocol(),
) {
    fun forDisk(): RoutesSnapshot = copy(
        routes = routes.map { it.forDisk() },
        middlewares = middlewares.map { MiddlewareDef(name = it.name, type = it.type, configFile = it.configFile) },
        configErrors = emptyList(),
    )
}

private val USER_INFO = Regex("""([A-Za-z][A-Za-z0-9+.-]*://)[^/?#\s]*@""")

internal fun withoutUserInfo(text: String): String = text.replace(USER_INFO, "\$1")

private fun Route.forDisk(): Route = copy(
    target = withoutUserInfo(target),
    servers = servers.map(::withoutUserInfo),
    compositeChildren = compositeChildren.map { it.copy(url = withoutUserInfo(it.url)) },
)

@Singleton
class RoutesRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val snapshots: SnapshotStore,
    serverScope: ServerScope,
    private val navCounts: NavCountsStore,
) {

    suspend fun cached(): RoutesSnapshot? {
        val ready = runCatching { apiProvider.ready() }.getOrNull() ?: return null
        if (ready.demo) return null
        return snapshots.read(
            SNAPSHOT,
            snapshots.keyFor(ready.baseUrl, ready.agentId),
            RoutesSnapshot.serializer(),
        )?.forDisk()
    }

    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    init {
        serverScope.onServerChanged { notifyChanged() }
    }

    fun notifyChangedExternally() = notifyChanged()

    private fun notifyChanged() {
        _changes.value = _changes.value + 1
    }

    suspend fun load(): RoutesSnapshot = loadFor(apiProvider.ready().agentId, report = true)

    private fun isFileRoute(route: Route): Boolean = route.inFile

    suspend fun loadFor(agentId: String?, report: Boolean = false): RoutesSnapshot {
        val ready = apiProvider.ready()
        val response = if (agentId != null) {
            ready.api.agentRoutes(agentId)
        } else {
            ready.api.routes()
        }
        return keep(ready, agentId, response, report)
    }

    suspend fun loadOn(server: ApiState.Ready): RoutesSnapshot =
        keep(server, server.agentId, fetch(server), report = true)

    private suspend fun keep(
        ready: ApiState.Ready,
        agentId: String?,
        response: RoutesResponse,
        report: Boolean,
    ): RoutesSnapshot {
        val apps = if (agentId != null) response.apps.filter(::isFileRoute) else response.apps
        if (report) {
            navCounts.report(NavCountsStore.ROUTES, apps.count { isFileRoute(it) && it.enabled }, ready)
            navCounts.report(NavCountsStore.MIDDLEWARES, response.middlewares.size, ready)
        }
        val snapshot = RoutesSnapshot(apps, response.middlewares, response.configErrors, response.services)
        if (!ready.demo) {
            snapshots.write(
                SNAPSHOT,
                snapshots.keyFor(ready.baseUrl, agentId),
                snapshot.forDisk(),
                RoutesSnapshot.serializer(),
            )
        }
        return snapshot
    }

    private suspend fun <T> reporting(@StringRes what: Int, call: suspend () -> T): T = try {
        call()
    } catch (exception: HttpException) {
        failHttp(upstreamMessage(exception), what, exception.code())
    }

    private fun upstreamMessage(exception: HttpException): String? =
        messageIn(runCatching { exception.response()?.errorBody()?.string() }.getOrNull())

    private fun messageIn(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val parsed = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        return listOf("message", "error")
            .firstNotNullOfOrNull { (parsed[it] as? JsonPrimitive)?.content?.takeIf { m -> m.isNotBlank() } }
    }

    suspend fun server(): ApiState.Ready = apiProvider.ready()

    fun isOn(server: ApiState.Ready): Boolean = apiProvider.isOn(server)

    suspend fun awaitLeft(server: ApiState.Ready) = apiProvider.awaitLeft(server)

    private suspend fun fetch(server: ApiState.Ready): RoutesResponse {
        val agentId = server.agentId ?: return server.api.routes()
        val response = server.api.agentRoutes(agentId)
        return response.copy(apps = response.apps.filter(::isFileRoute))
    }

    private suspend fun hostVersion(server: ApiState.Ready): String? {
        val host = if (server.agentId == null) server.api else apiProvider.apiFor(null)
        return runCatching { host.managerVersion().version }.getOrNull()
    }

    private suspend fun freshRoutes(server: ApiState.Ready, chosen: RouteKey, name: String): List<Route> {
        val routes = fetch(server).apps
        if (routes.exactly(chosen) == null) fail(null, R.string.error_item_gone, name)
        routes.copyOf(chosen)?.let { refuse(name, it) }
        return routes
    }

    private fun refuse(name: String, twin: Route): Nothing = fail(null, R.string.error_route_twin, name, twin.place)

    private suspend fun description(server: ApiState.Ready): String? =
        runCatching { server.api.description().string() }.getOrNull()

    private suspend fun knowsType(server: ApiState.Ready): Boolean =
        ServerRules.knowsRouteType(description(server), hostVersion(server))

    private suspend fun hitBesides(chosen: RouteKey, routes: List<Route>, server: ApiState.Ready, keepsFile: Boolean): Route? {
        if (ServerRules.editHits(chosen, routes, typed = false, keepsFile = keepsFile) == null) return null
        val text = description(server)
        val version = hostVersion(server)
        val typed = ServerRules.knowsRouteType(text, version)
        return ServerRules.editHits(chosen, routes, typed, ServerRules.knowsRouteFile(text, version), keepsFile)
    }

    suspend fun editHits(chosen: RouteKey, routes: List<Route>, server: ApiState.Ready): Route? =
        hitBesides(chosen, routes, server, keepsFile = true)

    private suspend fun requireChosen(chosen: RouteKey, name: String, server: ApiState.Ready) {
        hitBesides(chosen, freshRoutes(server, chosen, name), server, keepsFile = false)?.let { refuse(name, it) }
    }

    private suspend fun requireEdit(chosen: RouteKey, form: RouteForm, server: ApiState.Ready) {
        val routes = freshRoutes(server, chosen, form.originalName)
        editHits(chosen, routes, server)?.let { refuse(form.originalName, it) }
        ServerRules.moveHits(chosen, form, routes)?.let { taken ->
            if (!ServerRules.knowsRouteFile(description(server), hostVersion(server))) refuse(taken.name, taken)
        }
    }

    suspend fun toggle(route: Route, on: ApiState.Ready) {
        val server = apiProvider.stillOn(on)
        val result = reporting(R.string.error_could_not_change_the_route) {
            val routes = freshRoutes(server, route.key, route.name)
            if (ServerRules.toggleHits(route, routes) != null) {
                hitBesides(route.key, routes, server, keepsFile = false)?.let { refuse(route.name, it) }
            }
            apiProvider.stillOn(on).api
                .toggleRoute(route.id, ToggleRequest(!route.enabled, server.agentId.orEmpty(), route.key.protocol, route.configFile))
        }
        if (!result.ok) fail(result.message ?: result.error, R.string.routes_error_toggle)
    }

    suspend fun save(form: RouteForm, edited: RouteKey?, on: ApiState.Ready) {
        val server = apiProvider.stillOn(on)
        val body = FormBody.Builder().apply {
            RouteFormEncoder.fields(form, server.agentId).forEach { (name, value) ->
                add(name, value)
            }
            if (edited != null) add("originalProtocol", edited.protocol)
            if (edited != null && edited.configFile.isNotEmpty()) add("originalConfigFile", edited.configFile)
        }.build()
        val result = reporting(R.string.routes_error_save) {
            if (edited != null) requireEdit(edited, form, server)
            apiProvider.stillOn(on).api.saveRoute(body)
        }
        if (!result.ok) fail(result.message ?: result.error, R.string.routes_error_save)
        notifyChanged()
    }

    suspend fun delete(route: Route, on: ApiState.Ready) {
        val server = apiProvider.stillOn(on)
        val body = FormBody.Builder()
            .apply { if (route.configFile.isNotEmpty()) add("configFile", route.configFile) }
            .add("protocol", route.key.protocol)
            .add("enabled", route.enabled.toString())
            .add("agent_id", server.agentId.orEmpty())
            .build()
        val result = reporting(R.string.routes_error_delete) {
            val routes = freshRoutes(server, route.key, route.name)
            if (ServerRules.routeDeleteHits(null, route, routes) != null && !knowsType(server)) {
                ServerRules.routeDeleteHits(hostVersion(server), route, routes)?.let { refuse(route.name, it) }
            }
            apiProvider.stillOn(on).api.deleteRoute(route.id, body)
        }
        if (!result.ok) fail(result.message ?: result.error, R.string.routes_error_delete)
        notifyChanged()
    }

    suspend fun named(key: RouteKey, on: ApiState.Ready): RouteKey =
        if (key.onlyId) loadOn(on).routes.chosen(key)?.key ?: key else key

    suspend fun rawYaml(route: RouteKey, name: String, on: ApiState.Ready): RawRoute =
        reporting(R.string.routes_raw_error_load) {
            val server = apiProvider.stillOn(on)
            requireChosen(route, name, server)
            server.api.routeRaw(route.id, route.protocol, route.configFile.ifEmpty { null }).also { raw ->
                if (raw.proto.isNotBlank() && !raw.proto.equals(route.protocol, ignoreCase = true)) {
                    fail(null, R.string.error_item_gone, name)
                }
            }
        }

    suspend fun saveRawYaml(route: RouteKey, name: String, save: RawRouteSave, on: ApiState.Ready): RawSaveQuestion? {
        val server = apiProvider.stillOn(on)
        reporting(R.string.routes_raw_error_save) { requireChosen(route, name, server) }
        val result = try {
            apiProvider.stillOn(on).api.saveRouteRaw(route.id, save.copy(protocol = route.protocol, configFile = route.configFile))
        } catch (exception: HttpException) {
            val body = runCatching { exception.response()?.errorBody()?.string() }.getOrNull().orEmpty()
            if (exception.code() == 409) RawSaveQuestion.from(body)?.let { return it }
            failHttp(messageIn(body), R.string.routes_raw_error_save, exception.code())
        }
        if (!result.ok) fail(result.error ?: result.message, R.string.routes_raw_error_save)
        notifyChanged()
        return null
    }

    suspend fun middlewaresOn(server: ApiState.Ready): List<MiddlewareDef> = fetch(server).middlewares

    suspend fun versionOn(server: ApiState.Ready): String? = hostVersion(server)

    suspend fun ping(route: Route): PingResult {
        val host = route.hosts.firstOrNull()
            ?: fail(null, R.string.routes_ping_no_host)
        val fallback = route.target.takeIf { it.isNotEmpty() && it != "N/A" && !it.endsWith("@internal") }
        return apiProvider.api().ping("https://$host", fallback, route.servers.takeIf { it.isNotEmpty() })
    }

    suspend fun providerServices(): ServicesByProtocol {
        val ready = apiProvider.ready()
        return ServicePicker.providerServices(ready.api.services(agentId = ready.agentId))
    }

    suspend fun iconContext(): IconContext {
        val ready = apiProvider.ready()
        val prefs = runCatching { ready.api.uiPrefs().uiPrefs }.getOrNull()
        if (prefs?.showRouteIcons != true) return IconContext(enabled = false)
        val config = runCatching { ready.api.dashboardConfig(ready.agentId) }.getOrDefault(DashboardConfig())
        return IconContext(enabled = true, config = config, baseUrl = ready.baseUrl)
    }

    suspend fun supports38(): Boolean = apiProvider.supports38()

    suspend fun transportTlsGate(): TransportTlsGate = apiProvider.transportTlsGate()

    suspend fun traefik38(): Boolean = apiProvider.traefik38()

    suspend fun serverSettings(): ServerSettings =
        runCatching { apiProvider.api().settings() }.getOrDefault(ServerSettings())

    suspend fun certResolvers(): List<String> {
        val ready = apiProvider.ready()
        val agentId = ready.agentId
        if (agentId != null) {
            return runCatching { ready.api.agentCertResolvers(agentId).resolvers }.getOrDefault(emptyList())
        }
        val configured = runCatching { ready.api.settings().certResolvers }.getOrDefault(emptyList())
        val fromStatic = runCatching {
            ready.api.staticConfig().parsed?.get("certificatesResolvers")?.jsonObject?.keys?.toList()
        }.getOrNull().orEmpty()
        return (configured + fromStatic).distinct()
    }

    suspend fun entryPointNames(): List<String> =
        runCatching { apiProvider.api().entrypoints().map { it.name }.filter { it.isNotEmpty() } }
            .getOrDefault(emptyList())

    suspend fun configs(): ConfigsResponse {
        val ready = runCatching { apiProvider.ready() }.getOrNull() ?: return ConfigsResponse()
        val response = runCatching { ready.api.configs() }.getOrDefault(ConfigsResponse())
        return response.normalized(onAgent = ready.agentId != null)
    }

    suspend fun tlsOptions(): List<TlsOptionProfile> {
        val ready = apiProvider.ready()
        return runCatching { ready.api.tlsOptions(ready.agentId) }.getOrDefault(emptyList())
    }

    companion object {
        const val SNAPSHOT = "routes"
    }
}
