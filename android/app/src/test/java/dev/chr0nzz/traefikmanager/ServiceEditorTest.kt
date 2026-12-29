package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import dev.chr0nzz.traefikmanager.ui.services.ServiceChildDraft
import dev.chr0nzz.traefikmanager.ui.services.ServiceDraft
import dev.chr0nzz.traefikmanager.ui.services.ServicesScreen
import dev.chr0nzz.traefikmanager.ui.services.ServicesViewModel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ServiceEditorTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gates = List(2) { CountDownLatch(1) }
    private val answers = CopyOnWriteArrayList<MockResponse>()
    private val sent = CopyOnWriteArrayList<String>()
    private val lists = AtomicInteger()
    private val wiring by lazy { ServerWiring(folder, scope).also { runBlocking { it.connections.save(manager.url, "k") } } }
    private lateinit var model: ServicesViewModel
    private lateinit var screen: ScreenHost
    private val taken = "The name is taken"
    private val refused get() = manager.ok("""{"ok":false,"error":"$taken"}""", 409)

    @Before
    fun setUp() {
        manager.before = { request ->
            val path = request.path.orEmpty()
            when {
                request.method == "POST" && path.startsWith("/api/services") -> {
                    val turn = synchronized(sent) { sent += request.body.readUtf8(); sent.size - 1 }
                    gates.getOrNull(turn)?.await(20, TimeUnit.SECONDS)
                    answers.getOrNull(turn) ?: manager.ok("""{"ok":true,"name":"x"}""")
                }
                path.contains("/traefik/services") -> null.also { lists.incrementAndGet() }
                else -> null
            }
        }
        model = ServicesViewModel(
            ServicesRepository(wiring.provider, DashboardRepository(wiring.provider, wiring.snapshots, wiring.serverScope, scope)),
            wiring.serverScope,
        )
        screen = ScreenHost { ServicesScreen(viewModel = model) }
        ready()
    }

    @After
    fun tearDown() {
        gates.forEach { it.countDown() }
        screen.close()
        scope.cancel()
        manager.server.shutdown()
    }

    private fun ready() = screen.await("the list") { model.state.value.run { server != null && !loading && !refreshing } }

    private fun open(name: String) {
        model.startCreate()
        model.onDraftChange(ServiceDraft(name = name, children = listOf(ServiceChildDraft(address = "10.0.0.1:80"))))
        screen.await("the editor") { screen.shows("Cancel") }
    }

    private fun sendAndCancel() {
        open("first")
        model.save()
        screen.await("the request") { sent.size == 1 }
        screen.tap("Cancel")
        assertNull(model.state.value.editing)
    }

    @Test
    fun `a late success leaves the next draft open and refreshes the list`() {
        sendAndCancel()
        open("second")
        val before = lists.get()
        gates[0].countDown()
        screen.await("the answer") { !model.state.value.busy }
        screen.await("the list again") { lists.get() > before }
        assertEquals("second", model.state.value.editing?.name)
    }

    @Test
    fun `a late refusal is not shown in the next draft but told after it closes`() {
        answers += refused
        sendAndCancel()
        open("second")
        gates[0].countDown()
        screen.await("the answer") { !model.state.value.busy }
        screen.settle(4_000)
        assertNull(model.state.value.editError)
        assertEquals("second", model.state.value.editing?.name)
        assertFalse(screen.texts().toString(), screen.texts().any { taken in it })
        screen.tap("Cancel")
        screen.await("the refusal") { screen.shows("first: $taken") }
    }

    @Test
    fun `a refusal after cancel is told on the list`() {
        answers += refused
        sendAndCancel()
        gates[0].countDown()
        screen.await("the refusal") { screen.shows("first: $taken") }
        assertNull(model.state.value.editing)
    }

    private fun lateOnAnotherServer() {
        open("first")
        model.save()
        screen.await("the request") { sent.size == 1 }
        runBlocking { wiring.preferences.setActiveAgent("a1") }
        screen.await("the other server") { model.state.value.server?.agentId == "a1" }
        ready()
        open("second")
        model.save()
        screen.await("the second request") { sent.size == 2 }
        gates[0].countDown()
        screen.settle(1_500)
        assertTrue(model.state.value.busy)
        assertEquals("second", model.state.value.editing?.name)
        assertNull(model.state.value.editError)
        model.save()
        screen.settle(500)
        assertEquals(sent.toString(), 2, sent.size)
        gates[1].countDown()
        screen.await("the end of the second save") { model.state.value.run { !busy && editing == null } }
    }

    @Test
    fun `a refusal of another server does not touch a save on this one`() {
        answers += refused
        lateOnAnotherServer()
    }

    @Test
    fun `a success of another server does not touch a save on this one`() = lateOnAnotherServer()

    @Test
    fun `an answer to the open draft still lands in it`() {
        answers += refused
        open("first")
        model.save()
        gates[0].countDown()
        screen.await("the refusal") { screen.shows(taken) }
        assertEquals(UiText.Raw(taken), model.state.value.editError)
        assertEquals("first", model.state.value.editing?.name)
        model.save()
        gates[1].countDown()
        screen.await("the editor closed") { model.state.value.run { !busy && editing == null } }
    }
}
