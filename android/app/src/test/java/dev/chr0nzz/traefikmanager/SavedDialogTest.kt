package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.BackupsRepository
import dev.chr0nzz.traefikmanager.data.repo.CrowdSecRepository
import dev.chr0nzz.traefikmanager.data.repo.GeoRepository
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.ui.backups.BackupsScreen
import dev.chr0nzz.traefikmanager.ui.backups.BackupsTab
import dev.chr0nzz.traefikmanager.ui.backups.BackupsViewModel
import dev.chr0nzz.traefikmanager.ui.crowdsec.CrowdSecScreen
import dev.chr0nzz.traefikmanager.ui.crowdsec.CrowdSecViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class SavedDialogTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hosts = mutableListOf<ScreenHost>()

    init {
        manager.before = { request ->
            val path = request.path.orEmpty()
            when {
                path.contains("/git/") && path.contains("status") -> manager.ok("""{"configured":true,"enabled":true}""")
                path.contains("/git/") -> manager.ok("[]")
                request.method == "GET" && path.contains("/crowdsec/summary") -> manager.ok("{}", 404)
                request.method == "GET" && path.contains("/crowdsec/") -> manager.ok("[]")
                request.method == "GET" && path.contains("/api/backups") -> manager.ok("[]")
                else -> null
            }
        }
    }

    @After
    fun tearDown() {
        hosts.forEach { it.close() }
        scope.cancel()
        manager.server.shutdown()
    }

    private fun wiring(agent: String?): ServerWiring = ServerWiring(folder, scope).also { w ->
        runBlocking {
            w.connections.save(manager.url, "k")
            w.preferences.setActiveAgent(agent)
        }
        val end = System.currentTimeMillis() + 10_000
        while (w.serverScope.activeAgentId.value != agent && System.currentTimeMillis() < end) Thread.sleep(10)
    }

    private fun crowdSecModel(w: ServerWiring) = CrowdSecViewModel(
        CrowdSecRepository(w.provider, w.snapshots, w.serverScope, NavCountsStore(w.serverScope)),
        GeoRepository(w.provider),
        w.serverScope,
    )

    private fun crowdSec(model: CrowdSecViewModel, saved: Map<String, List<Any?>> = emptyMap()): ScreenHost =
        ScreenHost(saved) { CrowdSecScreen(viewModel = model) }.also { host ->
            hosts += host
            host.await("the server") { model.state.value.server != null && !model.state.value.loading }
            host.settle()
        }

    private fun backupsModel(w: ServerWiring) = BackupsViewModel(
        BackupsRepository(w.provider, ServersRepository(w.provider, AgentsRepository(w.provider), w.preferences), w.routes),
        w.serverScope,
    ).also { it.onTabChange(BackupsTab.Git) }

    private fun backups(model: BackupsViewModel, saved: Map<String, List<Any?>> = emptyMap()): ScreenHost =
        ScreenHost(saved) { BackupsScreen(viewModel = model) }.also { host ->
            hosts += host
            host.await("the server") { model.state.value.server != null && model.state.value.gitStatus != null }
            host.settle()
        }

    @Test
    fun `an open ban sheet comes back after a rotation`() {
        val model = crowdSecModel(wiring(null))
        val before = crowdSec(model)
        before.tap("Add decision")
        before.await("the sheet") { before.shows("IP or range") }
        val saved = before.save()
        before.close()
        val after = crowdSec(model, saved)
        after.await("the sheet again") { after.shows("IP or range") }
    }

    @Test
    fun `an open ban sheet does not come back on another server`() {
        val before = crowdSec(crowdSecModel(wiring(null)))
        before.tap("Add decision")
        before.await("the sheet") { before.shows("IP or range") }
        val saved = before.save()
        before.close()
        val after = crowdSec(crowdSecModel(wiring("a1")), saved)
        assertFalse(after.shows("IP or range"))
        after.tap("Add decision")
        after.await("a sheet of its own") { after.shows("IP or range") }
    }

    @Test
    fun `an open push dialog comes back after a rotation`() {
        val model = backupsModel(wiring(null))
        val before = backups(model)
        before.tap("Push")
        before.await("the dialog") { before.shows("Push to Git") }
        before.type("typed on the host")
        val saved = before.save()
        before.close()
        val after = backups(model, saved)
        after.await("the dialog again") { after.shows("Push to Git") }
        assertTrue(after.typed().toString(), "typed on the host" in after.typed())
    }

    @Test
    fun `an open push dialog does not come back on another server`() {
        val before = backups(backupsModel(wiring(null)))
        before.tap("Push")
        before.await("the dialog") { before.shows("Push to Git") }
        before.type("typed on the host")
        val saved = before.save()
        before.close()
        val after = backups(backupsModel(wiring("a1")), saved)
        assertFalse(after.shows("Push to Git"))
        after.tap("Push")
        after.await("a dialog of its own") { after.shows("Push to Git") }
        assertFalse(after.typed().toString(), "typed on the host" in after.typed())
    }
}
