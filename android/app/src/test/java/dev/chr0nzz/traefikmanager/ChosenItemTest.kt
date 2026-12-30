package dev.chr0nzz.traefikmanager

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
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawScreen
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.net.Uri
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.model.MiddlewareChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ChosenItemTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = mutableListOf<FakeManager>()
    private val hosts = mutableListOf<ScreenHost>()
    private var edited = ""
    private var encoded = ""

    @After
    fun tearDown() {
        hosts.forEach { it.close() }
        scope.cancel()
        started.forEach { runCatching { it.server.shutdown() } }
    }

    private fun manager(version: String?, vararg routes: FakeRoute): FakeManager =
        FakeManager(version).also { it.routes += routes; started += it }

    private fun wiring(manager: FakeManager): ServerWiring =
        ServerWiring(folder, scope).also { runBlocking { it.connections.save(manager.url, "k") } }

    private fun routesScreen(manager: FakeManager): ScreenHost {
        val w = wiring(manager)
        val dashboard = DashboardRepository(w.provider, w.snapshots, w.serverScope, scope)
        val model = RoutesViewModel(
            w.routes,
            RouteHealthRepository(w.provider, w.serverScope),
            CertificatesRepository(w.provider, w.snapshots, NavCountsStore(w.serverScope)),
            services(w, dashboard),
        )
        return ScreenHost { RoutesScreen(onEditRoute = { edited = it.toString(); encoded = it.encode() }, viewModel = model) }.also { hosts += it }
    }

    private fun services(w: ServerWiring, dashboard: DashboardRepository) = ServicesRepository(w.provider, dashboard)

    private fun middlewaresScreen(manager: FakeManager): ScreenHost {
        val w = wiring(manager)
        val model = MiddlewaresViewModel(w.routes, MiddlewaresRepository(w.provider, w.routes))
        return ScreenHost { MiddlewaresScreen(onEdit = { edited = it.toString(); encoded = it }, viewModel = model) }.also { hosts += it }
    }

    private fun ScreenHost.delete(button: String) {
        tap(button)
        await("the dialog") { shows("Cancel") }
        type("DELETE")
        tap("Delete")
    }

    private val both = arrayOf(FakeRoute("same", "http"), FakeRoute("same", "tcp"))

    @Test
    fun `the tapped TCP route is the one that opens and is deleted`() {
        val manager = manager("2.0.0-beta.2", *both)
        val screen = routesScreen(manager)
        screen.tap("t-tcp-on")
        screen.await("the TCP detail") { screen.shows("R-tcp") && !screen.shows("R-http") }
        screen.tap("Delete route")
        screen.await("where it is") { screen.shows("TCP · a.yml") }
        screen.type("DELETE")
        screen.tap("Delete")
        screen.await("one route left") { manager.routes.size == 1 }
        assertEquals("http", manager.routes.single().protocol)
    }

    @Test
    fun `an older server is not asked to delete when it could hit the other route`() {
        listOf("1.17.3", "1.17.0", null).forEach { version ->
            val manager = manager(version, *both)
            val screen = routesScreen(manager)
            screen.tap("t-tcp-on")
            screen.delete("Delete route")
            screen.await("the reason") { screen.texts().any { it.startsWith("Another route named same exists (HTTP · a.yml)") } }
            assertEquals("$version", emptyList<String>(), manager.writes.toList())
            assertEquals(2, manager.routes.size)
        }
    }

    @Test
    fun `an older server still deletes a route without a twin`() {
        val manager = manager("1.17.0", FakeRoute("same", "tcp"), FakeRoute("other", "http"))
        val screen = routesScreen(manager)
        screen.tap("t-tcp-on")
        screen.delete("Delete route")
        screen.await("one route left") { manager.routes.size == 1 }
        assertEquals("other", manager.routes.single().name)
    }

    @Test
    fun `1_17_3 deletes the live route beside a disabled one`() {
        val manager = manager("1.17.3", FakeRoute("same", "http", enabled = false), FakeRoute("same", "tcp"))
        val screen = routesScreen(manager)
        screen.tap("t-tcp-on")
        screen.delete("Delete route")
        screen.await("one route left") { manager.routes.size == 1 }
        assertEquals(false, manager.routes.single().enabled)
    }

    @Test
    fun `editing names the tapped route`() {
        val screen = routesScreen(manager("2.0.0-beta.2", *both))
        screen.tap("t-tcp-on")
        screen.tap("Edit route")
        assertTrue(edited, edited.contains("tcp"))
    }

    @Test
    fun `a route that shares its id is not switched off`() {
        val manager = manager("2.0.0-beta.2", *both)
        val screen = routesScreen(manager)
        screen.tap("t-tcp-on")
        screen.tap("Disable same")
        screen.await("the reason") { screen.texts().any { it.startsWith("Another route named same exists") } }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `the detail stays open on the same route after a toggle`() {
        val manager = manager("2.0.0-beta.2", FakeRoute("solo", "tcp"), FakeRoute("other", "http"))
        val screen = routesScreen(manager)
        screen.tap("t-tcp-on")
        screen.tap("Disable solo")
        screen.await("the disabled route") { screen.shows("R-tcp") && screen.shows("Enable solo") }
        screen.settle()
        assertTrue(screen.shows("R-tcp"))
        assertEquals(listOf("/api/routes/a.yml::solo/toggle"), manager.writes.toList())
    }

    @Test
    fun `two routes the list cannot tell apart both show and neither is deleted`() {
        val manager = manager("2.0.0-beta.2", FakeRoute("solo", "http"), FakeRoute("solo", "http"))
        val screen = routesScreen(manager)
        screen.await("both cards") { screen.texts().count { it == "t-http-on" } == 2 }
        screen.tap("t-http-on", last = true)
        screen.await("the detail") { screen.shows("Delete route") }
        screen.tap("Delete route")
        screen.type("DELETE")
        screen.tap("Delete")
        screen.await("why not") { screen.texts().any { it.startsWith("Another route named solo exists") } }
        assertEquals(2, manager.routes.size)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `two middlewares the list cannot tell apart both show and neither is deleted`() {
        val manager = manager("2.0.0-beta.2")
        manager.middlewares += listOf(FakeMiddleware("allow", "http"), FakeMiddleware("allow", "http"))
        val screen = middlewaresScreen(manager)
        screen.await("both cards") { screen.texts().count { it == "allow" } == 2 }
        screen.tap("allow", last = true)
        screen.await("the detail") { screen.shows("Delete middleware") }
        screen.tap("Delete middleware")
        screen.type("DELETE")
        screen.tap("Delete")
        screen.await("why not") { screen.texts().any { it.startsWith("Another middleware named allow exists") } }
        assertEquals(2, manager.middlewares.size)
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `the tapped TCP middleware is the one that opens and is deleted`() {
        val manager = manager("2.0.0-beta.2")
        manager.middlewares += listOf(FakeMiddleware("allow", "http"), FakeMiddleware("allow", "tcp"))
        val screen = middlewaresScreen(manager)
        screen.await("both cards") { screen.texts().count { it == "allow" } == 2 }
        screen.tap("allow", last = true)
        screen.await("the TCP detail") { screen.shows("Delete middleware") && screen.shows("TCP") }
        screen.tap("Delete middleware")
        screen.await("where it is") { screen.shows("TCP · a.yml") }
        screen.type("DELETE")
        screen.tap("Delete")
        screen.await("one left") { manager.middlewares.size == 1 }
        assertEquals("http", manager.middlewares.single().type)
    }

    @Test
    fun `an older server is not asked to delete a middleware it cannot name`() {
        val manager = manager("1.17.2")
        manager.middlewares += listOf(FakeMiddleware("allow", "http"), FakeMiddleware("allow", "tcp"))
        val screen = middlewaresScreen(manager)
        screen.await("both cards") { screen.texts().count { it == "allow" } == 2 }
        screen.tap("allow", last = true)
        screen.delete("Delete middleware")
        screen.await("the reason") { screen.texts().any { it.startsWith("Another middleware named allow exists (HTTP · a.yml)") } }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `the raw editor is read-only while it saves`() {
        val gate = CountDownLatch(1)
        val manager = manager("2.0.0-beta.2", FakeRoute("solo", "http"))
        manager.raw = { gate.await(10, TimeUnit.SECONDS); manager.ok("""{"ok":false,"error":"no"}""", 409) }
        val model = RouteRawViewModel(wiring(manager).routes)
        val screen = ScreenHost {
            RouteRawScreen(RouteKey("a.yml::solo", "http", true, "a.yml"), onClose = {}, onSaved = {}, viewModel = model)
        }.also { hosts += it }
        screen.await("the editor") { screen.editable() }
        screen.tap("Save")
        screen.await("the save") { manager.writes.size == 1 }
        screen.await("a locked editor") { !screen.editable() }
        gate.countDown()
        screen.await("the refusal") { screen.shows("no") && screen.editable() }
    }

    @Test
    fun `names with special characters open and edit the right item`() {
        listOf("50% off", "a/b c", "web@home", "x::y", "100%2Fz", "a?b#c&d=e").forEach { name ->
            val manager = manager("2.0.0-beta.2", FakeRoute(name, "http"), FakeRoute(name, "tcp"))
            manager.middlewares += listOf(FakeMiddleware(name, "http", "dir/m 1%.yml"), FakeMiddleware(name, "tcp", "dir/m 1%.yml"))
            val screen = routesScreen(manager)
            screen.tap("t-tcp-on")
            screen.await("the TCP detail of $name") { screen.shows("R-tcp") && !screen.shows("R-http") }
            screen.tap("Edit route")
            assertEquals(RouteKey("a.yml::$name", "tcp", true, "a.yml"), carried(RouteKey::decode))

            val list = middlewaresScreen(manager)
            list.await("both cards of $name") { list.texts().count { it == name } == 2 }
            list.tap(name, last = true)
            list.await("the TCP detail of $name") { list.shows("Delete middleware") && list.shows("TCP") }
            list.tap("Edit middleware")
            assertEquals(MiddlewareChoice("tcp", name, "dir/m 1%.yml"), carried { it?.let(MiddlewareChoice::decode) })
        }
    }

    private fun <K> carried(decode: (String?) -> K?): K? {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val controller = NavHostController(context).apply { navigatorProvider.addNavigator(ComposeNavigator()) }
        controller.graph = controller.createGraph(startDestination = "start") {
            composable("start") {}
            composable("item/{key}") {}
        }
        controller.navigate("item/${Uri.encode(encoded)}")
        val arrived = controller.currentBackStackEntry?.arguments?.getString("key")
        return decode(arrived)
    }
}
