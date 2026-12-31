package dev.chr0nzz.traefikmanager

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.model.RawSaveQuestion
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawUiState
import dev.chr0nzz.traefikmanager.ui.routes.RouteRawViewModel
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
class RawEditorSaveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shared = """{"ok":false,"needsConfirm":true,"sharedChanges":[
        {"name":"auth","kind":"middlewares","file":"shared.yml","usedBy":{"count":5,"routes":["a","b","c"]}},
        {"name":"gzip","kind":"middlewares","file":"shared.yml","usedBy":{"count":1,"routes":["a"]}},
        {"name":"idle","kind":"services","file":"other.yml","usedBy":{"count":0,"routes":[]}}]}"""
    private val copied = """{"ok":false,"renamedCopy":{"from":"auth","to":"auth2","kind":"middlewares","file":"shared.yml",
        "usedBy":{"count":2,"routes":["a","b"]}}}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.path.orEmpty().substringBefore('?').endsWith("/raw")) {
                    return answer("""{"apps":[{"id":"a.yml::web","name":"web","protocol":"http","enabled":true}]}""")
                }
                raws.put(request)
                return answers.poll(10, TimeUnit.SECONDS) ?: answer("{}", 500)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        Dispatchers.resetMain()
    }

    private val answers = LinkedBlockingQueue<MockResponse>()
    private val raws = LinkedBlockingQueue<RecordedRequest>()

    private fun answer(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun reply(body: String, code: Int = 200) = answers.put(answer(body, code))

    private suspend fun RouteRawViewModel.await(done: (RouteRawUiState) -> Boolean): RouteRawUiState =
        withTimeout(10_000) { state.first(done) }

    private suspend fun opened(load: String = """{"raw":"http: {}","configFile":"a.yml","proto":"http","fingerprints":{"a.yml":"f1","shared.yml":"f2"}}"""): RouteRawViewModel {
        val wiring = ServerWiring(tempFolder, scope)
        wiring.connections.save(server.url("/").toString(), "tm-key")
        reply(load)
        val model = RouteRawViewModel(wiring.routes)
        model.load(RouteKey("a.yml::web", "http", true))
        model.await { !it.loading }
        raws.poll(10, TimeUnit.SECONDS)!!
        model.content.setTextAndPlaceCursorAtEnd("http: {edited: 1}")
        return model
    }

    private fun sent(): JsonObject = Json.parseToJsonElement(raws.poll(10, TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject

    private fun JsonObject.flag(name: String): Boolean = this[name]?.jsonPrimitive?.boolean ?: false

    private fun words(question: RawSaveQuestion): List<String> =
        question.notes().map { it.resolve(ApplicationProvider.getApplicationContext<android.content.Context>().resources) }

    @Test
    fun `the fingerprints of the load go back with the save`() = runBlocking {
        val model = opened()
        reply("""{"ok":true}""")
        model.save()
        model.await { it.saved }
        val body = sent()
        assertEquals("http: {edited: 1}", body["content"]?.jsonPrimitive?.content)
        assertEquals("""{"a.yml":"f1","shared.yml":"f2"}""", body["fingerprints"].toString())
        assertFalse(body.flag("applyShared"))
        assertFalse(body.flag("applyRename"))
    }

    @Test
    fun `a server without fingerprints still saves`() = runBlocking {
        val model = opened("""{"raw":"http: {}","configFile":"a.yml","proto":"http"}""")
        reply("""{"ok":true}""")
        model.save()
        assertTrue(model.await { it.saved }.saved)
    }

    @Test
    fun `both questions are asked and the first yes is kept`() = runBlocking {
        val model = opened()
        reply(copied, 409)
        model.save()
        val copy = model.await { it.question != null }.question as RawSaveQuestion.Copy
        assertEquals(
            listOf("auth stays as it is in shared.yml", "auth2 is created in this route's own file", "2 other routes still use auth: a, b"),
            words(copy),
        )
        reply(shared, 409)
        model.confirm()
        val question = model.await { it.question is RawSaveQuestion.Shared }.question as RawSaveQuestion.Shared
        assertEquals(
            listOf(
                "auth, defined in shared.yml, used by 5 routes including a, b, c",
                "gzip, defined in shared.yml, used by 1 route: a",
                "idle, defined in other.yml",
            ),
            words(question),
        )
        reply("""{"ok":true}""")
        model.confirm()
        model.await { it.saved }
        val bodies = List(3) { sent() }
        assertEquals(listOf(false, true, true), bodies.map { it.flag("applyRename") })
        assertEquals(listOf(false, false, true), bodies.map { it.flag("applyShared") })
        assertEquals(setOf("http: {edited: 1}"), bodies.map { it["content"]?.jsonPrimitive?.content }.toSet())
    }

    @Test
    fun `cancel saves nothing, keeps the text and forgets the yes`() = runBlocking {
        val model = opened()
        reply(copied, 409)
        model.save()
        model.await { it.question != null }
        reply(shared, 409)
        model.confirm()
        model.await { it.question is RawSaveQuestion.Shared }
        model.cancelQuestion()
        val state = model.state.value
        assertNull(state.question)
        assertFalse(state.saving)
        assertFalse(state.saved)
        assertEquals("http: {edited: 1}", model.content.text.toString())
        assertEquals(2, raws.size)
        repeat(2) { sent() }
        reply("""{"ok":true}""")
        model.save()
        model.await { it.saved }
        assertFalse(sent().flag("applyRename"))
    }

    @Test
    fun `a stale file shows the text of the server and asks nothing`() = runBlocking {
        val model = opened()
        reply("""{"ok":false,"stale":"shared.yml","error":"shared.yml changed on disk since this editor opened."}""", 409)
        model.save()
        val state = model.await { it.error != null }
        assertNull(state.question)
        assertEquals(
            "shared.yml changed on disk since this editor opened.",
            state.error?.resolve(ApplicationProvider.getApplicationContext<android.content.Context>().resources),
        )
        assertEquals("http: {edited: 1}", model.content.text.toString())
    }

    @Test
    fun `it stops after three attempts`() = runBlocking {
        val model = opened()
        repeat(3) { reply(shared, 409) }
        model.save()
        model.await { it.question != null }
        model.confirm()
        model.await { it.question != null }
        model.confirm()
        val state = model.await { it.error != null }
        assertNull(state.question)
        assertFalse(state.saving)
        assertEquals(3, raws.size)
    }
}
