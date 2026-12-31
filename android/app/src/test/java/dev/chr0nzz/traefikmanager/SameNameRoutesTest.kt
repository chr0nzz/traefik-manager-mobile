package dev.chr0nzz.traefikmanager

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import dev.chr0nzz.traefikmanager.data.model.RawRouteSave
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteProtocol
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SameNameRoutesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("1.17.3")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val models = mutableListOf<ViewModel>()
    private val http = FakeRoute("web", "http")
    private val tcp = FakeRoute("web", "tcp")

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        manager.server.shutdown()
        Dispatchers.resetMain()
    }

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) { while (!done()) delay(20) }

    private inner class On(val wiring: ServerWiring, val server: ApiState.Ready) {
        val repo get() = wiring.routes

        suspend fun route(protocol: String, enabled: Boolean = true): Route =
            repo.loadOn(server).routes.first { it.protocol == protocol && it.enabled == enabled }

        suspend fun edit(route: Route, to: RouteProtocol = RouteProtocol.from(route.protocol)) = repo.save(
            RouteForm(name = route.name, protocol = to, isEdit = true, originalId = route.id, originalName = route.name, configFile = "a.yml"),
            route.key,
            server,
        )
    }

    private suspend fun connect(vararg routes: FakeRoute, typed: Boolean = false, agent: Boolean = false): On {
        manager.routes += routes
        manager.typed = typed
        val wiring = ServerWiring(folder, scope)
        wiring.connections.save(manager.url, null)
        if (agent) {
            wiring.preferences.setActiveAgent("a1")
            until { wiring.serverScope.activeAgentId.value == "a1" }
        }
        val server = withTimeout(10_000) {
            var now = wiring.routes.server()
            while (agent && now.agentId != "a1") { delay(50); now = wiring.routes.server() }
            now
        }
        return On(wiring, server)
    }

    private suspend fun refused(work: suspend () -> Unit): UiText {
        try {
            work()
        } catch (exception: LocalizedException) {
            return exception.text
        }
        fail("expected a refusal")
        error("")
    }

    private fun sentType(body: String) = (Json.parseToJsonElement(body).jsonObject["protocol"] as? JsonPrimitive)?.content

    private fun everyCall(on: On, protocol: String) = runBlocking {
        val route = on.route(protocol)
        on.edit(route)
        assertEquals(protocol, manager.forms.last()["originalProtocol"])
        assertEquals(protocol, on.repo.rawYaml(route.key, route.name, on.server).proto)
        assertTrue(manager.reads.toString(), manager.reads.any { it.contains("/raw?") && it.contains("protocol=$protocol") })
        on.repo.saveRawYaml(route.key, route.name, RawRouteSave("$protocol: {}"), on.server)
        assertEquals(protocol, sentType(manager.bodies.last()))
        on.repo.toggle(route, on.server)
        assertEquals(protocol, sentType(manager.bodies.last()))
        assertEquals(false, manager.routes.single { it.protocol == protocol }.enabled)
    }

    @Test
    fun `every call names the type of a unique route`() = everyCall(runBlocking { connect(tcp) }, "tcp")

    @Test
    fun `every call names the type of a unique agent route`() = everyCall(runBlocking { connect(tcp, agent = true) }, "tcp")

    @Test
    fun `a new type is sent next to the one the route has`() = runBlocking {
        val on = connect(tcp)
        on.edit(on.route("tcp"), to = RouteProtocol.Udp)
        assertEquals(listOf("udp", "tcp"), manager.forms.last().let { listOf(it["protocol"], it["originalProtocol"]) })
    }

    @Test
    fun `a new route names no former type`() = runBlocking {
        val on = connect()
        on.repo.save(RouteForm(name = "new", configFile = "a.yml"), null, on.server)
        assertNull(manager.forms.last()["originalProtocol"])
    }

    @Test
    fun `a unique route asks a released server nothing more`() = runBlocking {
        val on = connect(http)
        everyCall(on, "http")
        assertTrue(manager.reads.none { it.startsWith("/openapi") })
    }

    private fun bothTwins(agent: Boolean) = runBlocking {
        val on = connect(http, tcp, typed = true, agent = agent)
        everyCall(on, "tcp")
        assertEquals(true, manager.routes.single { it.protocol == "http" }.enabled)
        manager.routes.clear()
        manager.routes += listOf(http, tcp)
        everyCall(on, "http")
        assertEquals(true, manager.routes.single { it.protocol == "tcp" }.enabled)
    }

    @Test
    fun `twins are told apart on a server that knows the type`() = bothTwins(agent = false)

    @Test
    fun `agent twins are told apart on a server that knows the type`() = bothTwins(agent = true)

    private fun nothingFor(on: On, protocol: String, enabled: Boolean = true) = runBlocking {
        val route = on.route(protocol, enabled)
        val texts = listOf(
            refused { on.edit(route) },
            refused { on.repo.rawYaml(route.key, route.name, on.server) },
            refused { on.repo.saveRawYaml(route.key, route.name, RawRouteSave("x"), on.server) },
            refused { on.repo.toggle(route, on.server) },
        )
        texts.forEach { assertEquals(R.string.error_route_twin, (it as UiText.Res).id) }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `twins are refused on released servers`() = runBlocking {
        val on = connect(http, tcp)
        nothingFor(on, "http")
        nothingFor(on, "tcp")
    }

    @Test
    fun `agent twins are refused on released servers`() = nothingFor(runBlocking { connect(http, tcp, agent = true) }, "tcp")

    @Test
    fun `a server that does not describe itself counts as released`() = runBlocking {
        val on = connect(http, tcp, typed = true)
        manager.spec = { manager.ok("{}", 500) }
        nothingFor(on, "tcp")
        manager.spec = { manager.ok("<html>Sign in</html>") }
        nothingFor(on, "tcp")
    }

    @Test
    fun `the same route live and saved as disabled is refused everywhere`() = runBlocking {
        val on = connect(http, http.copy(enabled = false), typed = true)
        nothingFor(on, "http")
        nothingFor(on, "http", enabled = false)
    }

    private fun staleYes(agent: Boolean) = runBlocking {
        val on = connect(http, tcp, typed = true, agent = agent)
        listOf("1.17.4", "2.0.0", "v1.17.3", "1.17.3-beta.1", "\"1.17.3\"", "").forEach {
            manager.describes = it
            nothingFor(on, "tcp")
            assertEquals(it, R.string.error_route_twin, (refused { on.repo.delete(on.route("tcp"), on.server) } as UiText.Res).id)
        }
        manager.describes = null
        everyCall(on, "tcp")
    }

    @Test
    fun `a description of another version proves nothing`() = staleYes(agent = false)

    @Test
    fun `a description of another version proves nothing for an agent`() = staleYes(agent = true)

    @Test
    fun `a host that does not tell its version proves nothing`() = runBlocking {
        val on = connect(http, tcp, typed = true)
        listOf(500 to "{}", 200 to "{}", 200 to """{"version":""}""").forEach { (code, body) ->
            manager.before = { request -> if (request.path.orEmpty().startsWith("/api/manager/version")) manager.ok(body, code) else null }
            nothingFor(on, "tcp")
        }
    }

    private fun answeredType(shown: String) {
        manager.before = { request ->
            if (request.method == "GET" && request.path.orEmpty().contains("/raw")) {
                manager.ok("""{"raw":"x: {}","configFile":"a.yml"$shown,"fingerprints":{}}""")
            } else {
                null
            }
        }
    }

    @Test
    fun `raw YAML of another type does not open`() = runBlocking {
        val on = connect(http, tcp, typed = true)
        answeredType(""","proto":"http"""")
        val model = RouteRawViewModel(on.repo).also { models += it }
        model.load(on.route("tcp").key)
        until { !model.state.value.loading }
        assertEquals(UiText.of(R.string.error_item_gone, "web"), model.state.value.loadError)
        assertEquals("", model.content.text.toString())
        manager.routes.remove(http)
        refused { on.route("tcp").let { on.repo.rawYaml(it.key, it.name, on.server) } }
        Unit
    }

    @Test
    fun `raw YAML without a type or in capitals opens as before`() = runBlocking {
        val on = connect(tcp)
        val route = on.route("tcp")
        listOf("", ""","proto":""""", ""","proto":null""", ""","proto":"TCP"""").forEach {
            answeredType(it)
            assertEquals("x: {}", on.repo.rawYaml(route.key, route.name, on.server).raw)
        }
    }

    @Test
    fun `raw YAML of every demo route opens`() = runBlocking {
        val wiring = ServerWiring(folder, scope)
        wiring.connections.enterDemo()
        val server = withTimeout(10_000) { wiring.routes.server() }
        val routes = wiring.routes.loadOn(server).routes
        assertTrue(routes.any { it.protocol != "http" })
        routes.forEach { assertTrue(it.id, wiring.routes.rawYaml(it.key, it.name, server).raw.isNotEmpty()) }
    }

    @Test
    fun `the description is asked again for every action`() = runBlocking {
        val asked = mutableListOf<String?>()
        manager.before = { request -> if (request.path.orEmpty().startsWith("/openapi")) asked += request.getHeader("Cache-Control"); null }
        val on = connect(http, tcp, typed = true)
        on.edit(on.route("tcp"))
        on.edit(on.route("tcp"))
        assertEquals(listOf("no-cache", "no-cache"), asked)
    }

    @Test
    fun `a delete beside a twin works on a server that knows the type`() = runBlocking {
        val on = connect(http, tcp, typed = true)
        on.repo.delete(on.route("tcp"), on.server)
        assertEquals("tcp", manager.forms.last()["protocol"])
        assertEquals(listOf(http), manager.routes.toList())
    }

    private fun form(on: On): RouteFormViewModel =
        RouteFormViewModel(on.repo, DashboardRepository(on.wiring.provider, on.wiring.snapshots, on.wiring.serverScope, scope)).also { models += it }

    @Test
    fun `the form warns about a twin only on a released server`() = runBlocking {
        val on = connect(http, tcp)
        val key = on.route("tcp").key
        val old = form(on)
        old.loadRoute(key)
        until { old.state.value.form.isEdit && !old.state.value.loading }
        assertEquals(R.string.error_route_twin, (old.state.value.error as UiText.Res).id)
        manager.typed = true
        val new = form(on)
        new.loadRoute(key)
        until { new.state.value.form.isEdit && !new.state.value.loading }
        assertNull(new.state.value.error)
        assertEquals(RouteProtocol.Tcp, new.state.value.form.protocol)
    }

    @Test
    fun `a refused edit shows the reason, keeps the input and is sent once`() = runBlocking {
        val on = connect(tcp, typed = true)
        val model = form(on)
        model.loadRoute(on.route("tcp").key)
        until { model.state.value.form.isEdit && !model.state.value.loading }
        manager.saving = { manager.ok("""{"ok":false,"message":"A route named mine already exists"}""", 409) }
        model.update { it.copy(name = "mine", backends = listOf(it.backends.first().copy(host = "10.0.0.7", port = "5432"))) }
        model.save()
        until { model.state.value.error != null }
        assertEquals(UiText.Raw("A route named mine already exists"), model.state.value.error)
        assertEquals("mine", model.state.value.form.name)
        assertEquals("10.0.0.7", model.state.value.form.backends.first().host)
        assertEquals(false, model.state.value.saved)
        delay(300)
        assertEquals(listOf("/save"), manager.writes.toList())
    }

    @Test
    fun `a refused raw save shows the reason, keeps the text and is sent once`() = runBlocking {
        val on = connect(http, tcp, typed = true)
        val model = RouteRawViewModel(on.repo).also { models += it }
        model.load(on.route("tcp").key)
        until { !model.state.value.loading }
        assertEquals(null to "tcp", model.state.value.loadError to model.state.value.proto)
        val text = "This agent cannot tell apart routes that share the name web, so nothing was changed. Update the agent first."
        manager.raw = { manager.ok("""{"ok":false,"code":"route_type_unsupported","params":{"name":"web"},"error":"$text"}""", 409) }
        model.content.setTextAndPlaceCursorAtEnd("tcp: {mine: 1}")
        model.save()
        until { model.state.value.error != null }
        assertEquals(UiText.Raw(text), model.state.value.error)
        assertEquals("tcp: {mine: 1}", model.content.text.toString())
        assertNull(model.state.value.question)
        delay(300)
        assertEquals(1, manager.writes.size)
    }
}
