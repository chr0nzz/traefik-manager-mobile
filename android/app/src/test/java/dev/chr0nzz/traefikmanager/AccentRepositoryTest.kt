package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.ServerAccent
import dev.chr0nzz.traefikmanager.data.repo.AccentRepository
import dev.chr0nzz.traefikmanager.data.repo.AccentState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AccentRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val clay = ServerAccent("#e0987a", "#9c4a2a")
    private val withClay = """{"ok":true,"ui_prefs":{},"accent":{"dark":"#e0987a","light":"#9c4a2a"}}"""
    private val plain = """{"ok":true,"ui_prefs":{}}"""

    @Volatile
    private var answer: Pair<Int, String> = 200 to withClay

    @Before
    fun setUp() {
        listOf(first, second).forEach { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val (code, body) = if (server === first) answer else 500 to "{}"
                    return MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
                }
            }
            server.start()
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        listOf(first, second).forEach { runCatching { it.shutdown() } }
    }

    private fun url(server: MockWebServer) = server.url("/").toString()

    private suspend fun AccentRepository.await(done: (AccentState) -> Boolean): AccentState =
        withTimeout(10_000) { state.first(done) }

    private suspend fun kept(wiring: ServerWiring, server: MockWebServer): ServerAccent? = wiring.snapshots.read(
        AccentRepository.SNAPSHOT,
        wiring.snapshots.keyFor(wiring.provider.ready().baseUrl.takeIf { server === first } ?: url(server), null),
        ServerAccent.serializer(),
    )

    private fun repository(wiring: ServerWiring) =
        AccentRepository(wiring.provider, wiring.snapshots, wiring.serverScope, scope)

    private suspend fun settled(server: MockWebServer, requests: Int) {
        withTimeout(10_000) { while (server.requestCount < requests) delay(10) }
        delay(200)
    }

    @Test
    fun `the accent of the server is shown and kept`() = runBlocking {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(url(first), "tm-key")
        val repository = repository(wiring)
        assertEquals(clay, repository.await { it.accent != null }.accent)
        settled(first, 1)
        assertEquals(clay, kept(wiring, first))
        assertEquals("/api/settings/ui", first.takeRequest().path?.substringBefore('?'))
    }

    @Test
    fun `the kept accent is there before the server answers and survives a failure`() = runBlocking {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(url(first), "tm-key")
        repository(wiring).await { it.accent != null }
        settled(first, 1)
        listOf(401 to """{"error":"no"}""", 500 to "x").forEach { failure ->
            answer = failure
            val before = first.requestCount
            val next = repository(wiring)
            assertEquals(clay, next.await { it.known }.accent)
            settled(first, before + 1)
            assertEquals(clay, next.state.value.accent)
        }
        first.shutdown()
        val offline = repository(wiring)
        assertEquals(clay, offline.await { it.known }.accent)
        delay(300)
        assertEquals(clay, offline.state.value.accent)
    }

    @Test
    fun `an answer without a valid accent goes back to blue`() = runBlocking {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(url(first), "tm-key")
        val repository = repository(wiring)
        repository.await { it.accent != null }
        settled(first, 1)
        answer = 200 to plain
        repository.refresh()
        assertNull(repository.await { it.accent == null }.accent)
        settled(first, 2)
        assertNull(kept(wiring, first)?.valid())
    }

    @Test
    fun `another address or a disconnect deletes the kept accent`() = runBlocking {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(url(first), "tm-key")
        val repository = repository(wiring)
        repository.await { it.accent != null }
        settled(first, 1)
        wiring.connections.save(url(second), "tm-key")
        assertNull(repository.await { it.known && it.accent == null }.accent)
        settled(second, 1)
        answer = 500 to "{}"
        val before = first.requestCount
        wiring.connections.save(url(first), "tm-key")
        settled(first, before + 1)
        assertNull(repository.state.value.accent)

        answer = 200 to withClay
        repository.refresh()
        repository.await { it.accent != null }
        settled(first, before + 2)
        wiring.connections.clear()
        assertNull(repository.await { it.accent == null }.accent)
        delay(300)
        answer = 500 to "{}"
        wiring.connections.save(url(first), "tm-key")
        settled(first, before + 3)
        assertNull(repository.state.value.accent)
    }

    @Test
    fun `demo mode is blue and asks nobody`() = runBlocking {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.enterDemo()
        val repository = repository(wiring)
        assertNull(repository.await { it.known }.accent)
        repository.refresh()
        delay(200)
        assertNull(repository.state.value.accent)
        assertEquals(0, first.requestCount)
    }

    @Test
    fun `only two full hex colours are taken`() {
        fun parsed(text: String) = ServerAccent.from(Json.parseToJsonElement(text))
        assertEquals(clay, parsed("""{"dark":"#e0987a","light":"#9c4a2a"}"""))
        listOf(
            "null", "\"#e0987a\"", "[]", "{}", """{"dark":"#e0987a"}""", """{"dark":"#e0987a","light":""}""",
            """{"dark":"#e0987a","light":"#fff"}""", """{"dark":"#e0987a","light":"9c4a2a"}""",
            """{"dark":"#e0987a","light":"#9c4a2g"}""", """{"dark":"#e0987a","light":"#9c4a2a\n"}""",
            """{"dark":"#e0987a","light":"#9c4a2aff"}""", """{"dark":123456,"light":"#9c4a2a"}""",
            """{"dark":{"a":1},"light":"#9c4a2a"}""",
        ).forEach { assertNull(it, parsed(it)) }
        assertNull(ServerAccent.from(null))
    }
}
