package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareChoice
import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.ServerRules
import dev.chr0nzz.traefikmanager.data.model.chosen
import dev.chr0nzz.traefikmanager.data.model.key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ServerRulesTest {

    private fun route(protocol: String, enabled: Boolean = true, id: String = "a::x", file: String = "a", provider: String = "file") =
        Route(id = id, name = "x", protocol = protocol, enabled = enabled, configFile = file, provider = provider)

    private val http = route("http")
    private val tcp = route("tcp")
    private val off = route("http", enabled = false)

    @Test
    fun `only a server that knows protocols may delete beside a twin`() {
        listOf("2.0.0-beta.1", "2.0.0-beta.2", "v2.1.0", "10.0.0").forEach {
            assertNull(it, ServerRules.routeDeleteHits(it, tcp, listOf(http, tcp)))
        }
        listOf("1.17.3", "1.99.0", "1.10.1", "", "dev", "2", null).forEach {
            assertEquals(http, ServerRules.routeDeleteHits(it, tcp, listOf(http, tcp)))
        }
    }

    @Test
    fun `a disabled twin is safe from 1_17_2 on`() {
        listOf("1.17.2", "1.17.3").forEach {
            assertNull(ServerRules.routeDeleteHits(it, tcp, listOf(off, tcp)))
            assertNull(ServerRules.routeDeleteHits(it, off, listOf(off, tcp)))
        }
        listOf("1.17.1", null).forEach {
            assertNotNull(ServerRules.routeDeleteHits(it, tcp, listOf(off, tcp)))
            assertNotNull(ServerRules.routeDeleteHits(it, off, listOf(off, tcp)))
        }
    }

    @Test
    fun `other ids and other providers are no twins`() {
        val others = listOf(tcp, route("http", id = "b::x", file = "b"), route("http", provider = "docker"))
        assertNull(ServerRules.routeDeleteHits(null, tcp, others))
        assertNotNull(ServerRules.routeDeleteHits(null, tcp.copy(configFile = ""), others))
    }

    @Test
    fun `switching off needs a single route, switching on only no live one of the same kind`() {
        assertEquals(http, ServerRules.toggleHits(tcp, listOf(http, tcp)))
        assertNull(ServerRules.toggleHits(off, listOf(off, tcp)))
        assertEquals(http, ServerRules.toggleHits(off, listOf(off, http)))
        assertNull(ServerRules.toggleHits(tcp, listOf(tcp)))
    }

    @Test
    fun `only a described field proves that a server reads the type`() {
        val head = "openapi: 3.1.0\ninfo:\n  title: API\n  version: 2.0.0-beta.3\n  description: |\n    text\n\n"
        val field = "                originalProtocol: { type: string }\n"
        assertEquals(true, ServerRules.knowsRouteType(head + field, "2.0.0-beta.3"))
        listOf(null, "", head, field, head + "text: originalProtocol: x", "<p>originalProtocol</p>").forEach {
            assertEquals(it, false, ServerRules.knowsRouteType(it, "2.0.0-beta.3"))
        }
        listOf(null, "", "2.0.0-beta.2", "2.0.0", "v2.0.0-beta.3", "2.0.0-beta.30").forEach {
            assertEquals(it, false, ServerRules.knowsRouteType(head + field, it))
        }
        val elsewhere = "info:\n  title: API\npaths:\n  version: 1.0.0\n"
        assertEquals(false, ServerRules.knowsRouteType(elsewhere + field, "1.0.0"))
    }

    @Test
    fun `the version is found in the real descriptions`() {
        val v1 = """
            openapi: 3.1.0
            info:
              title: Traefik Manager API
              version: 1.17.3
              description: |
                REST API powering the Traefik Manager web UI and official mobile app.

                            originalProtocol: { type: string, enum: [http, tcp, udp], description: The type the edited route has now. Needed when several routes have this ID }
        """.trimIndent()
        val v2 = """
            openapi: 3.1.0
            info:
              title: Traefik Manager API
              version: 2.0.0-beta.2
              description: |
                REST API powering the Traefik Manager web UI and official mobile app.

                            originalProtocol: { type: string, enum: [http, tcp, udp], description: The type the edited route has now. Needed when several routes have this ID }
        """.trimIndent()
        assertEquals(true, ServerRules.knowsRouteType(v1, "1.17.3"))
        assertEquals(true, ServerRules.knowsRouteType(v2, "2.0.0-beta.2"))
        assertEquals(false, ServerRules.knowsRouteType(v1, "2.0.0-beta.2"))
        assertEquals(false, ServerRules.knowsRouteType(v2, "1.17.3"))
    }

    @Test
    fun `a long description without a version is answered quickly`() {
        val long = "info:\n" + "    more text\n".repeat(400) + "      originalProtocol: x\n"
        val started = System.nanoTime()
        assertEquals(false, ServerRules.knowsRouteType(long, "1.17.3"))
        val seconds = (System.nanoTime() - started) / 1e9
        assertEquals("took $seconds s", true, seconds < 5)
    }

    @Test
    fun `a known type leaves only a twin of the same kind`() {
        assertEquals(http, ServerRules.editHits(tcp.key, listOf(http, tcp), typed = false))
        assertNull(ServerRules.editHits(tcp.key, listOf(http, tcp), typed = true))
        assertEquals(off, ServerRules.editHits(http.key, listOf(http, off, tcp), typed = true))
    }

    @Test
    fun `middlewares need 1_17_3`() {
        val a = MiddlewareDef(name = "m", type = "http", configFile = "a")
        val b = MiddlewareDef(name = "m", type = "tcp", configFile = "a")
        val c = MiddlewareDef(name = "m", type = "tcp", configFile = "c")
        assertNull(ServerRules.middlewareDeleteHits("1.17.3", b, listOf(a, b)))
        assertEquals(a, ServerRules.middlewareDeleteHits("1.17.2", b, listOf(a, b)))
        assertNull(ServerRules.middlewareDeleteHits("1.17.2", a, listOf(a, c)))
        assertEquals(b, MiddlewareChoice.of(b, listOf(a, b, c)).find(listOf(a, b, c)))
    }

    @Test
    fun `a key survives its text and finds the route again after a toggle`() {
        val key = RouteKey.decode(tcp.key.encode())
        assertEquals(tcp.key, key)
        assertEquals(tcp, listOf(http, tcp).chosen(key))
        assertEquals(tcp.copy(enabled = false), listOf(http, tcp.copy(enabled = false)).chosen(key))
        assertNull(RouteKey.decode("nonsense"))
    }

    @Test
    fun `the file field counts only next to the type and the running version`() {
        val head = "openapi: 3.1.0\ninfo:\n  title: API\n  version: 1.17.4\npaths:\n  about originalConfigFile: no\n"
        val type = "                originalProtocol: { type: string }\n"
        val file = "                originalConfigFile: { type: string }\n"
        assertTrue(ServerRules.knowsRouteFile(head + type + file, "1.17.4"))
        assertFalse(ServerRules.knowsRouteFile(head + type, "1.17.4"))
        assertFalse(ServerRules.knowsRouteFile(head + file, "1.17.4"))
        listOf("1.17.3", "v1.17.4", "", null).forEach { assertFalse(ServerRules.knowsRouteFile(head + type + file, it)) }
        assertFalse(ServerRules.knowsRouteFile(null, "1.17.4"))
        val started = System.nanoTime()
        assertFalse(ServerRules.knowsRouteFile(head + "\n \t".repeat(20_000) + type, "1.17.4"))
        assertTrue(System.nanoTime() - started < 5_000_000_000)
    }
}
