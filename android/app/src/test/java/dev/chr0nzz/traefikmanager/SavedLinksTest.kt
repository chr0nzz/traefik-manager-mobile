package dev.chr0nzz.traefikmanager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.chr0nzz.traefikmanager.data.model.BackendServer
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.model.chosen
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormViewModel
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SavedLinksTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager = FakeManager("2.0.0-beta.2")
    private val models = mutableListOf<ViewModel>()
    private val tcp = FakeRoute("web", "tcp")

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

    private fun wiring() = ServerWiring(folder, scope).also { runBlocking { it.connections.save(manager.url, null) } }

    private fun form() = wiring().let { RouteFormViewModel(it.routes, DashboardRepository(it.provider, it.snapshots, it.serverScope, scope)) }.also { models += it }

    private val old = RouteKey.saved("a.yml::web")!!

    @Test
    fun `a route form saved by 2_7 opens its route and saves it`() = runBlocking {
        manager.routes += listOf(tcp, FakeRoute("other", "http"))
        val form = form()
        form.loadRoute(old)
        until { form.state.value.form.isEdit }
        assertEquals("tcp" to "web", form.state.value.form.protocol.wire to form.state.value.form.name)
        form.update { it.copy(backends = listOf(BackendServer(host = "10.0.0.7", port = "80"))) }
        form.loadRoute(old)
        delay(200)
        assertEquals("10.0.0.7", form.state.value.form.backends.single().host)
        form.save()
        until { form.state.value.saved || form.state.value.error != null }
        assertNull(form.state.value.error)
        assertEquals(listOf("tcp", "a.yml", "a.yml::web"), listOf("originalProtocol", "originalConfigFile", "originalId").map(manager.forms.last()::get))
    }

    @Test
    fun `a raw editor saved by 2_7 opens its route and saves it`() = runBlocking {
        manager.routes += tcp
        manager.typed = true
        val raw = RouteRawViewModel(wiring().routes).also { models += it }
        raw.load(old)
        until { !raw.state.value.loading }
        assertNull(raw.state.value.loadError)
        assertEquals("tcp: {}", raw.content.text.toString())
        raw.save()
        until { raw.state.value.saved || raw.state.value.error != null }
        assertTrue(raw.state.value.saved)
        assertTrue(manager.bodies.last().contains("\"protocol\":\"tcp\""))
    }

    @Test
    fun `an old link to one of two routes opens neither`() = runBlocking {
        manager.routes += listOf(tcp, FakeRoute("web", "http"))
        val form = form()
        form.loadRoute(old)
        until { form.state.value.error != null }
        assertFalse(form.state.value.form.isEdit)
        assertEquals(R.string.error_item_gone, (form.state.value.error as UiText.Res).id)
        val raw = RouteRawViewModel(wiring().routes).also { models += it }
        raw.load(old)
        until { raw.state.value.loadError != null }
        assertEquals(emptyList<String>(), manager.writes.toList())
    }

    @Test
    fun `a page saved by 2_7 finds its route in the list`() = runBlocking {
        manager.routes += listOf(tcp, FakeRoute("other", "http"))
        val on = wiring()
        val all = on.routes.loadOn(on.routes.server()).routes
        assertEquals("tcp", all.chosen(old)?.protocol)
        assertEquals(all.first().key, RouteKey.saved(all.first().key.encode()))
        assertNull(RouteKey.saved(null))
        assertNull(all.chosen(RouteKey.saved("a.yml::gone")))
    }
}
