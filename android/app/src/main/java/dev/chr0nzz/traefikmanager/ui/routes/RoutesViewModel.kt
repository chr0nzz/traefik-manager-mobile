package dev.chr0nzz.traefikmanager.ui.routes

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.SavedItem
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.model.twinsOf
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.CertCleanup
import dev.chr0nzz.traefikmanager.data.model.CertEntry
import dev.chr0nzz.traefikmanager.data.model.CertRef
import dev.chr0nzz.traefikmanager.data.model.ConfigError
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.BackendHealth
import dev.chr0nzz.traefikmanager.data.model.RouteHealth
import dev.chr0nzz.traefikmanager.data.model.ServiceRow
import dev.chr0nzz.traefikmanager.data.model.ServiceRows
import dev.chr0nzz.traefikmanager.data.repo.CertificatesRepository
import dev.chr0nzz.traefikmanager.data.repo.RouteHealthRepository
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

enum class ProtocolFilter(val label: UiText) {
    All(UiText.of(R.string.common_all)), Http(UiText.Raw("HTTP")), Tcp(UiText.Raw("TCP")), Udp(UiText.Raw("UDP"))
}

enum class StatusFilter(val label: UiText) {
    All(UiText.of(R.string.common_all)),
    Active(UiText.of(R.string.routes_filter_active)),
    Inactive(UiText.of(R.string.routes_filter_inactive)),
}

data class PingState(
    val running: Boolean = false,
    val ok: Boolean? = null,
    val degraded: Boolean = false,
    val latencyMs: Int? = null,
    val detail: UiText? = null,
)

data class CertOffer(
    val server: ApiState.Ready,
    val routeName: String,
    val certs: List<CertEntry>,
)

