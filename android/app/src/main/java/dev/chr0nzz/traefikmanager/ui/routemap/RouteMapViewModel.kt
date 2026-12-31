package dev.chr0nzz.traefikmanager.ui.routemap

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.CsDecisionQuery
import dev.chr0nzz.traefikmanager.data.model.CsRead
import dev.chr0nzz.traefikmanager.data.model.CsVerdict
import dev.chr0nzz.traefikmanager.data.model.LiveItem
import dev.chr0nzz.traefikmanager.data.model.LiveKind
import dev.chr0nzz.traefikmanager.data.model.LiveSummary
import dev.chr0nzz.traefikmanager.data.model.MapEdge
import dev.chr0nzz.traefikmanager.data.model.MapNode
import dev.chr0nzz.traefikmanager.data.model.RouteMapLive
import dev.chr0nzz.traefikmanager.data.repo.CrowdSecRepository
import dev.chr0nzz.traefikmanager.data.repo.LogsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteMapBuilder
import dev.chr0nzz.traefikmanager.data.model.RouteMapGraph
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

data class RouteMapUiState(
    val server: ApiState.Ready? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: UiText? = null,
    val routes: List<Route> = emptyList(),
    val graph: RouteMapGraph = RouteMapGraph(),
    val protocol: String? = null,
    val provider: String? = null,
    val entryPoint: String? = null,
    val query: String = "",
    val focus: MapNode? = null,
    val focusIds: Set<String> = emptySet(),
    val live: Boolean = true,
    val liveReady: Boolean = false,
    val liveMissing: Boolean = false,
    val items: List<LiveItem> = emptyList(),
    val pulses: List<LivePulse> = emptyList(),
    val heat: Map<MapEdge, Int> = emptyMap(),
    val verdicts: Map<String, CsVerdict> = emptyMap(),
    val rps: Double = 0.0,
    val unbanning: Long? = null,
    val unbanError: UiText? = null,
) {
    val errors: Int get() = items.count { it.kind == LiveKind.Error }

    val blocked: Int get() = items.count { it.kind == LiveKind.Blocked }

    fun summaryFor(nodeId: String): LiveSummary = RouteMapLive.summarize(RouteMapLive.itemsThrough(items, nodeId, graph))

    fun recentFor(nodeId: String, limit: Int = 8): List<LiveItem> =
        RouteMapLive.itemsThrough(items, nodeId, graph).takeLast(limit).asReversed()

    fun blockedFor(nodeId: String, limit: Int = 6): List<LiveItem> =
        RouteMapLive.itemsThrough(items, nodeId, graph).filter { it.kind == LiveKind.Blocked }
            .asReversed().distinctBy { it.entry.ip }.take(limit)

    val providers: List<String> get() = routes.map { it.provider }.filter { it.isNotEmpty() }.distinct().sorted()

    val entryPoints: List<String> get() = routes.flatMap { it.entryPointNames }.distinct().sorted()

    val protocols: List<String> get() = routes.map { it.protocol }.distinct().sorted()

    val filtered: Boolean
        get() = protocol != null || provider != null || entryPoint != null || query.isNotEmpty()
}

data class LivePulse(
    val id: Long,
    val hops: List<String>,
    val kind: LiveKind,
    val startAt: Long,
)

