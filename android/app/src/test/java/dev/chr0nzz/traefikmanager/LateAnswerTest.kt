package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.repo.CertificatesRepository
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
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.PluginsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.repo.StaticConfigRepository
import dev.chr0nzz.traefikmanager.ui.plugins.PluginInstall
import dev.chr0nzz.traefikmanager.ui.plugins.PluginsViewModel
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

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        gate.countDown()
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

    private fun routesModel(w: ServerWiring) = RoutesViewModel(
        w.routes,
        RouteHealthRepository(w.provider, w.serverScope),
        CertificatesRepository(w.provider, w.snapshots, NavCountsStore(w.serverScope)),
        ServicesRepository(w.provider, DashboardRepository(w.provider, w.snapshots, w.serverScope, scope)),
    )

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
        val model = MiddlewaresViewModel(wiring.routes, MiddlewaresRepository(wiring.provider, wiring.routes))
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
        return LauncherViewModel(repository, w.serverScope, w.routes).also { model ->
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
        )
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
}
