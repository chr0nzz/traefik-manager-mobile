package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.repo.CertificatesRepository
import dev.chr0nzz.traefikmanager.data.repo.CrowdSecRepository
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.LauncherRepository
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RouteHealthRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import dev.chr0nzz.traefikmanager.ui.dashboard.LauncherDensity
import dev.chr0nzz.traefikmanager.ui.dashboard.LauncherViewModel
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresViewModel
import dev.chr0nzz.traefikmanager.ui.routes.RoutesViewModel
import dev.chr0nzz.traefikmanager.ui.services.ServicesViewModel
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.PluginsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.repo.StaticConfigRepository
import dev.chr0nzz.traefikmanager.ui.plugins.PluginInstall
import dev.chr0nzz.traefikmanager.ui.plugins.PluginsViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LateAnswerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = CountDownLatch(1)
    private val models = mutableListOf<ViewModel>()

    private fun <T : ViewModel> T.kept(): T = also { models += it }

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        listOf(gate, hostGate, agentGate).forEach { it.countDown() }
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

    private fun routesModel(w: ServerWiring) = RoutesViewModel(
        w.routes,
        RouteHealthRepository(w.provider, w.serverScope),
        CertificatesRepository(w.provider, w.snapshots, NavCountsStore(w.serverScope)),
        ServicesRepository(w.provider, DashboardRepository(w.provider, w.snapshots, w.serverScope, scope)),
    ).kept()

    @Test
    fun `certificates are offered and removed on the same server`() = runBlocking {
        manager.routes += FakeRoute("x", "http", host = "x.example.com")
        val model = routesModel(wiring())
        until { model.state.value.routes.isNotEmpty() && !model.state.value.refreshing }
        model.delete(model.state.value.routes.single())
        until { model.state.value.certOffer != null }
        model.removeOfferedCerts()
        until { "/api/certs/delete" in manager.writes }
    }

    @Test
    fun `a delete that ends after a switch offers no certificates on the new server`() = runBlocking {
        manager.routes += FakeRoute("x", "http", host = "x.example.com")
        manager.deleting = { gate.await(10, TimeUnit.SECONDS); null }
        val wiring = wiring()
        val model = routesModel(wiring)
        until { model.state.value.routes.isNotEmpty() && !model.state.value.refreshing }
        model.delete(model.state.value.routes.single())
        until { manager.writes.isNotEmpty() }
        wiring.toAgent()
        gate.countDown()
        delay(800)
        assertNull(model.state.value.certOffer)
        model.removeOfferedCerts()
        delay(300)
        assertTrue(manager.writes.toString(), "/api/certs/delete" !in manager.writes)
    }

    @Test
    fun `delete anyway is not asked on another server`() = runBlocking {
        manager.middlewares += FakeMiddleware("gzip", "http")
        manager.deleting = {
            gate.await(10, TimeUnit.SECONDS)
            manager.ok("""{"ok":false,"message":"in use","inUseBy":["web"]}""", 409)
        }
        val wiring = wiring()
        val model = MiddlewaresViewModel(wiring.routes, MiddlewaresRepository(wiring.provider, wiring.routes)).kept()
        until { model.state.value.middlewares.isNotEmpty() && !model.state.value.refreshing }
        model.delete(MiddlewareDef(name = "gzip", type = "http", configFile = "a.yml"))
        until { manager.writes.isNotEmpty() }
        wiring.toAgent()
        gate.countDown()
        delay(800)
        assertNull(model.state.value.blockedDelete)
    }

    private suspend fun launcher(w: ServerWiring): LauncherViewModel {
        val repository = LauncherRepository(w.provider, w.routes, w.snapshots, w.serverScope, scope)
        return LauncherViewModel(repository, w.serverScope, w.routes).kept().also { model ->
            until { !model.state.value.loading }
            delay(200)
        }
    }

    @Test
    fun `a later success does not hide an earlier failure`() = runBlocking {
        val model = launcher(wiring())
        manager.dashboardDelay = 100
        manager.dashboardFailures.set(1)
        model.addGroup("One")
        model.addGroup("Two")
        until { manager.bodies.size == 1 && !model.state.value.saving }
        assertTrue(model.state.value.message.toString(), model.state.value.message.toString().contains(R.string.dashboard_not_loaded.toString()))
        model.consumeMessage()
        model.addGroup("Three")
        until { manager.bodies.size == 2 && !model.state.value.saving }
        assertTrue(model.state.value.message.toString().contains(R.string.dashboard_saved_group_added.toString()))
    }

    @Test
    fun `the layout is not saved on a server chosen later`() = runBlocking {
        val wiring = wiring()
        val model = launcher(wiring)
        manager.dashboardDelay = 1_000
        model.addGroup("One")
        model.setDensity(LauncherDensity.Icons)
        wiring.toAgent()
        until { !model.state.value.saving }
        delay(300)
        assertEquals(emptyList<String>(), manager.writes.filter { it == "/api/settings/ui" })
    }

    @Test
    fun `an install that ends after a switch names its server`() = runBlocking {
        manager.installing = {
            gate.await(10, TimeUnit.SECONDS)
            manager.ok("""{"ok":true,"plugins":["geoblock"]}""")
        }
        val wiring = wiring()
        val agents = ServersRepository(wiring.provider, AgentsRepository(wiring.provider), wiring.preferences)
        val model = PluginsViewModel(
            PluginsRepository(wiring.provider, wiring.routes, NavCountsStore(wiring.serverScope)),
            StaticConfigRepository(wiring.provider, wiring.serverScope),
            agents,
            wiring.serverScope,
        ).kept()
        until { model.state.value.server != null && !model.state.value.loading }
        model.startInstall()
        model.onInstallChange(PluginInstall(staticYaml = "experimental: {}"))
        model.install()
        until { manager.writes.isNotEmpty() }
        wiring.toAgent()
        gate.countDown()
        until { model.state.value.message != null }
        val shown = model.state.value.message?.resolve(ApplicationProvider.getApplicationContext<Context>().resources).orEmpty()
        assertEquals("Host: Plugin \"geoblock\" saved to the static config.", shown)
        assertEquals(false, model.state.value.restartPending)
    }

    private val hostGate = CountDownLatch(1)
    private val agentGate = CountDownLatch(1)

    private fun lists(host: Pair<Int, String>, agent: String) {
        manager.before = { request ->
            val path = request.path.orEmpty()
            val list = path.contains("/routes?") || path.endsWith("/routes") || path.contains("/traefik/services")
            when {
                !list -> null
                path.contains("a1") -> {
                    agentGate.await(20, TimeUnit.SECONDS)
                    manager.ok(agent)
                }
                else -> {
                    hostGate.await(20, TimeUnit.SECONDS)
                    manager.ok(host.second, host.first)
                }
            }
        }
    }

    private suspend fun switched(
        host: Pair<Int, String>,
        agent: String,
        shown: () -> List<String>,
        idle: () -> Boolean,
        error: () -> Any?,
        start: suspend (ServerWiring) -> Unit,
    ) {
        lists(host, agent)
        val wiring = wiring()
        start(wiring)
        until { manager.server.requestCount > 0 }
        delay(200)
        wiring.toAgent()
        hostGate.countDown()
        delay(500)
        assertEquals("before the new list", emptyList<String>(), shown())
        assertNull(error())
        agentGate.countDown()
        until { shown() == listOf("edge") }
        until { idle() }
        assertNull(error())
    }

    private suspend fun overtaken(
        host: Pair<Int, String>,
        agent: String,
        shown: () -> List<String>,
        idle: () -> Boolean,
        error: () -> Any?,
        start: suspend (ServerWiring) -> Unit,
    ) {
        agentGate.countDown()
        lists(host, agent)
        val wiring = wiring()
        start(wiring)
        until { manager.server.requestCount > 0 }
        delay(200)
        wiring.toAgent()
        until { shown() == listOf("edge") && idle() }
        hostGate.countDown()
        delay(500)
        assertEquals("after the new list", listOf("edge"), shown())
        assertNull(error())
        assertTrue(idle())
    }

    private val hostApps = """{"apps":[{"id":"a::home","name":"home","provider":"file"}],"middlewares":[{"name":"home","type":"http"}]}"""
    private val agentApps = """{"apps":[{"id":"a::edge","name":"edge","provider":"file"}],"middlewares":[{"name":"edge","type":"http"}]}"""
    private val hostServices = """{"http":[{"name":"home@file","provider":"file"}]}"""
    private val agentServices = """{"http":[{"name":"edge@file","provider":"file"}]}"""

    private lateinit var routes: RoutesViewModel
    private lateinit var middlewares: MiddlewaresViewModel
    private lateinit var services: ServicesViewModel

    private suspend fun checkRoutes(
        host: Pair<Int, String>,
        check: suspend (Pair<Int, String>, String, () -> List<String>, () -> Boolean, () -> Any?, suspend (ServerWiring) -> Unit) -> Unit,
    ) = check(
        host,
        agentApps,
        { routes.state.value.routes.map { it.name } },
        { !routes.state.value.loading && !routes.state.value.refreshing },
        { routes.state.value.error },
        { routes = routesModel(it) },
    )

    private suspend fun checkMiddlewares(
        host: Pair<Int, String>,
        check: suspend (Pair<Int, String>, String, () -> List<String>, () -> Boolean, () -> Any?, suspend (ServerWiring) -> Unit) -> Unit,
    ) = check(
        host,
        agentApps,
        { middlewares.state.value.middlewares.map { it.name } },
        { !middlewares.state.value.loading && !middlewares.state.value.refreshing },
        { middlewares.state.value.error },
        { middlewares = MiddlewaresViewModel(it.routes, MiddlewaresRepository(it.provider, it.routes)).kept() },
    )

    private suspend fun checkServices(
        host: Pair<Int, String>,
        check: suspend (Pair<Int, String>, String, () -> List<String>, () -> Boolean, () -> Any?, suspend (ServerWiring) -> Unit) -> Unit,
    ) = check(
        host,
        agentServices,
        { services.state.value.services.map { it.shortName } },
        { !services.state.value.loading && !services.state.value.refreshing },
        { services.state.value.error },
        { w ->
            val dashboard = DashboardRepository(w.provider, w.snapshots, w.serverScope, scope)
            services = ServicesViewModel(ServicesRepository(w.provider, dashboard), w.serverScope).kept()
        },
    )

    @Test
    fun `a late route list is dropped before the new one`() = runBlocking { checkRoutes(200 to hostApps, ::switched) }

    @Test
    fun `a late route list is dropped after the new one`() = runBlocking { checkRoutes(200 to hostApps, ::overtaken) }

    @Test
    fun `a late route error is dropped before the new list`() = runBlocking { checkRoutes(500 to "{}", ::switched) }

    @Test
    fun `a late route error is dropped after the new list`() = runBlocking { checkRoutes(500 to "{}", ::overtaken) }

    @Test
    fun `a late middleware list is dropped before the new one`() = runBlocking { checkMiddlewares(200 to hostApps, ::switched) }

    @Test
    fun `a late middleware list is dropped after the new one`() = runBlocking { checkMiddlewares(200 to hostApps, ::overtaken) }

    @Test
    fun `a late middleware error is dropped before the new list`() = runBlocking { checkMiddlewares(500 to "{}", ::switched) }

    @Test
    fun `a late middleware error is dropped after the new list`() = runBlocking { checkMiddlewares(500 to "{}", ::overtaken) }

    @Test
    fun `a late service list is dropped before the new one`() = runBlocking { checkServices(200 to hostServices, ::switched) }

    @Test
    fun `a late service list is dropped after the new one`() = runBlocking { checkServices(200 to hostServices, ::overtaken) }

    @Test
    fun `a late service error is dropped before the new list`() = runBlocking { checkServices(500 to "{}", ::switched) }

    @Test
    fun `a late service error is dropped after the new list`() = runBlocking { checkServices(500 to "{}", ::overtaken) }

    private suspend fun lateCount(key: String, read: suspend (ServerWiring, NavCountsStore) -> Unit) = coroutineScope {
        manager.before = { request ->
            val path = request.path.orEmpty()
            when {
                path.contains("/traefik/certs") -> manager.ok("""{"certs":[{"resolver":"le","main":"x"}]}""")
                path.contains("/traefik/plugins") -> manager.ok("""{"plugins":[{"name":"geoblock"}]}""")
                path.contains("/crowdsec/") -> manager.ok("""{"decisions":{"ok":true},"alerts":{"ok":true}}""")
                else -> null
            }?.also { if (!path.contains("a1")) hostGate.await(20, TimeUnit.SECONDS) }
        }
        val wiring = wiring()
        val counts = NavCountsStore(wiring.serverScope)
        wiring.routes.server()
        delay(200)
        val job = launch(Dispatchers.IO) { runCatching { read(wiring, counts) } }
        until { manager.server.requestCount > 0 }
        wiring.toAgent()
        hostGate.countDown()
        job.join()
        assertNull(counts.counts.value[key])
        read(wiring, counts)
        assertTrue(counts.counts.value.toString(), key in counts.counts.value)
    }

    @Test
    fun `a late certificate count is dropped`() = runBlocking {
        lateCount(NavCountsStore.CERTIFICATES) { w, counts -> CertificatesRepository(w.provider, w.snapshots, counts).load() }
    }

    @Test
    fun `a late plugin count is dropped`() = runBlocking {
        lateCount(NavCountsStore.PLUGINS) { w, counts -> PluginsRepository(w.provider, w.routes, counts).count() }
    }

    @Test
    fun `a late plugin list does not count`() = runBlocking {
        lateCount(NavCountsStore.PLUGINS) { w, counts -> PluginsRepository(w.provider, w.routes, counts).load() }
    }

    @Test
    fun `a late CrowdSec count is dropped`() = runBlocking {
        lateCount(NavCountsStore.CROWDSEC) { w, counts ->
            CrowdSecRepository(w.provider, w.snapshots, w.serverScope, counts).let { it.load(full = true, on = it.server()) }
        }
    }

    private suspend fun lateRoute(held: String, code: Int, act: (RoutesViewModel) -> Unit): RoutesViewModel {
        manager.routes += FakeRoute("web", "http", host = "x.example.com")
        manager.before = { request ->
            if (request.path.orEmpty().contains(held)) {
                hostGate.await(20, TimeUnit.SECONDS)
                manager.ok("""{"ok":true}""", code)
            } else {
                null
            }
        }
        val wiring = wiring()
        val model = routesModel(wiring)
        until { model.state.value.routes.isNotEmpty() && !model.state.value.refreshing }
        val before = manager.server.requestCount
        act(model)
        until { manager.server.requestCount > before }
        delay(200)
        wiring.toAgent()
        until { model.state.value.server?.agentId == "a1" && model.state.value.routes.isNotEmpty() && !model.state.value.refreshing }
        return model
    }

    @Test
    fun `a late ping is not shown on another server`() = runBlocking {
        val model = lateRoute("/ping", 200) { it.ping(it.state.value.routes.single()) }
        hostGate.countDown()
        delay(500)
        assertTrue(model.state.value.pingResults.toString(), model.state.value.pingResults.isEmpty())
    }

    @Test
    fun `a late toggle does not change the list of another server`() = runBlocking {
        val model = lateRoute("/toggle", 200) { it.toggle(it.state.value.routes.single()) }
        val seen = mutableListOf<Boolean>()
        val watch = scope.launch { model.state.collect { now -> now.routes.forEach { seen += it.enabled } } }
        hostGate.countDown()
        delay(500)
        watch.cancel()
        assertTrue(seen.toString(), seen.all { it })
        assertNull(model.state.value.message)
        assertNull(model.state.value.togglingId)
    }

    @Test
    fun `a pending toggle does not block another server`() = runBlocking {
        val model = lateRoute("/toggle", 200) { it.toggle(it.state.value.routes.single()) }
        assertNull(model.state.value.togglingId)
    }

    @Test
    fun `a late toggle error is not shown on another server`() = runBlocking {
        val model = lateRoute("/toggle", 500) { it.toggle(it.state.value.routes.single()) }
        hostGate.countDown()
        delay(500)
        assertNull(model.state.value.message)
        assertNull(model.state.value.togglingId)
    }

    private fun lateDelete(code: Int) = runBlocking {
        val toggleGate = CountDownLatch(1)
        val model = lateRoute("/delete", code) { it.delete(it.state.value.routes.single()) }
        val held = manager.before
        manager.before = { request ->
            if (request.path.orEmpty().contains("/toggle")) {
                toggleGate.await(20, TimeUnit.SECONDS)
                manager.ok("""{"ok":true}""")
            } else {
                held?.invoke(request)
            }
        }
        val route = model.state.value.routes.single()
        model.toggle(route)
        assertEquals(route.id, model.state.value.togglingId)
        hostGate.countDown()
        until { model.state.value.message != null }
        val during = model.state.value.togglingId
        toggleGate.countDown()
        assertEquals(route.id, during)
        until { model.state.value.togglingId == null }
    }

    @Test
    fun `a late delete does not end the toggle of another server`() = lateDelete(200)

    @Test
    fun `a late delete error does not end the toggle of another server`() = lateDelete(500)
}
