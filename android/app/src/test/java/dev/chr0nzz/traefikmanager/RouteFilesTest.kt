package dev.chr0nzz.traefikmanager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import dev.chr0nzz.traefikmanager.data.model.MiddlewareForm
import dev.chr0nzz.traefikmanager.data.model.RawRouteSave
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteProtocol
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.model.chosen
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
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
class RouteFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("1.17.3")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val models = mutableListOf<ViewModel>()
    private val inA = FakeRoute("web", "http", bare = true)
    private val inB = inA.copy(file = "b.yml")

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

    private inner class On(val repo: RoutesRepository, val server: ApiState.Ready) {
        suspend fun route(file: String): Route = repo.loadOn(server).routes.first { it.configFile == file }

        suspend fun edit(route: Route, file: String = route.configFile, name: String = route.name) = repo.save(
            RouteForm(name = name, protocol = RouteProtocol.from(route.protocol), isEdit = true, originalId = route.id, originalName = route.name, configFile = file),
            route.key,
            server,
        )
    }

    private suspend fun connect(vararg routes: FakeRoute, knows: Boolean, agent: Boolean = true): On {
        manager.routes += routes
        manager.typed = knows
        manager.placed = knows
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
        return On(wiring.routes, server)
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

    private suspend fun twinRefusal(work: suspend () -> Unit) {
        val before = manager.writes.size
        assertEquals(R.string.error_route_twin, (refused(work) as UiText.Res).id)
        assertEquals(before, manager.writes.size)
    }

    private fun sentFile(body: String) = (Json.parseToJsonElement(body).jsonObject["configFile"] as? JsonPrimitive)?.content

    private fun rawRead() = manager.reads.last { it.contains("/raw") }

    private suspend fun everyCall(on: On, file: String) {
        val route = on.route(file)
        val named = file.ifEmpty { null }
        on.edit(route)
        assertEquals(named, manager.forms.last()["originalConfigFile"])
        on.repo.rawYaml(route.key, route.name, on.server)
        assertEquals(named != null, rawRead().contains("configFile="))
        assertTrue(rawRead(), named == null || rawRead().contains("configFile=$named"))
        on.repo.saveRawYaml(route.key, route.name, RawRouteSave("http: {}"), on.server)
        assertEquals(named, sentFile(manager.bodies.last()))
        on.repo.toggle(route, on.server)
        assertEquals(named, sentFile(manager.bodies.last()))
        assertEquals(false, manager.routes.single { it.file == file }.enabled)
        on.repo.delete(on.route(file), on.server)
        assertEquals(named, manager.forms.last()["configFile"])
    }

    @Test
    fun `every call names the file of a host route`() = runBlocking {
        everyCall(connect(inB.copy(bare = false), knows = false, agent = false), "b.yml")
        assertTrue(manager.reads.none { it.startsWith("/openapi") })
    }

    @Test
    fun `every call names the file of an agent route whose id has none`() = runBlocking {
        everyCall(connect(inB, knows = false), "b.yml")
        assertTrue(manager.reads.none { it.startsWith("/openapi") })
    }

    @Test
    fun `a route the list shows without a file names none`() = runBlocking {
        manager.deleting = { manager.ok("""{"ok":true}""").also { manager.forms += mapOf("none" to "") } }
        val on = connect(inA.copy(file = ""), knows = true)
        val route = on.route("")
        on.edit(route, file = "a.yml")
        assertNull(manager.forms.last()["originalConfigFile"])
        on.repo.rawYaml(route.key, route.name, on.server)
        assertTrue(rawRead(), !rawRead().contains("configFile"))
        on.repo.saveRawYaml(route.key, route.name, RawRouteSave("http: {}"), on.server)
        assertNull(sentFile(manager.bodies.last()))
        on.repo.toggle(route, on.server)
        assertNull(sentFile(manager.bodies.last()))
        var body = ""
        manager.before = { request -> if (request.path.orEmpty().startsWith("/delete/")) manager.ok("""{"ok":true}""").also { body = request.body.readUtf8() } else null }
        on.repo.delete(on.route(""), on.server)
        assertTrue(body, body.contains("protocol=http") && !body.contains("configFile"))
    }

    @Test
    fun `one id in two files is told apart on a server that knows the file`() = runBlocking {
        val on = connect(inA, inB, knows = true)
        everyCall(on, "b.yml")
        assertEquals(listOf(inA), manager.routes.toList())
        manager.routes += inB
        everyCall(on, "a.yml")
        assertEquals(listOf(inB), manager.routes.toList())
    }

    @Test
    fun `a move names the file now and the file to save in`() = runBlocking {
        val on = connect(inA, inB, knows = true)
        on.edit(on.route("a.yml"), file = "c.yml")
        assertEquals(listOf("c.yml", "a.yml"), manager.forms.last().let { listOf(it["configFile"], it["originalConfigFile"]) })
    }

    @Test
    fun `an old server is not asked to switch or open one of two files`() = runBlocking {
        val on = connect(inA, inB, knows = false)
        for (file in listOf("a.yml", "b.yml")) {
            val route = on.route(file)
            twinRefusal { on.repo.toggle(route, on.server) }
            twinRefusal { on.repo.rawYaml(route.key, route.name, on.server) }
            twinRefusal { on.repo.saveRawYaml(route.key, route.name, RawRouteSave("x"), on.server) }
        }
        manager.typed = true
        twinRefusal { on.repo.toggle(on.route("b.yml"), on.server) }
    }

    @Test
    fun `ordinary edits and deletes stay as they were on an old server`() = runBlocking {
        val on = connect(inA, inB, knows = false)
        on.edit(on.route("b.yml"))
        assertEquals("b.yml", manager.forms.last()["configFile"])
        on.repo.delete(on.route("b.yml"), on.server)
        assertEquals(listOf(inA), manager.routes.toList())
    }

    @Test
    fun `an old server is not asked to move a route onto its namesake`() = runBlocking {
        val on = connect(inA, inB, knows = false)
        twinRefusal { on.edit(on.route("a.yml"), file = "b.yml") }
        twinRefusal { on.edit(on.route("a.yml"), file = "b.yml", name = "other") }
        on.edit(on.route("a.yml"), file = "c.yml")
        assertEquals("c.yml", manager.forms.last()["configFile"])
    }

    @Test
    fun `an old host is not asked to move a route onto its namesake`() = runBlocking {
        val on = connect(inA.copy(bare = false), inB.copy(bare = false), knows = false, agent = false)
        twinRefusal { on.edit(on.route("a.yml"), file = "b.yml") }
    }

    @Test
    fun `the answers of a new server are shown and count as nothing done`() = runBlocking {
        val on = connect(inA, inB, knows = true)
        val route = on.route("a.yml")
        val before = on.repo.changes.value
        val answers = listOf(
            404 to """{"ok":false,"message":"T","error":"T"}""",
            409 to """{"ok":false,"message":"T","error":"T","code":"route_file_needed","params":{"name":"web","files":"a.yml, b.yml","field":"configFile"}}""",
            409 to """{"ok":false,"error":"T","code":"raw_file_unlisted","params":{"file":"a.yml"}}""",
            409 to """{"ok":false,"message":"T"}""",
        )
        for ((code, body) in answers) {
            manager.before = { request -> if (request.method == "POST" || request.path.orEmpty().contains("/raw")) manager.ok(body, code) else null }
            listOf<suspend () -> Unit>(
                { on.edit(route, file = "b.yml") },
                { on.repo.toggle(route, on.server) },
                { on.repo.delete(route, on.server) },
                { on.repo.rawYaml(route.key, route.name, on.server) },
                { on.repo.saveRawYaml(route.key, route.name, RawRouteSave("x"), on.server) },
            ).forEach { assertEquals(body, UiText.Raw("T"), refused(it)) }
        }
        assertEquals(before, on.repo.changes.value)
        val model = RouteRawViewModel(on.repo).also { models += it }
        manager.before = null
        model.load(route.key)
        until { !model.state.value.loading }
        manager.before = { request -> if (request.method == "POST") manager.ok(answers[1].second, 409) else null }
        model.save()
        until { model.state.value.error != null }
        assertEquals(false to "http: {}", model.state.value.saved to model.content.text.toString())
    }

    private suspend fun nothingChanges(vararg routes: FakeRoute, knows: Boolean, agent: Boolean) {
        val on = connect(*routes, knows = knows, agent = agent)
        val route = on.route("a.yml")
        val actions = mapOf<String, suspend () -> Unit>(
            "edit" to { on.edit(route) },
            "rename" to { on.edit(route, name = "renamed") },
            "move" to { on.edit(route, file = "c.yml") },
            "type" to {
                on.repo.save(
                    RouteForm(name = "web", protocol = RouteProtocol.from("tcp"), isEdit = true, originalId = route.id, originalName = "web", configFile = "a.yml"),
                    route.key,
                    on.server,
                )
            },
            "switch" to { on.repo.toggle(route, on.server) },
            "delete" to { on.repo.delete(route, on.server) },
            "raw" to { on.repo.saveRawYaml(route.key, route.name, RawRouteSave("x"), on.server) },
        )
        val done = actions.filterNot { (_, act) ->
            manager.routes.clear()
            manager.routes += routes
            val said = (runCatching { act() }.exceptionOrNull() as? LocalizedException)?.text as? UiText.Res
            said?.id == R.string.error_route_twin
        }.keys
        assertEquals(emptySet<String>(), done)
        assertEquals(emptyList<String>(), manager.writes.toList())
        assertEquals(routes.toList(), manager.routes.toList())
    }

    @Test
    fun `two routes the list cannot tell apart are never changed on an old host`() = runBlocking {
        val web = inA.copy(bare = false)
        nothingChanges(web, web, knows = false, agent = false)
    }

    @Test
    fun `two routes the list cannot tell apart are never changed on a new host`() = runBlocking {
        val web = inA.copy(bare = false)
        nothingChanges(web, web, knows = true, agent = false)
    }

    @Test
    fun `two routes the list cannot tell apart are never changed on an agent`() = runBlocking {
        nothingChanges(inA, inA, knows = false, agent = true)
    }

    @Test
    fun `two disabled routes the list cannot tell apart are not switched on`() = runBlocking {
        val off = inA.copy(enabled = false)
        val on = connect(off, off, knows = false)
        twinRefusal { on.repo.toggle(on.route("a.yml"), on.server) }
        twinRefusal { on.repo.delete(on.route("a.yml"), on.server) }
    }

    @Test
    fun `the form of a route the list cannot tell apart says so at once`() = runBlocking {
        val on = connect(inA, inA, knows = true)
        val key = on.route("a.yml").key
        assertEquals(key, on.repo.editHits(key, on.repo.loadOn(on.server).routes, on.server)?.key)
    }

    @Test
    fun `two middlewares the list cannot tell apart are never changed`() = runBlocking {
        manager.middlewares += listOf(FakeMiddleware("allow", "http"), FakeMiddleware("allow", "http"))
        val wiring = ServerWiring(folder, scope)
        wiring.connections.save(manager.url, null)
        val server = withTimeout(10_000) { wiring.routes.server() }
        val repo = MiddlewaresRepository(wiring.provider, wiring.routes)
        val allow = wiring.routes.loadOn(server).middlewares.first()
        listOf<suspend () -> Unit>({ repo.save(MiddlewareForm(name = "allow", isEdit = true), allow.key, server) }, { repo.delete(allow, server, force = true) })
            .forEach { assertEquals(R.string.middlewares_error_twin, (refused(it) as UiText.Res).id) }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `the chosen file stays chosen`() = runBlocking {
        val on = connect(inA, inB, knows = true)
        val all = on.repo.loadOn(on.server).routes
        assertEquals("b.yml", all.chosen(on.route("b.yml").key)?.configFile)
        assertNull(all.filter { it.configFile == "a.yml" }.chosen(on.route("b.yml").key))
        val off = all.map { if (it.configFile == "b.yml") it.copy(enabled = false) else it }
        assertEquals("b.yml", off.chosen(on.route("b.yml").key)?.configFile)
    }
}
