package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.repo.DashboardRepository
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.data.repo.ServicesRepository
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import dev.chr0nzz.traefikmanager.data.repo.RoutesSnapshot
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.withoutUserInfo
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.ui.middlewares.MiddlewaresViewModel
import dev.chr0nzz.traefikmanager.ui.services.ServicesViewModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private object SecretsPlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object SecretsNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

@RunWith(RobolectricTestRunner::class)
class RoutesSnapshotSecretsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MockWebServer()
    private lateinit var dir: File
    private lateinit var provider: ApiProvider
    private lateinit var snapshots: SnapshotStore
    private lateinit var serverScope: ServerScope
    @Volatile private var servicesDown = false

    private val secrets = listOf(
        "HASHSECRET",
        "PLUGINKEYSECRET",
        "AUTHTOKENSECRET",
        "BACKENDPASSSECRET",
        "PARSEERRORSECRET",
    )

    private val routesBody = """
        {"apps":[{"id":"routes.yml::app","name":"app","rule":"Host(`app.example.com`)","enabled":true,
        "target":"http://admin:BACKENDPASSSECRET@10.0.0.5:80","servers":["http://admin:BACKENDPASSSECRET@10.0.0.5:80"],
        "compositeChildren":[{"name":"c","url":"https://u:BACKENDPASSSECRET@10.0.0.6"}]}],
        "middlewares":[
        {"name":"auth","type":"http","configFile":"mw.yml","yaml":"basicAuth:\n  users:\n    - admin:HASHSECRET\n"},
        {"name":"plug","type":"http","configFile":"mw.yml","yaml":"plugin:\n  demo:\n    apiKey: PLUGINKEYSECRET\n"},
        {"name":"fwd","type":"http","configFile":"mw.yml","yaml":"forwardAuth:\n  address: https://auth.example.com/?token=AUTHTOKENSECRET\n"}],
        "configErrors":[{"file":"bad.yml","error":"line 3: password: PARSEERRORSECRET"}]}
    """.trimIndent()

    private val servicesBody = """
        {"http":[{"name":"app@file","provider":"file","status":"enabled",
        "serverStatus":{"http://admin:BACKENDPASSSECRET@10.0.0.5:80":"UP"},
        "error":["dial http://admin:BACKENDPASSSECRET@10.0.0.5:80 failed"],
        "loadBalancer":{"servers":[{"url":"http://admin:BACKENDPASSSECRET@10.0.0.5:80"}],
        "healthCheck":{"path":"/health","headers":{"Authorization":"Bearer AUTHTOKENSECRET"}}}}]}
    """.trimIndent()

    private val healthBody = """
        {"routes":{"routes.yml::app":{"state":"degraded","error":"GET http://admin:BACKENDPASSSECRET@10.0.0.5:80 refused",
        "down_servers":["http://admin:BACKENDPASSSECRET@10.0.0.5:80"]}}}
    """.trimIndent()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        dir = tempFolder.newFolder("snapshots")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = when (request.path.orEmpty().substringBefore('?')) {
                    "/api/routes" -> routesBody
                    "/api/traefik/middlewares" -> "[]"
                    "/api/traefik/services" -> if (servicesDown) {
                        return MockResponse().setResponseCode(503).setBody("{}")
                    } else {
                        servicesBody
                    }
                    "/api/routes/health" -> healthBody
                    else -> "{}"
                }
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { tempFolder.newFile("$name.preferences_pb") }

    private fun base() = server.url("/").toString()

    private suspend fun repository(): RoutesRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connections = ConnectionStore(store("connection"), SecretsPlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connections.save(base(), "tm-key")
        provider = ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, SecretsNoLegacyStore, json),
            scope,
        )
        snapshots = SnapshotStore({ dir }, json)
        serverScope = ServerScope(provider, scope, snapshots)
        snapshots.claim(provider.ready().baseUrl)
        return RoutesRepository(provider, snapshots, serverScope, NavCountsStore(serverScope))
    }

    private fun savedText(): String =
        dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.joinToString("\n") { it.readText() }

    @Test
    fun `saved routes snapshot holds no middleware yaml or credentials`() = runBlocking {
        val routes = repository()
        val live = routes.load()
        assertTrue(live.middlewares.first { it.name == "auth" }.yaml.contains("HASHSECRET"))
        val saved = savedText()
        assertTrue(saved.contains("routes.yml::app"))
        assertTrue(saved.contains("\"auth\""))
        secrets.forEach { assertFalse("saved file contains $it", saved.contains(it)) }
    }

    @Test
    fun `saved dashboard snapshot holds no backend credentials`() = runBlocking {
        repository()
        val dashboard = DashboardRepository(provider, snapshots, serverScope, scope)
        val live = withTimeout(20_000) { dashboard.refresh() }
        assertTrue(live.services?.http?.first()?.serverStatus.orEmpty().keys.first().contains("BACKENDPASSSECRET"))
        val saved = savedText()
        assertTrue(saved.contains("app@file"))
        assertTrue(saved.contains("http://10.0.0.5:80"))
        secrets.forEach { assertFalse("saved file contains $it", saved.contains(it)) }
    }

    @Test
    fun `services editor never starts from the cached copy`() = runBlocking {
        repository()
        val dashboard = DashboardRepository(provider, snapshots, serverScope, scope)
        withTimeout(20_000) { dashboard.refresh() }
        servicesDown = true
        val viewModel = ServicesViewModel(ServicesRepository(provider, dashboard, serverScope), serverScope)
        val cached = withTimeout(10_000) { viewModel.state.first { it.services.isNotEmpty() && !it.loading && !it.refreshing } }
        assertFalse(cached.authorable)
        assertTrue(cached.raw.isEmpty())
        viewModel.startEdit(cached.services.first())
        assertNull(viewModel.state.value.editing)
        servicesDown = false
        viewModel.refresh()
        val live = withTimeout(10_000) { viewModel.state.first { it.authorable } }
        assertTrue(live.raw.values.first().loadBalancer?.servers?.first()?.url.orEmpty().contains("BACKENDPASSSECRET"))
    }

    @Test
    fun `cached routes never offer middleware yaml`() = runBlocking {
        val routes = repository()
        routes.load()
        val cached = routes.cached()
        assertNotNull(cached)
        assertEquals(listOf("auth", "plug", "fwd"), cached!!.middlewares.map { it.name })
        assertTrue(cached.middlewares.all { it.yaml.isEmpty() })
        assertEquals("http://10.0.0.5:80", cached.routes.first().target)
    }

    @Test
    fun `cached copy with yaml is stripped when read`() = runBlocking {
        val routes = repository()
        routes.load()
        val file = dir.listFiles().orEmpty().first { it.name.startsWith(RoutesRepository.SNAPSHOT + "-") }
        val planted = RoutesSnapshot(
            listOf(Route(id = "x", target = "http://a:BACKENDPASSSECRET@h")),
            listOf(MiddlewareDef(name = "auth", yaml = "HASHSECRET")),
            emptyList(),
        )
        file.writeText(json.encodeToString(RoutesSnapshot.serializer(), planted))
        val cached = routes.cached()
        assertEquals("", cached?.middlewares?.first()?.yaml)
        assertEquals("http://h", cached?.routes?.first()?.target)
    }

    @Test
    fun `middlewares screen shows the live yaml, not the cached copy`() = runBlocking {
        val routes = repository()
        routes.load()
        val viewModel = MiddlewaresViewModel(routes, MiddlewaresRepository(provider, routes))
        val state = withTimeout(10_000) { viewModel.state.first { it.middlewares.isNotEmpty() } }
        assertTrue(state.middlewares.first { it.name == "auth" }.yaml.contains("HASHSECRET"))
    }

    @Test
    fun `snapshots from an older format are discarded`() = runBlocking {
        val baseUrl = base().trimEnd('/')
        val key = "$baseUrl|"
        File(dir, "owner").writeText(SnapshotStore.slug(baseUrl))
        val old = File(dir, "${RoutesRepository.SNAPSHOT}-${SnapshotStore.slug(key)}.json")
        old.writeText("""{"routes":[],"middlewares":[{"name":"auth","yaml":"basicAuth: HASHSECRET"}],"configErrors":[]}""")
        val store = SnapshotStore({ dir }, json)
        store.claim(baseUrl)
        assertFalse(old.exists())
        assertNull(store.read(RoutesRepository.SNAPSHOT, key, RoutesSnapshot.serializer()))
        assertFalse(savedText().contains("HASHSECRET"))
    }

    @Test
    fun `user info is removed from urls`() {
        assertEquals("http://10.0.0.5:80/x", withoutUserInfo("http://admin:p@ss@10.0.0.5:80/x"))
        assertEquals("https://h/?a=b@c", withoutUserInfo("https://h/?a=b@c"))
        assertEquals("10.0.0.5:80", withoutUserInfo("10.0.0.5:80"))
        assertEquals("N/A", withoutUserInfo("N/A"))
        assertEquals("dial http://h:80 failed", withoutUserInfo("dial http://u:p@h:80 failed"))
    }
}
