package dev.chr0nzz.traefikmanager

import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.chr0nzz.traefikmanager.data.model.BackendServer
import dev.chr0nzz.traefikmanager.data.model.MiddlewareChoice
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareFormScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareFormViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormScreen
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormViewModel
import dev.chr0nzz.traefikmanager.ui.services.ServiceDraft
import dev.chr0nzz.traefikmanager.ui.services.ServiceEditorSheet
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h500dp")
class FormRefusalTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hosts = mutableListOf<ScreenHost>()
    private val listener = RuntimeEnvironment.getApplication().getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private val sent = AtomicInteger()
    private val taken = "A route named web already exists"
    private val gone = "web has changed on the server or is gone, so nothing was done. Refresh and try again."

    @Before
    fun listen() {
        shadowOf(listener).setEnabled(true)
        shadowOf(listener).setTouchExplorationEnabled(true)
    }

    @After
    fun tearDown() {
        hosts.forEach { it.close() }
        scope.cancel()
        manager.server.shutdown()
    }

    private fun spoken(text: String): Int = shadowOf(listener).sentAccessibilityEvents
        .count { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && it.text.any { said -> said.toString() == text } }

    private fun wiring(): ServerWiring = ServerWiring(folder, scope).also { runBlocking { it.connections.save(manager.url, "k") } }

    private fun screen(content: @Composable () -> Unit): ScreenHost = ScreenHost(content = content).also { hosts += it }

    private fun routeForm(key: RouteKey?): Pair<RouteFormViewModel, ScreenHost> {
        val on = wiring()
        val model = RouteFormViewModel(on.routes, DashboardRepository(on.provider, on.snapshots, on.serverScope, scope))
        return model to screen { RouteFormScreen(route = key, onClose = {}, onSaved = {}, viewModel = model) }
    }

    private fun middlewareForm(key: MiddlewareChoice?): Pair<MiddlewareFormViewModel, ScreenHost> {
        val on = wiring()
        val model = MiddlewareFormViewModel(MiddlewaresRepository(on.provider, on.routes), on.routes)
        return model to screen { MiddlewareFormScreen(middleware = key?.encode(), onClose = {}, onSaved = {}, viewModel = model) }
    }

    private fun ScreenHost.refusedTwice(button: String, text: String, away: Float) {
        val before = spoken(text)
        repeat(2) { round ->
            scroll(away)
            assertFalse("hidden before round $round", inView(text))
            tap(button)
            await("the refusal in view, round $round") { inView(text) }
            await("the refusal spoken, round $round") { spoken(text) == before + round + 1 }
        }
    }

    @Test
    fun `a route the server refuses shows why, twice in a row`() {
        manager.routes += FakeRoute("web", "http", host = "x.example.com")
        manager.saving = { manager.ok("""{"ok":false,"message":"$taken"}""", 409) }
        val (model, screen) = routeForm(RouteKey("a.yml::web", "http", true, "a.yml"))
        screen.await("the form") { model.state.value.form.isEdit }
        model.update { it.copy(name = "kept", backends = listOf(BackendServer(host = "10.0.0.7", port = "80"))) }
        screen.refusedTwice("Save", taken, -10_000f)
        assertEquals("kept", model.state.value.form.name)
        assertTrue(model.state.value.form.isEdit)
    }

    @Test
    fun `a route form that is not complete shows why, twice in a row`() {
        val (model, screen) = routeForm(null)
        screen.await("the form") { !model.state.value.loading }
        val text = "A route name is required."
        screen.refusedTwice("Create", text, -10_000f)
    }

    @Test
    fun `a route that is gone says so on every save`() {
        val (model, screen) = routeForm(RouteKey("a.yml::web", "http", true, "a.yml"))
        screen.await("the form") { !model.state.value.loading && model.state.value.error != null }
        model.update { it.copy(name = "typed") }
        screen.settle()
        screen.refusedTwice("Create", gone, -10_000f)
        assertEquals("typed", model.state.value.form.name)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `a middleware that could not be loaded keeps saying so while the form is used`() {
        val (model, screen) = middlewareForm(MiddlewareChoice("http", "auth", "a.yml"))
        val text = "Could not load auth"
        screen.await("the reason") { screen.shows(text) }
        screen.type("typed")
        screen.settle()
        assertTrue(screen.texts().toString(), screen.shows(text))
        assertEquals("typed", model.state.value.form.name)
        screen.tap("TCP")
        screen.settle()
        assertTrue(screen.texts().toString(), screen.shows(text))
        screen.tap("Create")
        screen.settle()
        assertTrue(screen.texts().toString(), screen.inView(text))
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `a route that could not be loaded keeps saying so while the form is used`() {
        val (model, screen) = routeForm(RouteKey("a.yml::web", "http", true, "a.yml"))
        screen.await("the reason") { screen.shows(gone) }
        screen.type("typed")
        screen.settle()
        assertTrue(screen.texts().toString(), screen.shows(gone))
        assertEquals("typed", model.state.value.form.name)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `a middleware that could not be loaded opens at the reason`() {
        val (_, screen) = middlewareForm(MiddlewareChoice("http", "auth", "a.yml"))
        screen.await("the reason in view") { screen.inView("Could not load auth") }
    }

    @Test
    fun `a route that could not be loaded opens at the reason`() {
        val (_, screen) = routeForm(RouteKey("a.yml::web", "http", true, "a.yml"))
        screen.await("the reason in view") { screen.inView(gone) }
    }

    @Test
    fun `a middleware the server refuses shows why, twice in a row`() {
        manager.middlewares += FakeMiddleware("auth", "http")
        manager.before = { request ->
            if (request.path == "/save-middleware") manager.ok("""{"ok":false,"message":"$taken"}""", 409) else null
        }
        val (model, screen) = middlewareForm(MiddlewareChoice("http", "auth", "a.yml"))
        screen.await("the form") { model.state.value.form.isEdit }
        screen.refusedTwice("Save", taken, 10_000f)
        assertEquals("auth-http: {}", model.content.text.toString())
    }

    @Test
    fun `a saved route cannot be sent again while the form closes`() {
        manager.routes += FakeRoute("web", "http", host = "x.example.com")
        val (model, screen) = routeForm(RouteKey("a.yml::web", "http", true, "a.yml"))
        screen.await("the form") { model.state.value.form.isEdit }
        model.update { it.copy(backends = listOf(BackendServer(host = "10.0.0.7", port = "80"))) }
        screen.tap("Save")
        screen.await("the save") { model.state.value.saved }
        screen.settle()
        assertFalse(screen.canTap("Save"))
        model.save()
        screen.settle()
        assertEquals(1, manager.writes.count { it == "/save" })
    }

    @Test
    fun `a saved middleware cannot be sent again while the form closes`() {
        manager.middlewares += FakeMiddleware("auth", "http")
        manager.before = { if (it.path.orEmpty().startsWith("/save-middleware")) manager.ok("""{"ok":true}""").also { sent.incrementAndGet() } else null }
        val (model, screen) = middlewareForm(MiddlewareChoice("http", "auth", "a.yml"))
        screen.await("the form") { model.state.value.form.isEdit }
        screen.tap("Save")
        screen.await("the save") { model.state.value.saved }
        screen.settle()
        assertFalse(screen.canTap("Save"))
        model.save()
        screen.settle()
        assertEquals(1, sent.get())
    }

    @Test
    fun `a refused service is shown and spoken, twice in a row`() {
        var refusals by mutableIntStateOf(0)
        val screen = screen {
            ServiceEditorSheet(
                draft = ServiceDraft(name = "kept"),
                services = emptyList(),
                busy = false,
                error = taken.takeIf { refusals > 0 },
                refusals = refusals,
                onChange = {},
                onSave = { refusals++ },
                onDismiss = {},
            )
        }
        repeat(2) { round ->
            screen.await("the save button in view") { screen.inView("Save").also { if (!it) screen.scroll(10_000f) } }
            screen.tap("Save")
            screen.await("the refusal in view, round $round") { screen.inView(taken) }
            screen.await("the refusal spoken, round $round") { spoken(taken) == round + 1 }
        }
    }
}
