package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.repo.InUseException
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WriteRequestsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun reply(body: String, code: Int = 200) = server.enqueue(
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body),
    )

    private suspend fun wiring(): ServerWiring =
        ServerWiring(tempFolder, scope).also { it.connections.save(server.url("/").toString(), "tm-key") }

    @Test
    fun `deleting a route names its protocol and state`() = runBlocking {
        val routes = wiring().routes
        reply("""{"ok":true}""")
        routes.delete(Route(id = "same", name = "same", protocol = "tcp", enabled = true, configFile = "a.yml"))
        reply("""{"ok":true}""")
        routes.delete(Route(id = "same", name = "same", protocol = "http", enabled = false))

        val live = server.takeRequest().formFields()
        assertEquals("tcp", live["protocol"])
        assertEquals("true", live["enabled"])
        assertEquals("a.yml", live["configFile"])
        val disabled = server.takeRequest().formFields()
        assertEquals("http", disabled["protocol"])
        assertEquals("false", disabled["enabled"])
    }

    @Test
    fun `deleting a middleware names its protocol, on delete anyway too`() = runBlocking {
        val wiring = wiring()
        val middlewares = MiddlewaresRepository(wiring.provider, wiring.routes)
        val tcp = MiddlewareDef(name = "allow", type = "tcp", configFile = "a.yml")
        reply("""{"ok":false,"message":"in use","inUseBy":["web"]}""", 409)
        val refusal = runCatching { middlewares.delete(tcp) }.exceptionOrNull()
        assertTrue(refusal is InUseException)
        reply("""{"ok":true}""")
        middlewares.delete(tcp, force = true)
        reply("""{"ok":true}""")
        middlewares.delete(MiddlewareDef(name = "allow", type = ""))

        assertEquals("tcp", server.takeRequest().formFields()["mwProtocol"])
        val forced = server.takeRequest().formFields()
        assertEquals("tcp", forced["mwProtocol"])
        assertEquals("true", forced["force"])
        assertEquals("http", server.takeRequest().formFields()["mwProtocol"])
    }
}
