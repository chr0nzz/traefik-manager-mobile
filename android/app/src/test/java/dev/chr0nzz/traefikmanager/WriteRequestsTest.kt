package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WriteRequestsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val manager = FakeManager("2.0.0-beta.2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        manager.server.shutdown()
    }

    private suspend fun wiring(): ServerWiring =
        ServerWiring(tempFolder, scope).also { it.connections.save(manager.url, "tm-key") }

    @Test
    fun `deleting a route names its protocol and state`() = runBlocking {
        manager.routes += listOf(FakeRoute("same", "http", enabled = false), FakeRoute("same", "tcp"))
        val routes = wiring().routes
        val on = routes.server()
        routes.load().routes.sortedBy { it.enabled }.forEach { route: Route -> routes.delete(route, on) }
        val (disabled, live) = manager.forms
        assertEquals(listOf("http", "false"), listOf(disabled["protocol"], disabled["enabled"]))
        assertEquals(listOf("tcp", "true", "a.yml"), listOf(live["protocol"], live["enabled"], live["configFile"]))
    }

    @Test
    fun `deleting a middleware names its protocol, on delete anyway too`() = runBlocking {
        manager.middlewares += listOf(FakeMiddleware("allow", "tcp"), FakeMiddleware("gzip", "http"))
        val wiring = wiring()
        val middlewares = MiddlewaresRepository(wiring.provider, wiring.routes)
        val on = wiring.routes.server()
        middlewares.delete(MiddlewareDef(name = "allow", type = "tcp", configFile = "a.yml"), on, force = true)
        middlewares.delete(MiddlewareDef(name = "gzip", type = "", configFile = "a.yml"), on)
        assertEquals(listOf("tcp", "http"), manager.forms.map { it["mwProtocol"] })
        assertEquals(listOf("true", null), manager.forms.map { it["force"] })
    }
}
