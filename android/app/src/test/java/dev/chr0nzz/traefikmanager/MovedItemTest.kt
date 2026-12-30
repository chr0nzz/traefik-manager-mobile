package dev.chr0nzz.traefikmanager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.chr0nzz.traefikmanager.data.model.SavedItem
import dev.chr0nzz.traefikmanager.data.repo.CertificatesRepository
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RouteHealthRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RoutesScreen
import dev.chr0nzz.traefikmanager.ui.routes.RoutesViewModel
import dev.chr0nzz.traefikmanager.ui.services.ServicesScreen
import dev.chr0nzz.traefikmanager.ui.services.ServicesViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class MovedItemTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager = FakeManager("2.0.0-beta.3")
    private val hosts = mutableListOf<ScreenHost>()
    private val wiring by lazy { ServerWiring(folder, scope).also { runBlocking { it.connections.save(manager.url, "k") } } }
    private val services by lazy { ServicesRepository(wiring.provider, DashboardRepository(wiring.provider, wiring.snapshots, wiring.serverScope, scope)) }
    private var saved by mutableStateOf<SavedItem?>(null)

    @After
    fun tearDown() {
        hosts.forEach { it.close() }
        scope.cancel()
        manager.server.shutdown()
    }

    private fun routes(): ScreenHost {
        val model = RoutesViewModel(
            wiring.routes,
            RouteHealthRepository(wiring.provider, wiring.serverScope),
            CertificatesRepository(wiring.provider, wiring.snapshots, NavCountsStore(wiring.serverScope)),
            services,
        )
        return ScreenHost { RoutesScreen(onEditRoute = {}, saved = saved, onSavedShown = { saved = null }, viewModel = model) }.also { hosts += it }
    }

    private fun middlewares(): ScreenHost {
        val model = MiddlewaresViewModel(wiring.routes, MiddlewaresRepository(wiring.provider, wiring.routes))
        return ScreenHost { MiddlewaresScreen(saved = saved, onSavedShown = { saved = null }, viewModel = model) }.also { hosts += it }
    }

    private fun ScreenHost.openRoute() {
        tap("t-http-on")
        await("the page") { shows("Edit route") }
    }

    private fun after(vararg routes: FakeRoute, item: SavedItem) {
        manager.routes.clear()
        manager.routes += routes
        saved = item
    }

    private fun ScreenHost.onList(name: String) {
        await("the list with the message") { shows("$name saved") && !shows("Edit route") && shows("New route") && !shows("Select a route") }
    }

    @Test
    fun `a moved route stays open under its new id`() {
        manager.routes += listOf(FakeRoute("web", "http"), FakeRoute("other", "tcp"))
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("other", "tcp"), FakeRoute("web", "http", file = "c.yml"), item = SavedItem("web", "http", "c.yml"))
        screen.await("the page of the moved route") { saved == null && screen.shows("Edit route") && screen.shows("c.yml") }
        assertFalse(screen.shows("Select a route"))
    }

    @Test
    fun `a renamed route stays open under its new name`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("shop", "http"), FakeRoute("shop", "tcp"), item = SavedItem("shop", "http", "a.yml"))
        screen.await("the page of the renamed route") { saved == null && screen.shows("Edit route") && screen.shows("R-http") && screen.shows("shop") }
    }

    @Test
    fun `a saved route that cannot be told apart goes back to the list`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("shop", "http"), FakeRoute("shop", "http"), item = SavedItem("shop", "http", "a.yml"))
        screen.onList("shop")
    }

    @Test
    fun `a saved route missing from the list goes back to the list`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("other", "tcp"), item = SavedItem("web", "http", "c.yml"))
        screen.onList("web")
    }

    @Test
    fun `a raw save keeps the page or goes back when the route is gone`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("web", "http"), FakeRoute("other", "tcp"), item = SavedItem("web"))
        screen.await("the same page") { saved == null && screen.shows("Edit route") }
        screen.settle(100)
        after(FakeRoute("other", "tcp"), item = SavedItem("web"))
        screen.onList("web")
    }

    @Test
    fun `a route deleted elsewhere leaves a way back`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        manager.routes.clear()
        manager.routes += FakeRoute("other", "tcp")
        wiring.routes.notifyChangedExternally()
        screen.await("the empty page") { screen.shows("Select a route") }
        screen.tap("Back to routes")
        screen.await("the list") { screen.shows("t-tcp-on") }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `two panes keep the empty pane beside the list`() {
        manager.routes += FakeRoute("web", "http")
        val screen = routes()
        screen.openRoute()
        after(FakeRoute("other", "tcp"), item = SavedItem("web", "http", "c.yml"))
        screen.await("the message beside the list") { screen.shows("web saved") && screen.shows("Select a route") && screen.shows("t-tcp-on") }
        assertFalse(screen.shows("Back to routes"))
    }

    @Test
    fun `a renamed middleware stays open or goes back`() {
        manager.middlewares += FakeMiddleware("allow", "http")
        val screen = middlewares()
        screen.tap("allow")
        screen.await("the page") { screen.shows("Edit middleware") }
        manager.middlewares.clear()
        manager.middlewares += listOf(FakeMiddleware("deny", "http"), FakeMiddleware("deny", "tcp"))
        saved = SavedItem("deny", "http", "a.yml")
        screen.await("the renamed page") { saved == null && screen.shows("Edit middleware") && screen.shows("deny") }
        manager.middlewares.clear()
        manager.middlewares += FakeMiddleware("other", "http")
        saved = SavedItem("gone", "http", "a.yml")
        screen.await("the list") { screen.shows("gone saved") && screen.shows("other") && !screen.shows("Edit middleware") && !screen.shows("Select a middleware") }
    }

    private fun ScreenHost.tapsAnotherWhileTheListLoads(another: String, item: SavedItem) {
        val gate = CountDownLatch(1)
        val asked = CountDownLatch(1)
        manager.before = { request ->
            if (request.path.orEmpty().substringBefore('?').endsWith("/routes")) {
                asked.countDown()
                gate.await(20, TimeUnit.SECONDS)
            }
            null
        }
        saved = item
        await("the request for the list") { asked.count == 0L }
        tap(another)
        gate.countDown()
        await("the end of the save") { saved == null }
        settle(300)
    }

    private fun tapsAnotherRoute(after: FakeRoute, told: Boolean) {
        manager.routes += listOf(FakeRoute("web", "http"), FakeRoute("other", "tcp"))
        val screen = routes()
        screen.openRoute()
        manager.routes[0] = after
        screen.tapsAnotherWhileTheListLoads("t-tcp-on", SavedItem("shop", "http", "a.yml"))
        assertTrue("${screen.texts()}", screen.shows("Disable other") && screen.shows("Edit route"))
        assertEquals(told, screen.shows("shop saved"))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a route tapped while the list loads stays open`() = tapsAnotherRoute(FakeRoute("shop", "http"), told = false)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a route tapped while the list loads stays open when the saved one is missing`() = tapsAnotherRoute(FakeRoute("else", "udp"), told = true)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a middleware tapped while the list loads stays open`() {
        manager.middlewares += listOf(FakeMiddleware("allow", "http"), FakeMiddleware("other", "tcp"))
        val screen = middlewares()
        screen.tap("allow")
        screen.await("the page") { screen.shows("Edit middleware") }
        manager.middlewares[0] = FakeMiddleware("deny", "http")
        screen.tapsAnotherWhileTheListLoads("other", SavedItem("deny", "http", "a.yml"))
        assertTrue("${screen.texts()}", screen.texts().count { it == "other" } > 1 && screen.texts().count { it == "deny" } == 1)
    }

    @Volatile
    private var live = ""

    private fun service(name: String, provider: String = "file") = """{"name":"$name@$provider","provider":"$provider","status":"enabled","loadBalancer":{"servers":[{"url":"http://10.0.0.1:80"}]}}"""

    private fun openService(answer: String): Pair<ScreenHost, ServicesViewModel> {
        live = service("api")
        manager.before = { request ->
            val path = request.path.orEmpty()
            when {
                path.contains("/traefik/services") -> manager.ok("""{"http":[$live],"tcp":[],"udp":[]}""")
                path.startsWith("/api/services") -> { live = answer; manager.ok("""{"ok":true,"name":"shop"}""") }
                else -> null
            }
        }
        val model = ServicesViewModel(services, wiring.serverScope)
        val screen = ScreenHost { ServicesScreen(viewModel = model) }.also { hosts += it }
        screen.tap("api")
        screen.await("the page") { screen.shows("Edit service") }
        return screen to model
    }

    private fun rename(answer: String): ScreenHost {
        val (screen, model) = openService(answer)
        screen.tap("Edit service")
        screen.await("the editor") { model.state.value.editing != null }
        model.onDraftChange(model.state.value.editing!!.copy(name = "shop"))
        model.save()
        return screen
    }

    @Test
    fun `a renamed service stays open under its new name`() {
        val screen = rename(service("shop"))
        screen.await("the renamed page") { screen.shows("Edit service") && screen.shows("shop") && screen.shows("Service shop saved") }
    }

    @Test
    fun `a renamed service Traefik does not know yet goes back to the list`() {
        val screen = rename(service("api"))
        screen.await("the list") { screen.shows("Service shop saved") && !screen.shows("Edit service") && screen.shows("api") && !screen.shows("Select a service") }
    }

    @Test
    fun `a renamed service never opens one of another provider`() {
        val screen = rename(service("api") + "," + service("shop", "docker"))
        screen.await("the list") { screen.shows("Service shop saved") && !screen.shows("Back to services") && screen.shows("api") }
        assertFalse(screen.shows("Edit service"))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a service tapped while the save runs stays open`() {
        val (screen, model) = openService(service("shop") + "," + service("other"))
        live += "," + service("other")
        model.refresh()
        screen.await("both cards") { screen.shows("other") }
        val answer = requireNotNull(manager.before)
        val gate = CountDownLatch(1)
        manager.before = { request ->
            if (request.path.orEmpty().startsWith("/api/services")) gate.await(20, TimeUnit.SECONDS)
            answer(request)
        }
        screen.tap("Edit service")
        screen.await("the editor") { model.state.value.editing != null }
        model.onDraftChange(model.state.value.editing!!.copy(name = "shop"))
        model.save()
        model.cancelEdit()
        screen.tap("other")
        gate.countDown()
        screen.await("the new list") { screen.shows("shop") && model.state.value.moved == null }
        assertTrue("${screen.texts()}", screen.texts().count { it == "other" } > 1 && screen.texts().count { it == "shop" } == 1)
    }

    @Test
    fun `a deleted service goes back to the list`() {
        val (screen, _) = openService(service("other"))
        screen.tap("Delete service")
        screen.tap("Delete")
        screen.await("the list") { screen.shows("other") && !screen.shows("Edit service") && !screen.shows("Select a service") }
        assertTrue(screen.shows("Service api deleted"))
    }
}
