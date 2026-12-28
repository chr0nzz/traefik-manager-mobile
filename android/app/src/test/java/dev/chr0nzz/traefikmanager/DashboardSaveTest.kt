package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.repo.LauncherRepository
import dev.chr0nzz.traefikmanager.di.AppModule
import dev.chr0nzz.traefikmanager.ui.dashboard.LauncherViewModel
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DashboardSaveTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        manager.routes += FakeRoute("web", "http")
    }

    @After
    fun tearDown() {
        scope.cancel()
        manager.server.shutdown()
        Dispatchers.resetMain()
    }

    private suspend fun model(): LauncherViewModel {
        val w = ServerWiring(folder, scope)
        w.connections.save(manager.url, "k")
        val repository = LauncherRepository(w.provider, w.routes, w.snapshots, w.serverScope, scope)
        return LauncherViewModel(repository, w.serverScope, w.routes).also { it.idle() }
    }

    private suspend fun LauncherViewModel.idle() = withTimeout(10_000) {
        while (state.value.loading || state.value.saving) delay(10)
        delay(200)
    }

    @Test
    fun `an unread config is never replaced by an empty one`() = runBlocking {
        manager.dashboard = manager.ok("{}", 500)
        val model = model()
        model.addGroup("Lab")
        model.idle()
        assertEquals(emptyList<String>(), manager.bodies.toList())
        assertTrue(model.state.value.message != null)
    }

    @Test
    fun `an edit is applied to the groups the server has now`() = runBlocking {
        manager.dashboard = manager.ok("""{"custom_groups":[{"name":"Old"}],"route_overrides":{}}""")
        val model = model()
        manager.dashboard = manager.ok("""{"custom_groups":[{"name":"Old"},{"name":"Fresh"}],"route_overrides":{"x":{"group":"Fresh"}}}""")
        model.addGroup("Lab")
        model.idle()
        val sent = AppModule.provideJson().decodeFromString<DashboardConfig>(manager.bodies.single())
        assertEquals(listOf("Old", "Fresh", "Lab"), sent.customGroups.map { it.name })
        assertEquals("Fresh", sent.routeOverrides["x"]?.group)
    }

    @Test
    fun `two quick edits both survive`() = runBlocking {
        manager.dashboardStore = """{"custom_groups":[{"name":"Old"}],"route_overrides":{}}"""
        manager.dashboardDelay = 150
        val model = model()
        model.addGroup("One")
        model.addGroup("Two")
        model.removeGroup("Old")
        model.setHidden("a.yml::web", true)
        withTimeout(10_000) { while (manager.bodies.size < 4) delay(10) }
        model.idle()
        val now = AppModule.provideJson().decodeFromString<DashboardConfig>(manager.dashboardStore.orEmpty())
        assertEquals(listOf("One", "Two"), now.customGroups.map { it.name })
        assertEquals(true, now.routeOverrides["a.yml::web"]?.hidden)
    }

    @Test
    fun `a strange group order does not hide the groups`() {
        val json = AppModule.provideJson()
        mapOf(
            """"Lab"""" to null,
            """{"a":1}""" to null,
            """null""" to null,
            """[1,"Lab",null,{"a":1},"Media"]""" to listOf("Lab", "Media"),
        ).forEach { (order, expected) ->
            val config = json.decodeFromString<DashboardConfig>("""{"custom_groups":[{"name":"Lab"}],"group_order":$order}""")
            assertEquals(order, expected, config.groupOrder)
            assertEquals("Lab", config.customGroups.single().name)
        }
    }
}
