package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.model.MiddlewareForm
import dev.chr0nzz.traefikmanager.data.model.MiddlewareProtocol
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.di.AppModule
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewareFormViewModel
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresScreen
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresViewModel
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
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
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private data class Twin(val type: String, val file: String = "a.yml", val name: String = "allow", val kind: String = if (type == "tcp") "ipAllowList" else "headers")

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h1600dp")
class MiddlewareTwinTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val parts = mutableMapOf<Class<*>, Any>()
    private val models = mutableListOf<ViewModel>()
    private val server = MockWebServer()
    private val writes = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    private val http = Twin("http")
    private val tcp = Twin("tcp")
    private var version = "2.0.0-beta.2"

    @Volatile
    private var items = listOf(http, tcp)

    private fun answer(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val body = when {
            request.method == "POST" -> {
                writes += path to request.body.readUtf8().split("&").filter { it.isNotEmpty() }.associate { pair ->
                    pair.split("=", limit = 2).map { URLDecoder.decode(it, "UTF-8") }.let { it[0] to it[1] }
                }
                """{"ok":true}"""
            }
            path == "/api/routes" -> {
                val all = items.joinToString(",") { """{"name":"${it.name}","type":"${it.type}","configFile":"${it.file}","yaml":"${it.kind}: {}"}""" }
                val routes = listOf("web" to "http", "api" to "http", "db" to "tcp").joinToString(",") { (name, proto) ->
                    """{"id":"$name","name":"$name","protocol":"$proto","enabled":true,"provider":"file","middlewares":["allow"]}"""
                }
                """{"apps":[$routes],"middlewares":[$all]}"""
            }
            path == "/api/manager/version" -> """{"version":"$version"}"""
            path == "/api/traefik/middlewares" -> """{"http":[],"tcp":[{"name":"allow@file","usedBy":["db2@docker"]}]}"""
            else -> "{}"
        }
        return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val cipher = object : CredentialCipher {
            override fun encrypt(plain: String): String = plain
            override fun decrypt(encoded: String): String = encoded
        }
        val legacy = object : LegacyStoreReader {
            override fun read(key: String): String? = null
            override fun hasAnyEntry(): Boolean = false
            override fun clear() = Unit
        }
        val json = AppModule.provideJson()
        val snapshots = folder.newFolder()
        val connections = ConnectionStore(store("connection"), cipher)
        parts[Context::class.java] = ApplicationProvider.getApplicationContext<Context>()
        parts[CoroutineScope::class.java] = scope
        parts[OkHttpClient::class.java] = OkHttpClient()
        parts[Json::class.java] = json
        parts[LegacyStoreReader::class.java] = legacy
        parts[ConnectionStore::class.java] = connections
        parts[PreferencesStore::class.java] = PreferencesStore(store("preferences"))
        parts[SnapshotStore::class.java] = SnapshotStore({ snapshots }, json)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        server.start()
        runBlocking { connections.save(server.url("/").toString(), null) }
    }

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun store(name: String) = File(folder.newFolder(), "$name.preferences_pb").let { PreferenceDataStoreFactory.create { it } }

    private fun make(type: Class<*>): Any = parts[type] ?: type.constructors.first().let { made ->
        made.newInstance(*made.parameterTypes.map(::make).toTypedArray()).also { parts[type] = it }
    }

    private inline fun <reified T : Any> make(): T = make(T::class.java) as T

    private fun text(id: Int, vararg args: Any): String = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    private fun UiText.words(): String = resolve(ApplicationProvider.getApplicationContext<Context>().resources)

    private suspend fun until(what: String, done: () -> Boolean) = withTimeout(10_000) {
        while (!done()) delay(10)
        what
    }

    private fun list(edits: MutableList<String> = mutableListOf()): Pair<MiddlewaresViewModel, ScreenHost> {
        parts.remove(MiddlewaresViewModel::class.java)
        val model = make<MiddlewaresViewModel>().also { models += it }
        return model to ScreenHost { MiddlewaresScreen(onEdit = { edits += it }, viewModel = model) }
    }

    private fun form(): MiddlewareFormViewModel {
        parts.remove(MiddlewareFormViewModel::class.java)
        return make<MiddlewareFormViewModel>().also { models += it }
    }

    private suspend fun said(form: MiddlewareFormViewModel): String? {
        val before = writes.size
        form.save()
        until("an answer") { form.state.value.saved || form.state.value.error != null }
        assertEquals("sent only when saved", if (form.state.value.saved) before + 1 else before, writes.size)
        return form.state.value.error?.words()
    }

    private suspend fun edit(item: Twin, change: (MiddlewareForm) -> MiddlewareForm = { it }): String? {
        val edits = mutableListOf<String>()
        val (_, screen) = list(edits)
        screen.await("the card of $item") { screen.shows(item.kind) }
        screen.tap(item.kind)
        screen.await("the page of $item") { screen.shows(text(R.string.middlewares_edit)) }
        screen.tap(text(R.string.middlewares_edit))
        val form = form()
        form.load(edits.single())
        until("loaded") { !form.state.value.loading }
        assertEquals(item.type to "${item.kind}: {}", form.state.value.form.protocol.wire to form.content.text.toString())
        form.update(change)
        return said(form)
    }

    private suspend fun create(type: String, file: String, yaml: String): String? {
        val form = form()
        form.update { it.copy(name = "allow", protocol = MiddlewareProtocol.from(type), configFile = file) }
        form.content.edit { replace(0, length, yaml) }
        return said(form)
    }

    private suspend fun delete(item: Twin, force: Boolean = false): String {
        val (model, _) = list()
        until("loaded") { model.state.value.middlewares.size == items.size }
        model.delete(model.state.value.middlewares.first { it.type == item.type && it.configFile == item.file }, force)
        until("an answer") { model.state.value.message != null }
        return model.state.value.message!!.words()
    }

    private val taken get() = "A middleware named allow already exists"

    private fun twin(place: String) = "Another middleware named allow exists ($place). The server cannot tell them apart, " +
        "so nothing was done. Rename one of them in its config file first."

    private fun older(place: String) = "Another middleware named allow exists ($place). This server version cannot tell them apart, " +
        "so nothing was deleted. Update Traefik Manager first."

    @Test
    fun `each card opens its own page with its own numbers`() {
        for ((item, count) in listOf(tcp to 2, http to 2)) {
            val (_, screen) = list()
            screen.await("both cards") { screen.shows("headers") && screen.shows("ipAllowList") }
            screen.tap(item.kind)
            screen.await("the page of $item") { screen.shows(text(R.string.middlewares_edit)) }
            screen.settle()
            val other = if (item == tcp) "headers" else "ipAllowList"
            assertTrue("${screen.texts()}", screen.texts().any { it.startsWith(item.kind + ":") } && screen.texts().none { it.startsWith("$other:") })
            assertEquals(item == tcp, screen.texts().any { it.contains("db2@docker") })
            assertTrue("$count of ${screen.texts()}", screen.texts().any { it.contains("$count routes") })
        }
    }

    @Test
    fun `the opened page comes back after a rotation`() {
        for (item in listOf(tcp, http)) {
            val model = make<MiddlewaresViewModel>().also { models += it }
            val page: @Composable () -> Unit = { MiddlewaresScreen(viewModel = model) }
            val screen = ScreenHost(content = page)
            screen.await("the card") { screen.shows(item.kind) }
            screen.tap(item.kind)
            screen.await("the page") { screen.shows(text(R.string.middlewares_edit)) }
            val turned = ScreenHost(screen.save(), page)
            turned.await("the page again") { turned.shows(text(R.string.middlewares_edit)) }
            assertTrue("${turned.texts()}", turned.texts().any { it.startsWith(item.kind + ":") })
        }
    }

    @Test
    fun `an edit reaches the opened one`() = runBlocking {
        for (item in listOf(http, tcp)) {
            assertEquals(null, edit(item))
            val (path, sent) = writes.last()
            assertEquals("/save-middleware", path)
            assertEquals(listOf(item.type, item.type, "allow", "a.yml", "true"), listOf("mwProtocol", "originalMwProtocol", "originalMwId", "configFile", "isMwEdit").map(sent::get))
        }
    }

    @Test
    fun `a delete names the type`() = runBlocking {
        for (known in listOf("1.17.3", "2.0.0-beta.2")) {
            version = known
            for (item in listOf(http, tcp)) {
                delete(item)
                assertEquals(listOf(item.type, "a.yml"), listOf("mwProtocol", "configFile").map(writes.last().second::get))
            }
        }
    }

    @Test
    fun `an older server is not asked to delete one of two types`() = runBlocking {
        for (old in listOf("1.17.2", "1.9.0", "", "nonsense")) {
            version = old
            assertEquals(older("HTTP · a.yml"), delete(tcp, force = true))
            assertEquals(older("TCP · a.yml"), delete(http))
        }
        assertEquals(0, writes.size)
    }

    @Test
    fun `nothing is sent for one of two equal middlewares`() = runBlocking {
        items = listOf(http, http.copy(kind = "buffering"))
        assertEquals(twin("HTTP · a.yml"), delete(http))
        assertEquals(twin("HTTP · a.yml"), edit(http))
        assertEquals(twin("HTTP · a.yml"), edit(http) { it.copy(name = "free") })
        assertEquals(0, writes.size)
    }

    @Test
    fun `a save never replaces another middleware`() = runBlocking {
        for (file in listOf("a.yml", "")) {
            items = listOf(http.copy(file = file), tcp.copy(file = file), Twin("http", file, "other", "compress"))
            assertEquals(taken, edit(items[0]) { it.copy(protocol = MiddlewareProtocol.Tcp, configFile = "a.yml") })
            assertEquals(taken, edit(items[2]) { it.copy(name = " allow ", configFile = "a.yml") })
            assertEquals(taken, create("http", "a.yml", "compress: {}"))
            assertEquals(null, edit(items[0]) { it.copy(configFile = "a.yml") })
        }
        items = listOf(http, Twin("http", "b.yml", kind = "buffering"))
        assertEquals(taken, edit(http) { it.copy(configFile = "b.yml") })
    }

    @Test
    fun `a pasted block counts as its type`() = runBlocking {
        items = listOf(tcp)
        val body = "middlewares:\n    allow:\n      ipAllowList: {}"
        val blocks = listOf(
            "tcp:\n  $body", "  tcp:\n    middlewares: {}", " \n\n tcp:\n   middlewares: {}", "\"tcp\":\n  $body", "'tcp':\n  $body", "tcp :\n  $body",
            "{tcp: {middlewares: {}}}", "{ \"tcp\": {middlewares: {}}}", "{\n  tcp: {middlewares: {}}\n}", "---\ntcp:\n  $body",
            "--- {tcp: {middlewares: {}}}", "# mine\n---\n\n# more\n  tcp:\n    middlewares: {}", "tcp:\r\n  middlewares: {}",
        )
        assertEquals(emptyList<String>(), blocks.filter { create("http", "a.yml", it) != taken })
        assertEquals(0, writes.size)
        val contents = listOf(
            "# tcp: is not used here\nheaders: {}", "headers: {} # tcp:", "---\nheaders: {}", "plugin:\n  mine:\n    tcp:\n      port: 1\n    http: x",
            "  plugin:\n    mine:\n      tcp: 1", "plugin:\n tcp: 1", "plugin:\n  \"tcp\": 1", "{plugin: {tcp: 1}}", "tcpish: {}", "headers:\n  note: |\n    tcp:\n      x",
        )
        assertEquals(emptyList<String>(), contents.filter { create("http", "a.yml", it) != null })
        assertEquals(null, create("tcp", "a.yml", "  'http' :\n    middlewares: {}"))
    }

    @Test
    fun `what replaces nothing is sent as before`() = runBlocking {
        for (any in listOf("1.9.0", "1.17.3", "")) {
            version = any
            items = listOf(http)
            assertEquals(null, create("tcp", "a.yml", "ipAllowList: {}"))
            assertEquals(null, create("http", "b.yml", "headers: {}"))
            assertEquals(null, edit(http) { it.copy(name = "free", protocol = MiddlewareProtocol.Tcp, configFile = "b.yml") })
            assertEquals(listOf("free", "allow", "tcp", "http", "b.yml"), listOf("middlewareName", "originalMwId", "mwProtocol", "originalMwProtocol", "configFile").map(writes.last().second::get))
            delete(http)
            assertEquals("/delete-middleware/allow", writes.last().first)
        }
    }

    @Test
    fun `a page stays with its middleware and a name saved by an older app still opens`() = runBlocking {
        items = listOf(http)
        val (model, screen) = list()
        screen.await("the card") { screen.shows("headers") }
        screen.tap("headers")
        screen.await("the page") { screen.shows(text(R.string.middlewares_edit)) }
        items = listOf(http.copy(type = "tcp", file = "b.yml"))
        model.refresh()
        screen.await("the changed one") { screen.shows("b.yml") && screen.shows(text(R.string.middlewares_edit)) }

        val old = form()
        old.load("allow")
        until("loaded") { !old.state.value.loading }
        assertEquals("tcp" to "allow", old.state.value.form.protocol.wire to old.state.value.form.originalName)

        items = listOf(http, tcp)
        val unclear = form()
        unclear.load("allow")
        until("loaded") { !unclear.state.value.loading }
        assertEquals(text(R.string.middlewares_error_load_named, "allow"), unclear.state.value.error?.words())
    }
}
