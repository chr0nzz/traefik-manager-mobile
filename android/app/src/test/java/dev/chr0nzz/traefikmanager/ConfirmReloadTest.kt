package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.ManagerSettingsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.ServerSettingsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.ui.settings.AuthSettingsViewModel
import dev.chr0nzz.traefikmanager.ui.settings.ServersViewModel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private object ReloadPlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object ReloadNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

private const val WITH_CONFIRM =
    """{"enabled":true,"count":0,"keys":[],"confirm":{"version":1,"required":false,"password":true,"otp":false,"actions":["apikey_create","agent_create","agent_delete","agent_rotate_key"]}}"""
private const val WITHOUT_CONFIRM = """{"enabled":true,"count":0,"keys":[]}"""

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConfirmReloadTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val status = AtomicReference<MockResponse>()
    private val statusReads = AtomicInteger()
    private val agentReads = AtomicInteger()
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    private fun jsonReply(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        status.set(jsonReply(WITH_CONFIRM))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                return when {
                    path == "/api/auth/apikey/status" -> {
                        statusReads.incrementAndGet()
                        status.get()
                    }
                    path == "/api/agents" && request.method == "GET" -> {
                        agentReads.incrementAndGet()
                        jsonReply("""{"agents":[]}""")
                    }
                    path == "/api/agents" -> jsonReply("""{"ok":true,"agent":{"id":"a1","api_key_raw":"k"}}""")
                    path == "/api/auth/apikey/generate" -> jsonReply("""{"ok":true,"key":"tm-new"}""")
                    path == "/api/settings" -> jsonReply("""{"auth_enabled":true}""")
                    else -> jsonReply("""{}""")
                }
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

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { tempFolder.newFile("$name.preferences_pb") }

    private suspend fun provider(): Pair<ApiProvider, PreferencesStore> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connections = ConnectionStore(store("connection"), ReloadPlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connections.save(server.url("/").toString(), "tm-key")
        val provider = ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, ReloadNoLegacyStore, json),
            scope,
        )
        return provider to preferences
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }

    private suspend fun ServersViewModel.reloaded(reads: Int) {
        until { agentReads.get() >= reads }
        withTimeout(10_000) { state.first { !it.loading } }
    }

    @Test
    fun `servers forget the confirmation when a later status has none or fails`() = runBlocking {
        val (provider, preferences) = provider()
        val serverScope = ServerScope(provider, scope, SnapshotStore({ tempFolder.newFolder() }, Json))
        val viewModel = ServersViewModel(ServersRepository(provider, AgentsRepository(provider), preferences), serverScope)
        viewModel.reloaded(1)
        viewModel.add("edge", "http://edge:8090")
        assertNotNull(viewModel.state.value.confirmPrompt)
        viewModel.cancelConfirm()

        status.set(jsonReply(WITHOUT_CONFIRM))
        viewModel.load()
        viewModel.reloaded(2)
        viewModel.add("edge", "http://edge:8090")
        assertNull(viewModel.state.value.confirmPrompt)
        viewModel.reloaded(3)
        withTimeout(10_000) { viewModel.state.first { !it.busy } }

        status.set(jsonReply(WITH_CONFIRM))
        viewModel.load()
        viewModel.reloaded(4)
        viewModel.add("edge", "http://edge:8090")
        assertNotNull(viewModel.state.value.confirmPrompt)
        viewModel.cancelConfirm()

        status.set(jsonReply("""{"error":"down"}""", code = 500))
        viewModel.load()
        viewModel.reloaded(5)
        viewModel.add("edge", "http://edge:8090")
        assertNull(viewModel.state.value.confirmPrompt)
    }

    @Test
    fun `api keys forget the confirmation when a later status has none or fails`() = runBlocking {
        val (provider, _) = provider()
        val serverScope = ServerScope(provider, scope, SnapshotStore({ tempFolder.newFolder() }, Json))
        val settings = ManagerSettingsRepository(provider, ServerSettingsRepository(provider, serverScope, scope))
        val viewModel = AuthSettingsViewModel(provider, settings)
        suspend fun reloaded(reads: Int) {
            until { statusReads.get() >= reads }
            withTimeout(10_000) { viewModel.state.first { !it.loading } }
        }
        reloaded(1)
        viewModel.generateKey("phone")
        assertNotNull(viewModel.state.value.confirmPrompt)
        viewModel.cancelConfirm()

        status.set(jsonReply(WITHOUT_CONFIRM))
        viewModel.load()
        reloaded(2)
        viewModel.generateKey("phone")
        assertNull(viewModel.state.value.confirmPrompt)
        until { statusReads.get() >= 3 }
        withTimeout(10_000) { viewModel.state.first { !it.loading && !it.busy } }

        status.set(jsonReply(WITH_CONFIRM))
        viewModel.load()
        reloaded(4)
        viewModel.generateKey("phone")
        assertNotNull(viewModel.state.value.confirmPrompt)
        viewModel.cancelConfirm()

        status.set(jsonReply("""{"error":"down"}""", code = 500))
        viewModel.load()
        reloaded(5)
        viewModel.generateKey("phone")
        assertNull(viewModel.state.value.confirmPrompt)
    }
}