data class RoutesUiState(
    val server: ApiState.Ready? = null,
    val certOffer: CertOffer? = null,
    val pingResults: Map<RouteKey, PingState> = emptyMap(),
    val icons: dev.chr0nzz.traefikmanager.data.repo.IconContext = dev.chr0nzz.traefikmanager.data.repo.IconContext(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val routes: List<Route> = emptyList(),
    val health: Map<String, RouteHealth> = emptyMap(),
    val services: Map<String, ServiceRow> = emptyMap(),
    val healthCheckedAt: Double? = null,
    val configErrors: List<ConfigError> = emptyList(),
    val query: String = "",
    val protocol: ProtocolFilter = ProtocolFilter.All,
    val status: StatusFilter = StatusFilter.All,
    val togglingId: String? = null,
    val error: UiText? = null,
    val message: UiText? = null,
) {
    fun healthOf(route: Route): RouteHealth? =
        health[route.id].takeIf { routes.twinsOf(route.key).isEmpty() }

    val visible: List<Route>
        get() = routes.filter { route ->
            val matchesProtocol = when (protocol) {
                ProtocolFilter.All -> true
                ProtocolFilter.Http -> route.protocol == "http"
                ProtocolFilter.Tcp -> route.protocol == "tcp"
                ProtocolFilter.Udp -> route.protocol == "udp"
            }
            val matchesStatus = when (status) {
                StatusFilter.All -> true
                StatusFilter.Active -> route.enabled
                StatusFilter.Inactive -> !route.enabled
            }
            val needle = query.trim().lowercase()
            val matchesQuery = needle.isEmpty() ||
                route.name.lowercase().contains(needle) ||
                route.rule.lowercase().contains(needle) ||
                route.target.lowercase().contains(needle) ||
                route.serviceName.lowercase().contains(needle)
            matchesProtocol && matchesStatus && matchesQuery
        }
}

@HiltViewModel
class RoutesViewModel @Inject constructor(
    private val repository: RoutesRepository,
    private val routeHealth: RouteHealthRepository,
    private val certificates: CertificatesRepository,
    private val servicesRepository: ServicesRepository,
) : ViewModel() {

    val queryState = TextFieldState()

    private val _state = MutableStateFlow(RoutesUiState())
    val state: StateFlow<RoutesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val icons = runCatching { repository.iconContext() }.getOrNull() ?: return@launch
            _state.update { it.copy(icons = icons) }
        }
        viewModelScope.launch {
            val server = repository.server()
            val stored = runCatching { repository.cached() }.getOrNull()
            if (stored != null && _state.value.routes.isEmpty()) {
                _state.update {
                    it.copy(
                        server = server,
                        loading = false,
                        refreshing = true,
                        routes = stored.routes,
                        configErrors = stored.configErrors,
                    )
                }
            }
            load(initial = stored == null)
        }
        viewModelScope.launch {
            repository.changes.drop(1).collect { load(initial = false) }
        }
    }

    fun refresh() = load(initial = false)

    suspend fun reload(): Boolean = viewModelScope.async { fetch() }.await()

    fun tellSaved(item: SavedItem) = _state.update { it.copy(message = UiText.of(R.string.routes_saved_named, item.name)) }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    fun applyDeepLink(status: String?, proto: String?) {
        if (status == null && proto == null) return
        _state.update { current ->
            current.copy(
                status = when (status) {
                    "disabled" -> StatusFilter.Inactive
                    "enabled" -> StatusFilter.Active
                    else -> current.status
                },
                protocol = when (proto) {
                    "http" -> ProtocolFilter.Http
                    "tcp" -> ProtocolFilter.Tcp
                    "udp" -> ProtocolFilter.Udp
                    else -> current.protocol
                },
            )
        }
    }

    fun onProtocolChange(value: ProtocolFilter) = _state.update { it.copy(protocol = value) }

    fun onStatusChange(value: StatusFilter) = _state.update { it.copy(status = value) }

    fun ping(route: Route) {
        val server = _state.value.server ?: return
        _state.update { it.copy(pingResults = it.pingResults + (route.key to PingState(running = true))) }
        viewModelScope.launch {
            val result = runCatching { repository.ping(route) }
            val next = result.fold(
                onSuccess = { ping ->
                    PingState(
                        running = false,
                        ok = ping.ok,
                        degraded = ping.degraded,
                        latencyMs = ping.latencyMs,
                        detail = when {
                            ping.self -> UiText.of(R.string.routes_ping_self)
                            ping.degraded -> ping.servers
                                ?.let { tally -> UiText.plural(R.plurals.routes_ping_servers_up, tally.total, tally.up, tally.total) }
                                ?: UiText.of(R.string.routes_ping_some_down)
                            ping.ok -> listOfNotNull(
                                ping.statusCode?.let { code -> "HTTP $code" },
                                ping.latencyMs?.let { ms -> "${ms}ms" },
                            ).takeIf { it.isNotEmpty() }?.let { UiText.Raw(it.joinToString(UiText.SEPARATOR)) }
                            else -> UiText.messageOr(ping.error, R.string.routes_ping_no_response)
                        },
                    )
                },
                onFailure = { throwable ->
                    PingState(running = false, ok = false, detail = UiText.failure(throwable, R.string.routes_ping_failed))
                },
            )
            _state.update {
                if (it.server?.place != server.place) it else it.copy(pingResults = it.pingResults + (route.key to next))
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun toggle(route: Route) {
        val server = _state.value.server ?: return
        if (_state.value.togglingId != null) return
        _state.update { it.copy(togglingId = route.id) }
        viewModelScope.launch {
            val result = runCatching { repository.toggle(route, server) }
            if (_state.value.server?.place != server.place) return@launch
            result.fold(
                onSuccess = {
                    _state.update { current ->
                        current.copy(
                            togglingId = null,
                            routes = current.routes.map {
                                if (it.key == route.key) it.copy(enabled = !route.enabled) else it
                            },
                            message = UiText.of(
                                if (route.enabled) R.string.routes_disabled_named else R.string.routes_enabled_named,
                                route.name,
                            ),
                        )
                    }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(togglingId = null, message = UiText.failure(throwable, R.string.routes_error_toggle))
                    }
                },
            )
        }
    }

    fun delete(route: Route) {
        val server = _state.value.server ?: return
        if (_state.value.togglingId != null) return
        _state.update { it.copy(togglingId = route.id) }
        viewModelScope.launch {
            val freed = runCatching { certsFreedBy(route, server) }.getOrNull().orEmpty()
            runCatching { repository.delete(route, server) }.fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            togglingId = it.togglingId.takeIf { _ -> it.server?.place != server.place },
                            message = UiText.of(R.string.routes_deleted_named, route.name),
                            certOffer = freed
                                .takeIf { certs -> certs.isNotEmpty() && it.server?.place == server.place }
                                ?.let { certs -> CertOffer(server, route.name, certs) },
                        )
                    }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            togglingId = it.togglingId.takeIf { _ -> it.server?.place != server.place },
                            message = UiText.failure(throwable, R.string.routes_error_delete),
                        )
                    }
                },
            )
        }
    }

    private suspend fun certsFreedBy(route: Route, on: ApiState.Ready): List<CertEntry> {
        val hosts = CertCleanup.hostsOf(route)
        if (hosts.isEmpty() || _state.value.routes.twinsOf(route.key).isNotEmpty()) return emptyList()
        if (!certificates.manage(on).available) return emptyList()
        val usage = certificates.usage(listOf(route.id), on) ?: return emptyList()
        return CertCleanup.freedBy(hosts, certificates.load(on).certs, usage)
    }

    fun dismissCertOffer() = _state.update { it.copy(certOffer = null) }

    fun removeOfferedCerts() {
        val offer = _state.value.certOffer ?: return
        _state.update { it.copy(certOffer = null) }
        viewModelScope.launch {
            val message = runCatching {
                certificates.remove(offer.certs.map { CertRef(it.resolver, it.main) }, offer.server)
            }.fold(
                onSuccess = { response -> CertCleanup.outcome(response, offer.certs.size) },
                onFailure = { throwable -> UiText.failure(throwable, R.string.certs_error_remove) },
            )
            _state.update { it.copy(message = message) }
        }
    }

    private fun describeLoadFailure(throwable: Throwable): UiText {
        val detail = (throwable as? LocalizedException)?.text
            ?: UiText.messageOr(throwable.message ?: throwable::class.simpleName, R.string.common_error_unknown)
        return when (throwable) {
            is kotlinx.serialization.SerializationException -> UiText.of(R.string.routes_error_unreadable, detail)
            else -> detail
        }
    }

    private fun loadServices(server: ApiState.Ready) {
        viewModelScope.launch {
            val envelope = runCatching { servicesRepository.load(server) }.getOrNull() ?: return@launch
            if (!repository.isOn(server)) return@launch
            _state.update { state ->
                state.copy(
                    services = ServiceRows.from(envelope).associateBy { BackendHealth.key(it.proto.name, it.shortName) },
                )
            }
        }
    }

    private fun loadHealth(server: ApiState.Ready) {
        viewModelScope.launch {
            val snapshot = routeHealth.refresh(server) ?: return@launch
            _state.update {
                it.copy(health = snapshot.routes, healthCheckedAt = snapshot.checkedAt)
            }
        }
    }

    private fun RoutesUiState.on(next: ApiState.Ready): RoutesUiState {
        val before = server ?: return this
        if (before.place == next.place) return this
        return copy(server = next, certOffer = null, togglingId = null, routes = emptyList(), health = emptyMap(), services = emptyMap(), configErrors = emptyList(), pingResults = emptyMap(), loading = true)
    }

    private fun load(initial: Boolean) {
        _state.update { it.copy(loading = initial && it.routes.isEmpty(), refreshing = !initial, error = null) }
        viewModelScope.launch { fetch() }
    }

    private suspend fun fetch(): Boolean {
        val server = repository.server()
        _state.update { it.on(server) }
        val result = runCatching { repository.loadOn(server) }
        if (!repository.isOn(server)) return false
        result.fold(
            onSuccess = { snapshot ->
                loadHealth(server)
                loadServices(server)
                _state.update {
                    it.copy(
                        server = server,
                        loading = false,
                        refreshing = false,
                        routes = snapshot.routes,
                        configErrors = snapshot.configErrors,
                        error = null,
                    )
                }
            },
            onFailure = { throwable ->
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = describeLoadFailure(throwable),
                    )
                }
            },
        )
        return result.isSuccess
    }
}
