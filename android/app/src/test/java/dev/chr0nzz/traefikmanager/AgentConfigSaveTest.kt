package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.ui.settings.AgentConfigUiState
import dev.chr0nzz.traefikmanager.ui.settings.AgentConfigViewModel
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
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private object PlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object NoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AgentConfigSaveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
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

    private fun reply(body: String, code: Int = 200) =
        server.enqueue(
            MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body),
        )

    private suspend fun viewModel(): AgentConfigViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = Json { ignoreUnknownKeys = true }
        val connections = ConnectionStore(store("connection"), PlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connections.save(server.url("/").toString(), "tm-key")
        val provider = ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, NoLegacyStore, json),
            scope,
        )
        val repository = ServersRepository(provider, AgentsRepository(provider), preferences)
        return AgentConfigViewModel(repository, SavedStateHandle(mapOf("agentId" to "a1")))
    }

    private suspend fun AgentConfigViewModel.await(done: (AgentConfigUiState) -> Boolean): AgentConfigUiState =
        withTimeout(10_000) { state.first(done) }

    @Test
    fun `a saved url is not asked for again when the reload fails`() = runBlocking {
        reply("""{"agents":[{"id":"a1","name":"Edge","url":"http://edge:8090"}]}""")
        reply("""{"ok":true}""")
        reply("""{"error":"down"}""", code = 502)

        val viewModel = viewModel()
        viewModel.await { !it.loading }
        viewModel.edit { it.copy(url = "http://edge:9000") }
        assertTrue(viewModel.state.value.needsCurrentKey)
        viewModel.edit { it.copy(currentApiKey = "agent-key") }
        viewModel.save()
        viewModel.await { it.saved && !it.loading && it.error != null }

        assertFalse(viewModel.state.value.needsCurrentKey)
        assertFalse(viewModel.state.value.dirty)
        assertEquals("", viewModel.state.value.form.currentApiKey)
        viewModel.edit { it.copy(name = "Core") }
        assertFalse(viewModel.state.value.needsCurrentKey)
    }
}