@HiltViewModel
class RouteMapViewModel @Inject constructor(
    private val routesRepository: RoutesRepository,
    private val logsRepository: LogsRepository,
    private val crowdSecRepository: CrowdSecRepository,
    serverScope: ServerScope,
) : ViewModel() {

    private val seen = LinkedHashSet<String>()
    private var primed = false
    private var csOff = false
    private var active = false
    private var liveJob: Job? = null
    private var pulseSeq = 0L

    private val _state = MutableStateFlow(RouteMapUiState())
    val state: StateFlow<RouteMapUiState> = _state.asStateFlow()

    init {
        load(initial = true)
        viewModelScope.launch {
            serverScope.generation.drop(1).collect {
                resetLive()
                _state.update { it.copy(server = null, focus = null) }
                load(initial = true)
            }
        }
        viewModelScope.launch { routesRepository.changes.drop(1).collect { load(initial = false) } }
    }

    fun refresh() = load(initial = false)

    fun setActive(value: Boolean) {
        active = value
        restartLive()
    }

    fun toggleLive() {
        _state.update { it.copy(live = !it.live, pulses = emptyList()) }
        restartLive()
    }

    fun unban(id: Long) {
        if (RouteMapLive.decisionId(id) == null) return
        val on = _state.value.server ?: return
        _state.update { it.copy(unbanning = id, unbanError = null) }
        viewModelScope.launch {
            runCatching { crowdSecRepository.deleteDecision(id, on) }.fold(
                onSuccess = { _state.update { it.copy(unbanning = null, verdicts = emptyMap()) } },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            unbanning = null,
                            unbanError = (throwable as? LocalizedException)?.text
                                ?: UiText.messageOr(throwable.message?.take(160), R.string.routemap_unban_failed),
                        )
                    }
                },
            )
        }
    }

    private fun restartLive() {
        liveJob?.cancel()
        if (!active || !_state.value.live) return
        liveJob = viewModelScope.launch {
            while (isActive) {
                poll()
                delay(RouteMapLive.POLL_MS)
            }
        }
    }

    private fun resetLive() {
        seen.clear()
        primed = false
        csOff = false
        _state.update {
            it.copy(items = emptyList(), pulses = emptyList(), heat = emptyMap(), verdicts = emptyMap(), rps = 0.0, liveReady = false, liveMissing = false)
        }
        restartLive()
    }

    private suspend fun poll() {
        val snapshot = runCatching { logsRepository.load(RouteMapLive.LINES) }.getOrNull()
        if (snapshot == null || snapshot.error != null) {
            _state.update { it.copy(liveMissing = true, liveReady = false) }
            return
        }
        val byRaw = snapshot.lines.associate { it.raw to it.entry }
        val fresh = RouteMapLive.fresh(snapshot.lines.map { it.raw }, seen).mapNotNull { byRaw[it] }
        val first = !primed
        primed = true
        val suspects = fresh.filter { it.status == 403 || it.status == 429 }.map { it.ip }.filter(String::isNotEmpty).distinct()
        lookup(suspects)
        val now = System.currentTimeMillis()
        val current = _state.value
        val index = RouteMapLive.routeIndex(current.routes)
        val arrived = fresh.map { entry ->
            val route = RouteMapLive.resolve(entry, index)
            val banned = current.verdicts[entry.ip]?.banned == true
            val at = if (first) (entry.timestamp?.takeIf { it <= now + 60_000 } ?: now) else now
            LiveItem(entry, route, RouteMapLive.classify(entry, route, banned), at)
        }
        _state.update { state ->
            val cut = now - RouteMapLive.WINDOW_MS
            val items = (state.items + arrived).filter { it.at >= cut }.takeLast(RouteMapLive.ITEMS_MAX)
            val alive = state.pulses.filter { it.startAt + (it.hops.size + 2) * PULSE_HOP_MS > now }
            val room = (RouteMapLive.MAX_DOTS - alive.size).coerceAtLeast(0)
            val spawned = if (first) {
                emptyList()
            } else {
                val chosen = RouteMapLive.pick(arrived, minOf(RouteMapLive.MAX_SPAWN, room)) { it.kind != LiveKind.Ok }
                val gap = if (chosen.isEmpty()) 0L else RouteMapLive.POLL_MS / chosen.size
                chosen.mapIndexedNotNull { i, item ->
                    val hops = RouteMapLive.hops(item, state.graph).filter { it in state.graph.byId }
                    if (hops.size < 2) null else LivePulse(++pulseSeq, hops, item.kind, now + i * gap)
                }
            }
            val recent = items.count { now - it.at <= RouteMapLive.RATE_MS }
            state.copy(
                liveReady = true,
                liveMissing = false,
                items = items,
                pulses = alive + spawned,
                heat = RouteMapLive.heat(items, state.graph, now),
                rps = recent / (RouteMapLive.RATE_MS / 1000.0),
            )
        }
    }

    private suspend fun lookup(ips: List<String>) {
        if (csOff || ips.isEmpty()) return
        val now = System.currentTimeMillis()
        val known = _state.value.verdicts
        val todo = ips.filter { ip -> known[ip]?.let { now - it.at > RouteMapLive.CS_TTL } ?: true }.take(RouteMapLive.CS_PER_POLL)
        for (ip in todo) {
            when (val read = crowdSecRepository.searchDecisions(CsDecisionQuery(ip = ip), 1)) {
                is CsRead.Loaded -> {
                    val hit = read.value.rows.firstOrNull { it.value == ip && (it.type == "ban" || it.type == "captcha") }
                    val verdict = CsVerdict(
                        at = System.currentTimeMillis(),
                        banned = hit != null,
                        id = hit?.let { RouteMapLive.decisionId(it.id) },
                        scenario = hit?.scenario.orEmpty(),
                        type = hit?.type.orEmpty(),
                    )
                    _state.update { state ->
                        val kept = state.verdicts.filterValues { now - it.at <= RouteMapLive.CS_TTL * 3 }
                        state.copy(verdicts = kept + (ip to verdict))
                    }
                }
                CsRead.NotConfigured -> {
                    csOff = true
                    return
                }
                is CsRead.Failed -> {
                    if (read.status in setOf(401, 403, 404, 503)) csOff = true
                    return
                }
            }
        }
    }

    fun onProtocol(value: String?) = update { it.copy(protocol = value) }

    fun onProvider(value: String?) = update { it.copy(provider = value) }

    fun onEntryPoint(value: String?) = update { it.copy(entryPoint = value) }

    fun clearFilters() = update {
        it.copy(protocol = null, provider = null, entryPoint = null, query = "")
    }

    fun focus(node: MapNode?) {
        _state.update { current ->
            val next = if (node == null || current.focus?.id == node.id) null else node
            current.copy(
                focus = next,
                focusIds = next?.let { current.graph.connected(it.id) }.orEmpty(),
            )
        }
    }

    private fun update(block: (RouteMapUiState) -> RouteMapUiState) {
        _state.update { current ->
            val next = block(current)
            next.copy(
                graph = rebuild(next),
                focus = null,
                focusIds = emptySet(),
            )
        }
    }

    companion object {
        const val PULSE_HOP_MS = 420L
    }

    private fun rebuild(state: RouteMapUiState) = RouteMapBuilder.build(
        routes = state.routes,
        protocol = state.protocol,
        provider = state.provider,
        entryPoint = state.entryPoint,
        query = state.query,
    )

    private fun load(initial: Boolean) {
        _state.update { it.copy(loading = initial && it.routes.isEmpty(), refreshing = !initial, error = null) }
        viewModelScope.launch {
            val server = routesRepository.server()
            _state.update { it.copy(server = server) }
            runCatching { routesRepository.loadOn(server).routes }.fold(
                onSuccess = { routes ->
                    _state.update { current ->
                        val next = current.copy(loading = false, refreshing = false, routes = routes)
                        next.copy(graph = rebuild(next))
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            error = (throwable as? LocalizedException)?.text
                                ?: UiText.messageOr(throwable.message?.take(160), R.string.routemap_error),
                        )
                    }
                },
            )
        }
    }
}
