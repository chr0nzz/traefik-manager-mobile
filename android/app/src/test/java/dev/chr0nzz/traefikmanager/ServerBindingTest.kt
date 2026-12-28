package dev.chr0nzz.traefikmanager

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import dev.chr0nzz.traefikmanager.data.model.MiddlewareKey
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareFormViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private fun RouteRawViewModel.open() = load(RouteKey("a.yml::web", "http", true))

private fun RouteFormViewModel.open() = loadRoute(RouteKey("a.yml::web", "http", true))

private fun MiddlewareFormViewModel.open() = load(MiddlewareKey("http", "gzip", "a.yml"))

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ServerBindingTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shared = """{"ok":false,"needsConfirm":true,"sharedChanges":[{"name":"auth","file":"s.yml"}]}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        manager.routes += FakeRoute("web", "http")
        manager.middlewares += FakeMiddleware("gzip", "http")
    }

    @After
    fun tearDown() {
        scope.cancel()
        manager.server.shutdown()
        Dispatchers.resetMain()
    }

    private suspend fun wiring(): ServerWiring =
        ServerWiring(folder, scope).also { it.connections.save(manager.url, "k") }

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) { while (!done()) delay(10) }

    private suspend fun ServerWiring.toAgent() {
        preferences.setActiveAgent("a1")
        until { serverScope.activeAgentId.value == "a1" }
        delay(300)
    }

    private suspend fun raw(wiring: ServerWiring): RouteRawViewModel = RouteRawViewModel(wiring.routes).also { model ->
        model.open()
        until { !model.state.value.loading }
        model.content.setTextAndPlaceCursorAtEnd("http: {mine: 1}")
    }

    @Test
    fun `raw text never goes to a server chosen later`() = runBlocking {
        val wiring = wiring()
        val model = raw(wiring)
        wiring.toAgent()
        model.save()
        delay(500)
        assertEquals(emptyList<String>(), manager.writes.toList())
        assertEquals(false, model.state.value.saved)
    }

    @Test
    fun `a yes after a server change sends nothing`() = runBlocking {
        val wiring = wiring()
        val model = raw(wiring)
        manager.raw = { manager.ok(shared, 409) }
        model.save()
        until { model.state.value.question != null }
        wiring.toAgent()
        model.confirm()
        delay(500)
        assertEquals(listOf("/api/routes/a.yml::web/raw"), manager.writes.toList())
    }

    @Test
    fun `a second save while one runs does nothing`() = runBlocking {
        val model = raw(wiring())
        val gate = CountDownLatch(1)
        manager.raw = { gate.await(10, TimeUnit.SECONDS); manager.ok("""{"ok":true}""") }
        model.save()
        until { manager.writes.size == 1 }
        model.save()
        delay(500)
        gate.countDown()
        until { model.state.value.saved }
        assertEquals(1, manager.writes.size)
    }

    @Test
    fun `the route form stays with its server`() = runBlocking {
        val wiring = wiring()
        val model = RouteFormViewModel(wiring.routes, DashboardRepository(wiring.provider, wiring.snapshots, wiring.serverScope, scope))
        model.open()
        until { model.state.value.form.isEdit && !model.state.value.loading }
        model.update { it.copy(entryPoints = listOf("web"), advancedRule = true, httpRule = "Host(`x`)", backends = listOf(it.backends.first().copy(host = "10.0.0.1", port = "80"))) }
        assertEquals(null, model.state.value.form.validationError)
        wiring.toAgent()
        model.save()
        delay(500)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `the middleware form stays with its server`() = runBlocking {
        val wiring = wiring()
        val model = MiddlewareFormViewModel(MiddlewaresRepository(wiring.provider, wiring.routes), wiring.routes)
        model.open()
        until { model.state.value.form.isEdit && !model.state.value.loading }
        wiring.toAgent()
        model.save()
        delay(500)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }
}
