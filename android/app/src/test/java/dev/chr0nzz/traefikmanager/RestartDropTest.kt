package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.repo.RestartDrop
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.StaticConfigRepository
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private object RestartPlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object RestartNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

class RestartDropRulesTest {

    @Test
    fun `only a 502 or 504 without a manager error counts as a proxy reply`() {
        assertTrue(RestartDrop.proxyReply(502, null))
        assertTrue(RestartDrop.proxyReply(504, " "))
        assertFalse(RestartDrop.proxyReply(502, "Cannot reach agent (connection refused)"))
        assertFalse(RestartDrop.proxyReply(504, "Agent timed out"))
        assertFalse(RestartDrop.proxyReply(500, null))
        assertFalse(RestartDrop.proxyReply(503, null))
    }

    @Test
    fun `a dropped connection counts, a refused or unknown one does not`() {
        assertTrue(RestartDrop.dropped(EOFException()))
        assertTrue(RestartDrop.dropped(SocketException("Connection reset")))
        assertTrue(RestartDrop.dropped(IOException("unexpected end of stream on http://tm/...")))
        assertTrue(RestartDrop.dropped(IOException("wrapped", EOFException())))
        assertTrue(RestartDrop.dropped(ConnectException("refused").apply { addSuppressed(EOFException()) }))
        assertFalse(RestartDrop.dropped(ConnectException("refused")))
        assertFalse(RestartDrop.dropped(UnknownHostException("tm")))
        assertFalse(RestartDrop.dropped(SocketTimeoutException("timeout")))
        assertFalse(RestartDrop.dropped(javax.net.ssl.SSLHandshakeException("untrusted")))
        assertFalse(RestartDrop.dropped(IOException("other")))
    }
}

@RunWith(RobolectricTestRunner::class)
class RestartDropTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { tempFolder.newFile("$name.preferences_pb") }

    private suspend fun repository(baseUrl: String = server.url("/").toString()): StaticConfigRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = Json { ignoreUnknownKeys = true }
        val connections = ConnectionStore(store("connection"), RestartPlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connections.save(baseUrl, "tm-key")
        val provider = ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, RestartNoLegacyStore, json),
            scope,
        )
        return StaticConfigRepository(provider, ServerScope(provider, scope, SnapshotStore({ tempFolder.newFolder() }, Json)))
    }

    private fun reply(code: Int, body: String, type: String = "application/json") =
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", type).setBody(body))

    @Test
    fun `the manager's own 502 is shown`() = runBlocking {
        reply(502, """{"error":"Cannot reach agent (connection refused)"}""")
        try {
            repository().run { restart(server()) }
            fail("expected the agent error")
        } catch (error: LocalizedException) {
            assertEquals(UiText.Raw("Cannot reach agent (connection refused)"), error.text)
        }
    }

    @Test
    fun `the manager's own 504 is shown`() = runBlocking {
        reply(504, """{"error":"Agent timed out"}""")
        try {
            repository().run { restart(server()) }
            fail("expected the timeout error")
        } catch (error: LocalizedException) {
            assertEquals(UiText.Raw("Agent timed out"), error.text)
        }
    }

    @Test
    fun `a proxy 502 without a manager error is the expected restart`() = runBlocking {
        reply(502, "Bad Gateway", type = "text/plain")
        repository().run { restart(server()) }
    }

    @Test
    fun `a connection dropped after the request is the expected restart`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        repository().run { restart(server()) }
    }

    @Test
    fun `a server that cannot be reached is an error`() = runBlocking {
        val url = server.url("/").toString()
        server.shutdown()
        try {
            repository(url).run { restart(server()) }
            fail("expected a connection error")
        } catch (error: IOException) {
            assertFalse(RestartDrop.dropped(error))
        }
    }
}
