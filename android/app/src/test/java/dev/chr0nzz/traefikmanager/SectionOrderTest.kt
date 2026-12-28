package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.CustomGroup
import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.LauncherBuilder
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteOverride
import dev.chr0nzz.traefikmanager.data.repo.LauncherRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SectionOrderTest {

    @Serializable
    private data class Case(
        val name: String,
        val custom: List<String>,
        val shown: List<String>,
        val order: List<String>,
        val expected: List<String>,
    )

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MockWebServer()
    private val cases: List<Case> =
        Json.decodeFromString(File("../../ios/TraefikManagerTests/section-order.json").readText())

    @After
    fun tearDown() {
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private fun config(case: Case, order: List<String>?) = DashboardConfig(
        customGroups = case.custom.map { CustomGroup(it) },
        routeOverrides = case.shown.filter { it in case.custom && it != "Empty" }.associate { "r-$it" to RouteOverride(group = it) },
        groupOrder = order,
    )

    private val builtIn = mapOf("Media" to "plex", "Monitoring" to "grafana", "Security" to "authelia", "Home" to "esphome")

    private fun routes(case: Case): List<Route> =
        case.shown.filter { it != "Empty" }.map { Route(id = "r-$it", name = builtIn[it] ?: "zzz-$it") }

    @Test
    fun `sections follow the order of the web`() {
        assertTrue(cases.size > 4)
        cases.forEach { case ->
            val names = LauncherBuilder.build(routes(case), config(case, case.order), includeHidden = false).map { it.name }
            assertEquals(case.name, case.expected - "Empty", names)
        }
    }

    @Test
    fun `without an order the sections stay as they were`() {
        val case = cases.first()
        val before = listOf("Lab", "Kids", "Media", "Monitoring", "Other")
        listOf(null, emptyList<String>()).forEach { order ->
            assertEquals(before, LauncherBuilder.build(routes(case), config(case, order), includeHidden = false).map { it.name })
        }
    }

    @Test
    fun `the order is read, and a save leaves the one on the server alone`() = runBlocking {
        val saves = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                if (request.method == "POST") {
                    saves += request.body.readUtf8()
                    return MockResponse().setBody("""{"ok":true}""").setHeader("Content-Type", "application/json")
                }
                val body = when (path) {
                    "/api/dashboard/config" -> """{"custom_groups":[{"name":"Lab"}],"route_overrides":{"a":{"group":"Lab"}},"group_order":["Other","Lab"]}"""
                    "/api/routes" -> """{"apps":[{"id":"a","name":"zz"},{"id":"b","name":"yy"}]}"""
                    else -> "{}"
                }
                return MockResponse().setBody(body).setHeader("Content-Type", "application/json")
            }
        }
        server.start()
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(server.url("/").toString(), "tm-key")
        val repository = LauncherRepository(wiring.provider, wiring.routes, wiring.snapshots, wiring.serverScope, scope)
        val snapshot = repository.refresh()
        assertEquals(listOf("Other", "Lab"), snapshot.groups.map { it.name })
        repository.removeGroup(snapshot.config, "Lab")
        val sent = Json.parseToJsonElement(saves.single()).jsonObject
        assertFalse("group_order" in sent)
        assertTrue("route_overrides" in sent)
    }
}
