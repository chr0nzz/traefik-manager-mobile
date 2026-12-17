package dev.chr0nzz.traefikmanager.data.model

enum class LiveKind { Ok, Blocked, Rejected, Error, Unmatched }

data class LiveItem(
    val entry: LogEntry,
    val route: Route?,
    val kind: LiveKind,
    val at: Long,
)

data class LiveSummary(
    val requests: Int = 0,
    val errors: Int = 0,
    val blocked: Int = 0,
    val stopped: Int = 0,
    val p50: Double? = null,
    val p95: Double? = null,
    val topClients: List<Pair<String, Int>> = emptyList(),
    val pq: PqShare = PqShare(),
)

data class CsVerdict(
    val at: Long,
    val banned: Boolean,
    val id: Long? = null,
    val scenario: String = "",
    val type: String = "",
)

object RouteMapLive {
    const val POLL_MS = 3_000L
    const val LINES = 300
    const val WINDOW_MS = 5 * 60 * 1000L
    const val RATE_MS = 30 * 1000L
    const val HEAT_MS = 60 * 1000L
    const val SEEN_MAX = 4_000
    const val ITEMS_MAX = 5_000
    const val CS_TTL = 2 * 60 * 1000L
    const val CS_PER_POLL = 2
    const val MAX_DOTS = 60
    const val MAX_SPAWN = 20

    fun isCrowdSec(name: String): Boolean = name.substringBefore('@').contains("crowdsec", ignoreCase = true)

    fun routeIndex(routes: List<Route>): Map<String, Route> {
        val index = LinkedHashMap<String, Route>()
        routes.forEach { route ->
            if (route.name.isEmpty()) return@forEach
            val provider = route.provider.ifEmpty { "file" }
            val bare = route.name.substringBefore('@')
            listOf(route.name, "$bare@$provider", bare, route.id).forEach { key ->
                if (key.isNotEmpty() && key !in index) index[key] = route
            }
        }
        return index
    }

    fun resolve(entry: LogEntry, index: Map<String, Route>): Route? {
        if (entry.router.isEmpty()) return null
        return index[entry.router] ?: index[entry.router.substringBefore('@')]
    }

    fun reached(entry: LogEntry): Boolean = entry.origin?.let { it > 0 } ?: entry.serviceUrl.isNotEmpty()

    fun classify(entry: LogEntry, route: Route?, banned: Boolean): LiveKind {
        if (route == null) return LiveKind.Unmatched
        val status = entry.status
        if ((status == 403 || status == 429) && banned) return LiveKind.Blocked
        if (status in setOf(401, 403, 407, 429) && !reached(entry)) return LiveKind.Rejected
        if (status >= 500) return LiveKind.Error
        return LiveKind.Ok
    }

    fun entryPointOf(entry: LogEntry, route: Route?): String {
        val names = route?.entryPointNames.orEmpty()
        if (entry.entryPoint.isNotEmpty() && (names.isEmpty() || entry.entryPoint in names)) return entry.entryPoint
        return names.firstOrNull() ?: entry.entryPoint
    }

    fun hops(item: LiveItem, graph: RouteMapGraph): List<String> {
        val out = mutableListOf(RouteMapBuilder.CLIENT_ID)
        val ep = entryPointOf(item.entry, item.route)
        if (ep.isNotEmpty()) out += "ep:$ep"
        val route = item.route ?: return out
        if (item.kind == LiveKind.Unmatched) return out
        val grouped = "route:${route.id}" !in graph.byId && "group:${route.provider}" in graph.byId
        out += if (grouped) "group:${route.provider}" else "route:${route.id}"
        val middlewares = if (grouped) emptyList() else route.middlewareNames
        when (item.kind) {
            LiveKind.Blocked -> middlewares.firstOrNull(::isCrowdSec)?.let { out += "mw:$it" }
            LiveKind.Rejected -> (middlewares.firstOrNull { !isCrowdSec(it) } ?: middlewares.firstOrNull())?.let { out += "mw:$it" }
            else -> {
                middlewares.firstOrNull()?.let { out += "mw:$it" }
                route.serviceName.takeIf(String::isNotEmpty)?.let { out += "svc:$it" }
            }
        }
        return out
    }

    fun fresh(lines: List<String>, seen: LinkedHashSet<String>): List<String> {
        val out = mutableListOf<String>()
        lines.forEach { line ->
            if (line.isEmpty() || !seen.add(line)) return@forEach
            out += line
        }
        if (seen.size > SEEN_MAX) {
            val keep = seen.toList().takeLast(SEEN_MAX / 2)
            seen.clear()
            seen.addAll(keep)
        }
        return out
    }

    fun <T> pick(items: List<T>, budget: Int, loud: (T) -> Boolean): List<T> {
        if (items.size <= budget) return items
        val noisy = items.filter(loud)
        val calm = items.filterNot(loud)
        val out = noisy.take(budget).toMutableList()
        val room = budget - out.size
        if (room > 0 && calm.isNotEmpty()) {
            val step = calm.size.toDouble() / room
            for (i in 0 until room) out += calm[(i * step).toInt().coerceAtMost(calm.lastIndex)]
        }
        return out
    }

    fun percentile(values: List<Double>, p: Int): Double? {
        val sorted = values.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return null
        return sorted[minOf(sorted.lastIndex, (p / 100.0 * sorted.size).toInt())]
    }

    fun summarize(items: List<LiveItem>): LiveSummary {
        val durations = items.mapNotNull { it.entry.durMs }
        val clients = items.mapNotNull { it.entry.ip.takeIf(String::isNotEmpty) }
            .groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.take(5).map { it.key to it.value }
        return LiveSummary(
            requests = items.size,
            errors = items.count { it.kind == LiveKind.Error },
            blocked = items.count { it.kind == LiveKind.Blocked },
            stopped = items.count { it.kind == LiveKind.Rejected },
            p50 = percentile(durations, 50),
            p95 = percentile(durations, 95),
            topClients = clients,
            pq = TransportTls.pqShare(items.map { it.entry.tlsCurve }),
        )
    }

    fun itemsThrough(items: List<LiveItem>, nodeId: String, graph: RouteMapGraph): List<LiveItem> =
        if (nodeId == RouteMapBuilder.CLIENT_ID) items else items.filter { nodeId in hops(it, graph) }

    fun heat(items: List<LiveItem>, graph: RouteMapGraph, now: Long): Map<MapEdge, Int> {
        val out = HashMap<MapEdge, Int>()
        items.forEach { item ->
            if (now - item.at > HEAT_MS) return@forEach
            hops(item, graph).zipWithNext().forEach { (a, b) ->
                val edge = MapEdge(a, b)
                out[edge] = (out[edge] ?: 0) + 1
            }
        }
        return out
    }

    fun decisionId(raw: Any?): Long? {
        val value = when (raw) {
            is Number -> if (raw.toDouble() == raw.toLong().toDouble()) raw.toLong() else null
            is String -> if (raw.isNotEmpty() && raw.length <= 19 && raw.all(Char::isDigit) && raw[0] != '0') raw.toLongOrNull() else null
            else -> null
        }
        return value?.takeIf { it > 0 }
    }
}
