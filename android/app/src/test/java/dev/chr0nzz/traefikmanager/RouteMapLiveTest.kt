package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.LiveItem
import dev.chr0nzz.traefikmanager.data.model.LiveKind
import dev.chr0nzz.traefikmanager.data.model.LogEntry
import dev.chr0nzz.traefikmanager.data.model.LogFormat
import dev.chr0nzz.traefikmanager.data.model.MapEdge
import dev.chr0nzz.traefikmanager.data.model.MapNodeKind
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteMapBuilder
import dev.chr0nzz.traefikmanager.data.model.RouteMapLive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapLiveTest {

    private fun strings(vararg values: String): JsonElement =
        Json.parseToJsonElement(values.joinToString(prefix = "[", postfix = "]") { "\"$it\"" })

    private fun route(
        name: String,
        middlewares: List<String> = emptyList(),
        provider: String = "file",
        entryPoints: List<String> = listOf("websecure"),
    ) = Route(
        id = name,
        name = name,
        serviceName = "$name-service",
        target = "http://10.0.0.1:80",
        provider = provider,
        entryPoints = strings(*entryPoints.toTypedArray()),
        middlewares = strings(*middlewares.toTypedArray()),
    )

    private fun entry(
        router: String = "jellyfin@file",
        status: Int = 200,
        origin: Int? = status,
        serviceUrl: String = "http://x",
        ip: String = "1.2.3.4",
        ep: String = "websecure",
        durMs: Double? = 10.0,
    ) = LogEntry(
        format = LogFormat.entries.first(),
        ip = ip,
        status = status,
        origin = origin,
        router = router,
        serviceUrl = serviceUrl,
        entryPoint = ep,
        durMs = durMs,
    )

    private val jellyfin = route("jellyfin", middlewares = listOf("crowdsec", "compress"))
    private val grafana = route("grafana", middlewares = listOf("authelia"))
    private val routes = listOf(jellyfin, grafana)

    @Test
    fun `the map starts with one internet node feeding every entry point`() {
        val graph = RouteMapBuilder.build(listOf(jellyfin, route("ssh", entryPoints = listOf("tcp"))))
        val client = graph.byId[RouteMapBuilder.CLIENT_ID]
        assertEquals(MapNodeKind.Client, client?.kind)
        assertEquals(-1, client?.column)
        assertTrue(MapEdge(RouteMapBuilder.CLIENT_ID, "ep:websecure") in graph.edges)
        assertTrue(MapEdge(RouteMapBuilder.CLIENT_ID, "ep:tcp") in graph.edges)
        assertEquals(1, graph.nodes.count { it.kind == MapNodeKind.Client })
    }

    @Test
    fun `log lines resolve to their router`() {
        val index = RouteMapLive.routeIndex(routes)
        assertEquals(jellyfin, RouteMapLive.resolve(entry(router = "jellyfin@file"), index))
        assertEquals(jellyfin, RouteMapLive.resolve(entry(router = "jellyfin"), index))
        assertNull(RouteMapLive.resolve(entry(router = "nope@file"), index))
        assertNull(RouteMapLive.resolve(entry(router = ""), index))
    }

    @Test
    fun `requests are classified like the web map`() {
        assertEquals(LiveKind.Blocked, RouteMapLive.classify(entry(status = 403, origin = 0, serviceUrl = ""), jellyfin, true))
        assertEquals(LiveKind.Rejected, RouteMapLive.classify(entry(status = 403, origin = 0, serviceUrl = ""), jellyfin, false))
        assertEquals(LiveKind.Rejected, RouteMapLive.classify(entry(status = 401, origin = 0, serviceUrl = ""), grafana, false))
        assertEquals(LiveKind.Ok, RouteMapLive.classify(entry(status = 403, origin = 403), jellyfin, false))
        assertEquals(LiveKind.Error, RouteMapLive.classify(entry(status = 502), jellyfin, false))
        assertEquals(LiveKind.Unmatched, RouteMapLive.classify(entry(), null, false))
    }

    @Test
    fun `each kind stops where the web map stops it`() {
        val graph = RouteMapBuilder.build(routes)
        fun hops(kind: LiveKind, route: Route?) = RouteMapLive.hops(LiveItem(entry(), route, kind, 0), graph)
        assertEquals(listOf("client:internet", "ep:websecure", "route:jellyfin", "mw:crowdsec", "svc:jellyfin-service"), hops(LiveKind.Ok, jellyfin))
        assertEquals(listOf("client:internet", "ep:websecure", "route:jellyfin", "mw:crowdsec"), hops(LiveKind.Blocked, jellyfin))
        assertEquals(listOf("client:internet", "ep:websecure", "route:grafana", "mw:authelia"), hops(LiveKind.Rejected, grafana))
        assertEquals(listOf("client:internet", "ep:websecure"), hops(LiveKind.Unmatched, null))
    }

    @Test
    fun `a collapsed provider is crossed through its group node`() {
        val docker = (1..6).map { route("app$it", provider = "docker") }
        val graph = RouteMapBuilder.build(docker)
        val hops = RouteMapLive.hops(LiveItem(entry(router = "app1@docker"), docker[0], LiveKind.Ok, 0), graph)
        assertEquals(listOf("client:internet", "ep:websecure", "group:docker", "svc:app1-service"), hops)
    }

    @Test
    fun `seen lines are skipped and the memory stays bounded`() {
        val seen = LinkedHashSet<String>()
        assertEquals(2, RouteMapLive.fresh(listOf("a", "b"), seen).size)
        assertEquals(listOf("c"), RouteMapLive.fresh(listOf("a", "b", "c"), seen))
        val big = LinkedHashSet<String>()
        RouteMapLive.fresh((0 until 5_000).map { "l$it" }, big)
        assertTrue(big.size <= RouteMapLive.SEEN_MAX)
        assertTrue(RouteMapLive.fresh(listOf("l4999"), big).isEmpty())
    }

    @Test
    fun `sampling keeps the budget and every blocked or failed request`() {
        val items = List(100) { LiveKind.Ok } + LiveKind.Blocked + LiveKind.Error
        val picked = RouteMapLive.pick(items, 10) { it != LiveKind.Ok }
        assertEquals(10, picked.size)
        assertTrue(LiveKind.Blocked in picked && LiveKind.Error in picked)
        assertEquals(3, RouteMapLive.pick(items.take(3), 10) { it != LiveKind.Ok }.size)
    }

    @Test
    fun `the summary counts requests, failures, latency and clients`() {
        val items = listOf(1.0, 2.0, 3.0, 4.0, 100.0).mapIndexed { i, d ->
            LiveItem(entry(durMs = d, ip = if (i < 3) "9.9.9.9" else "8.8.8.8"), jellyfin, if (i == 4) LiveKind.Error else LiveKind.Ok, 0)
        }
        val sum = RouteMapLive.summarize(items)
        assertEquals(5, sum.requests)
        assertEquals(1, sum.errors)
        assertEquals(3.0, sum.p50!!, 0.0)
        assertEquals(100.0, sum.p95!!, 0.0)
        assertEquals("9.9.9.9" to 3, sum.topClients.first())
    }

    @Test
    fun `only positive whole numbers are accepted as decision ids`() {
        assertEquals(42L, RouteMapLive.decisionId("42"))
        assertEquals(7L, RouteMapLive.decisionId(7))
        listOf("../x", "1/2", "-3", "1.5", "", "0", "01", "99999999999999999999").forEach {
            assertNull(it, RouteMapLive.decisionId(it))
        }
        assertNull(RouteMapLive.decisionId(1.5))
        assertNull(RouteMapLive.decisionId(-4))
        assertFalse(RouteMapLive.isCrowdSec("authelia"))
        assertTrue(RouteMapLive.isCrowdSec("My-CrowdSec-Bouncer@file"))
    }
}
