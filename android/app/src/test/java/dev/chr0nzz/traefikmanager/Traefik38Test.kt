package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.api.DemoApi
import dev.chr0nzz.traefikmanager.data.model.BackendServer
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplates
import dev.chr0nzz.traefikmanager.data.model.ResolverForm
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.Route38Form
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteFormEncoder
import dev.chr0nzz.traefikmanager.data.model.StaticEntries
import dev.chr0nzz.traefikmanager.data.model.SystemForm
import dev.chr0nzz.traefikmanager.data.model.Traefik38
import dev.chr0nzz.traefikmanager.data.model.TraefikService
import dev.chr0nzz.traefikmanager.data.model.WizardValues
import dev.chr0nzz.traefikmanager.ui.services.ServiceDraft
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Traefik38Test {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `the options need Traefik 3 8 and Traefik Manager 1 16`() {
        for (version in listOf("3.8.0", "v3.8.0-rc.1", "3.10.2", "4.0.0")) assertTrue(version, Traefik38.traefik(version))
        for (version in listOf("3.7.20", "2.11.64", "", null)) assertFalse("$version", Traefik38.traefik(version))
        assertTrue(Traefik38.supported("3.8.0", "1.16.0"))
        assertTrue(Traefik38.supported("3.8.0", "2.0.0"))
        assertFalse(Traefik38.supported("3.8.0", "1.15.9"))
        assertFalse(Traefik38.supported("3.8.0", null))
        assertFalse(Traefik38.supported("3.7.20", "1.16.0"))
    }

    @Test
    fun `the detail pane shows timeouts only when one is set`() {
        assertNull(Traefik38.timeouts(null, null))
        assertNull(Traefik38.timeouts("", " "))
        assertEquals("30s" to "0s", Traefik38.timeouts("30s", "0s"))
        assertEquals("-" to "60s", Traefik38.timeouts(null, "60s"))
        assertEquals("5s" to "-", Traefik38.timeouts("5s", ""))
    }

    private fun fields(options: Route38Form, form: RouteForm = RouteForm(name = "a", backends = listOf(BackendServer(host = "h")))) =
        RouteFormEncoder.fields(form.copy(options38 = options), null).toMap()

    @Test
    fun `hidden route fields are not sent`() {
        val sent = fields(Route38Form(routerRead = "5s", certNames = "a.b"))
        assertTrue(sent.keys.none { it in ROUTE_KEYS })
    }

    @Test
    fun `shown route fields are sent even when empty`() {
        val sent = fields(Route38Form(routerRead = " 5s ", certNames = "a.b\nc.d", routerShown = true, backendShown = true))
        assertEquals("5s", sent["routerReadTimeout"])
        assertEquals("", sent["routerWriteTimeout"])
        assertEquals("", sent["backendReadTimeout"])
        assertEquals("a.b\nc.d", sent["peerCertSans"])
    }

    @Test
    fun `a route keeps values already in the file on an older Traefik`() {
        val route = json.decodeFromString<Route>(
            """{"name":"a","routerReadTimeout":"","routerWriteTimeout":"","peerCertSans":["a.b","c.d"]}""",
        )
        val old = Route38Form.of(route, supported = false)
        assertFalse(old.routerShown)
        assertTrue(old.backendShown)
        assertEquals("a.b\nc.d", old.certNames)
        assertFalse(Route38Form.of(Route(), supported = false).backendShown)
        assertTrue(Route38Form.of(null, supported = true).routerShown)
    }

    @Test
    fun `the demo shows the options`() = runBlocking {
        val demo = DemoApi()
        assertTrue(Traefik38.supported(demo.traefikVersion().version, demo.managerVersion().version))
        val routes = demo.routes()
        val api = routes.apps.first { it.name == "api" }
        assertEquals("api-service", api.serviceName)
        assertTrue(Route38Form.of(api, supported = false).routerShown)
        assertEquals(2, api.peerCertSans.size)
        assertTrue(routes.middlewares.any { MiddlewareTemplates.kindOf(it.yaml) == "tap" })
        val services = demo.services(null).http
        assertTrue(services.any { it.mirroring?.streamBody == true })
        assertTrue(services.any { it.name == "api-service@file" })
        val parsed = demo.staticConfig(null).parsed
        assertEquals("v2", SystemForm.read(parsed).pluginRuntime)
        val resolver = StaticEntries.resolvers(parsed).first()
        assertFalse(ResolverForm.read(resolver.first, resolver.second).reuseKey)
    }

    private fun draft(body: String) = ServiceDraft.of("m@file", json.decodeFromString<TraefikService>(body))

    @Test
    fun `stream body is only sent when it is shown on a mirroring service`() {
        val draft = draft("""{"name":"m@file","mirroring":{"service":"a","mirrors":[{"name":"b","percent":10}]}}""")
        assertNull(draft.payload().streamBody)
        assertEquals(false, draft.copy(streamBodyShown = true).payload().streamBody)
        assertNull(draft.copy(streamBodyShown = true, type = "weighted").payload().streamBody)
        val on = draft("""{"name":"m@file","mirroring":{"service":"a","streamBody":true}}""")
        assertEquals(true, on.payload().streamBody)
    }

    private fun parse(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun `static options are only sent when shown`() {
        val off = ResolverForm.read("le", parse("""{"acme":{"reusePrivateKey":false}}"""))
        assertFalse(off.reuseKey)
        assertTrue(off.shows38(false))
        assertEquals("false", off.data(true)["reuse_private_key"]!!.jsonPrimitive.content)
        val plain = ResolverForm.read("le", JsonObject(emptyMap()))
        assertTrue(plain.reuseKey)
        assertFalse(plain.shows38(false))
        assertNull(plain.data()["reuse_private_key"])
        val system = SystemForm.read(parse("""{"experimental":{"defaultRuntimeVersion":"v2"}}"""))
        assertTrue(system.shows38(false))
        assertEquals("v2", system.data(true)["plugin_runtime"]!!.jsonPrimitive.content)
        assertNull(SystemForm.read(JsonObject(emptyMap())).data()["plugin_runtime"])
    }

    private fun build(id: String, text: Map<String, String>, toggles: Map<String, Boolean>): String {
        val wizard = MiddlewareTemplates.byId(id)!!
        return wizard.build(WizardValues(text, toggles, wizard.fields))
    }

    @Test
    fun `buffering can stream both directions`() {
        assertEquals(
            "buffering:\n  maxRequestBodyBytes: 1\n  maxResponseBodyBytes: 2\n  disableRequestBuffer: true\n  disableResponseBuffer: true",
            build("buffering", mapOf("request" to "1", "response" to "2"), mapOf("noRequest" to true, "noResponse" to true)),
        )
        assertNotNull(MiddlewareTemplates.problem("buffering", mapOf("retry" to "x"), mapOf("noResponse" to true)))
        assertNull(MiddlewareTemplates.problem("buffering", mapOf("retry" to "x"), emptyMap()))
    }

    @Test
    fun `tap matches the web output`() {
        assertEquals(
            "tap:\n  request:\n    service: \"audit\"\n    path: \"/r\"\n    recordBody: true\n    maxRecordBodySize: 4096\n    rejectOnRecordError: true" +
                "\n  response:\n    service: \"audit2\"\n    timeout: \"5s\"\n    requestHeaders:\n      - \"X-Request-Id\"\n      - \"X-B\"",
            build(
                "tap",
                mapOf(
                    "req.service" to "audit", "req.path" to "/r", "req.body" to "4096",
                    "res.service" to "audit2", "res.timeout" to "5s", "res.headers" to "X-Request-Id\nX-B",
                ),
                mapOf("req" to true, "req.reject" to true, "res" to true),
            ),
        )
    }

    @Test
    fun `tap needs a direction and a service`() {
        assertNotNull(MiddlewareTemplates.problem("tap", emptyMap(), mapOf("req" to false, "res" to false)))
        assertNotNull(MiddlewareTemplates.problem("tap", emptyMap(), mapOf("req" to true)))
        assertNull(MiddlewareTemplates.problem("tap", mapOf("req.service" to "a"), mapOf("req" to true)))
    }

    @Test
    fun `an older Traefik is not offered the new wizard fields`() {
        val tap = MiddlewareTemplates.byId("tap")!!
        assertFalse(MiddlewareTemplates.offered(tap, false))
        assertTrue(MiddlewareTemplates.offered(tap, true))
        val buffering = MiddlewareTemplates.byId("buffering")!!
        assertEquals(3, MiddlewareTemplates.visibleFields(buffering, emptyMap(), false).size)
        assertEquals(5, MiddlewareTemplates.visibleFields(buffering, emptyMap(), true).size)
        assertEquals(listOf("req", "res"), MiddlewareTemplates.visibleFields(tap, emptyMap(), true).map { it.key })
        assertTrue(MiddlewareTemplates.visibleFields(tap, mapOf("res" to true), true).any { it.key == "res.headers" })
    }

    private companion object {
        val ROUTE_KEYS = setOf(
            "routerReadTimeout", "routerWriteTimeout", "backendReadTimeout", "backendWriteTimeout", "peerCertSans",
        )
    }
}
