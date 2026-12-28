package dev.chr0nzz.traefikmanager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.chr0nzz.traefikmanager.data.repo.CertificatesRepository
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RouteHealthRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import dev.chr0nzz.traefikmanager.ui.components.TypedConfirmDialog
import dev.chr0nzz.traefikmanager.ui.routes.RoutesScreen
import dev.chr0nzz.traefikmanager.ui.routes.RoutesViewModel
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
class TypedConfirmTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hosts = mutableListOf<ScreenHost>()

    @After
    fun tearDown() {
        hosts.forEach { it.close() }
        scope.cancel()
        manager.server.shutdown()
    }

    private fun model(agent: String?): RoutesViewModel {
        val w = ServerWiring(folder, scope)
        runBlocking {
            w.connections.save(manager.url, "k")
            w.preferences.setActiveAgent(agent)
        }
        return RoutesViewModel(
            w.routes,
            RouteHealthRepository(w.provider, w.serverScope),
            CertificatesRepository(w.provider, w.snapshots, NavCountsStore(w.serverScope)),
            ServicesRepository(w.provider, DashboardRepository(w.provider, w.snapshots, w.serverScope, scope)),
        )
    }

    private fun screen(model: RoutesViewModel, saved: Map<String, List<Any?>> = emptyMap()): ScreenHost =
        ScreenHost(saved) { RoutesScreen(onEditRoute = {}, viewModel = model) }.also { hosts += it }

    private fun ScreenHost.askToDelete(target: String) {
        tap(target)
        tap("Delete route")
        await("the dialog") { shows("Cancel") }
    }

    private fun carriedOver(next: (RoutesViewModel) -> RoutesViewModel) {
        manager.routes += listOf(FakeRoute("one", "http"), FakeRoute("two", "tcp"))
        val model = model(null)
        val before = screen(model)
        before.askToDelete("t-http-on")
        before.type("DELETE")
        before.await("the typed word") { "DELETE" in before.typed() && before.canTap("Delete") }
        val saved = before.save()
        before.close()

        val after = screen(next(model), saved)
        after.tap("Back to routes")
        after.askToDelete("t-tcp-on")
        assertTrue(after.typed().toString(), "DELETE" !in after.typed())
        assertFalse(after.canTap("Delete"))
        after.type("DELETE")
        after.await("an armed button") { after.canTap("Delete") }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `a typed word does not reach the next route after a rotation`() = carriedOver { it }

    @Test
    fun `a typed word does not reach a route of another server`() = carriedOver { model("a1") }

    @Test
    fun `a typed word is gone when the dialog changes its item`() {
        var name by mutableStateOf("one")
        val screen = ScreenHost {
            TypedConfirmDialog(item = name, title = "Remove?", consequence = "gone", actionLabel = "Remove", word = "DELETE", onDismiss = {}, onConfirm = {})
        }.also { hosts += it }
        screen.type("DELETE")
        screen.await("the typed word") { "DELETE" in screen.typed() }
        name = "two"
        screen.await("the next item") { screen.typed() == listOf("") }
        assertTrue(screen.typed().toString(), "DELETE" !in screen.typed())
    }
}
