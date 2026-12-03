package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.ApiKeyStatus
import dev.chr0nzz.traefikmanager.data.model.ConfirmAction
import dev.chr0nzz.traefikmanager.data.model.ConfirmCapability
import dev.chr0nzz.traefikmanager.data.model.ConfirmRefusal
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.model.CreateAgentRequest
import dev.chr0nzz.traefikmanager.data.model.GenerateKeyRequest
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.data.repo.AgentsRepository
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.ui.settings.ConfirmGate
import dev.chr0nzz.traefikmanager.ui.settings.ConfirmPrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val appJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

private val supported = ConfirmCapability(
    version = 1,
    password = true,
    actions = listOf(
        ConfirmAction.APIKEY_CREATE,
        ConfirmAction.AGENT_CREATE,
        ConfirmAction.AGENT_DELETE,
        ConfirmAction.AGENT_ROTATE_KEY,
    ),
)

class ConfirmRulesTest {

    @Test
    fun `older servers have no capability and are never asked`() {
        val status = appJson.decodeFromString(ApiKeyStatus.serializer(), """{"enabled":true,"count":1,"keys":[]}""")
        assertNull(status.confirm)
        val gate = ConfirmGate<Unit>()
        gate.capability = status.confirm
        assertNull(gate.start(ConfirmAction.AGENT_DELETE) { })
    }

    @Test
    fun `the capability is read from the key status`() {
        val status = appJson.decodeFromString(
            ApiKeyStatus.serializer(),
            """{"enabled":true,"confirm":{"version":1,"required":false,"password":true,"otp":true,"recent_sign_in":false,"recent_seconds":300,"actions":["agent_delete"]}}""",
        )
        val confirm = status.confirm!!
        assertTrue(confirm.otp)
        assertTrue(confirm.asks(ConfirmAction.AGENT_DELETE))
        assertFalse(confirm.asks(ConfirmAction.APIKEY_CREATE))
    }

    @Test
    fun `no prompt when the password cannot be used or the action is not checked`() {
        assertFalse(supported.copy(password = false).asks(ConfirmAction.AGENT_DELETE))
        assertFalse(supported.copy(version = 0).asks(ConfirmAction.AGENT_DELETE))
        assertFalse(supported.copy(actions = emptyList()).asks(ConfirmAction.AGENT_DELETE))
    }

    @Test
    fun `confirmation fields are left out unless a password is sent`() {
        val plain = appJson.encodeToJsonElement(GenerateKeyRequest.serializer(), GenerateKeyRequest("phone")).jsonObject
        assertEquals(setOf("device_name"), plain.keys)
        val agent = appJson.encodeToJsonElement(CreateAgentRequest.serializer(), CreateAgentRequest("edge", "http://edge:8090")).jsonObject
        assertEquals(setOf("name", "url"), agent.keys)
        val sent = appJson.encodeToJsonElement(
            GenerateKeyRequest.serializer(),
            GenerateKeyRequest("phone", confirmPassword = "pw", confirmOtp = "123456"),
        ).jsonObject
        assertEquals(JsonPrimitive("pw"), sent["confirm_password"])
        assertEquals(JsonPrimitive("123456"), sent["confirm_otp"])
        val body = appJson.encodeToJsonElement(Confirmation.serializer(), Confirmation("pw")).jsonObject
        assertEquals(setOf("confirm_password"), body.keys)
    }

    @Test
    fun `the gate asks, sends the code only when needed and needs a password`() {
        val gate = ConfirmGate<String>()
        gate.capability = supported
        assertEquals(ConfirmPrompt(otp = false), gate.start(ConfirmAction.AGENT_DELETE) { it?.password.orEmpty() })
        assertNull(gate.take("", ""))
        val (_, confirmation) = gate.take("pw", "123456")!!
        assertEquals(Confirmation("pw", null), confirmation)

        gate.capability = supported.copy(otp = true)
        assertEquals(ConfirmPrompt(otp = true), gate.start(ConfirmAction.AGENT_DELETE) { "" })
        assertEquals(Confirmation("pw", "123456"), gate.take("pw", " 123456 ")!!.second)
    }

    @Test
    fun `a wrong password asks again, a rate limit stops`() {
        val gate = ConfirmGate<Unit>()
        gate.capability = supported
        gate.start(ConfirmAction.AGENT_DELETE) { }
        val again = gate.refused(ConfirmRefusal(ConfirmRefusal.INVALID, UiText.Raw("wrong"), null))
        assertEquals(ConfirmPrompt(otp = false, error = UiText.Raw("wrong")), again)
        assertNull(gate.refused(ConfirmRefusal(ConfirmRefusal.RATE_LIMITED, UiText.Raw("later"), null)))
        assertNull(gate.take("pw", ""))
    }

    @Test
    fun `a server that turns on two-factor asks again with the code field`() {
        val gate = ConfirmGate<Unit>()
        gate.capability = supported
        gate.start(ConfirmAction.APIKEY_CREATE) { }
        val again = gate.refused(
            ConfirmRefusal(ConfirmRefusal.OTP_REQUIRED, UiText.Raw("code"), supported.copy(otp = true)),
        )
        assertEquals(true, again?.otp)
    }

    @Test
    fun `a required confirmation on an unknown server opens the prompt`() {
        val gate = ConfirmGate<Unit>()
        assertNull(gate.start(ConfirmAction.AGENT_DELETE) { })
        val again = gate.refused(
            ConfirmRefusal(ConfirmRefusal.REQUIRED, UiText.Raw("enter"), supported.copy(required = true)),
        )
        assertEquals(ConfirmPrompt(otp = false, error = UiText.Raw("enter")), again)
    }

    @Test
    fun `a refusal only asks again when the server checks that action`() {
        val notListed = ConfirmGate<Unit>()
        assertNull(notListed.start(ConfirmAction.AGENT_DELETE) { })
        assertNull(
            notListed.refused(
                ConfirmRefusal(ConfirmRefusal.REQUIRED, UiText.Raw("enter"), supported.copy(actions = listOf(ConfirmAction.APIKEY_CREATE))),
            ),
        )
        assertNull(notListed.take("pw", ""))

        val oldVersion = ConfirmGate<Unit>()
        assertNull(oldVersion.start(ConfirmAction.AGENT_DELETE) { })
        assertNull(
            oldVersion.refused(ConfirmRefusal(ConfirmRefusal.INVALID, UiText.Raw("wrong"), supported.copy(version = 0))),
        )

        val dropped = ConfirmGate<Unit>()
        dropped.capability = supported
        dropped.start(ConfirmAction.AGENT_ROTATE_KEY) { }
        assertNull(
            dropped.refused(ConfirmRefusal(ConfirmRefusal.INVALID, UiText.Raw("wrong"), supported.copy(actions = emptyList()))),
        )
    }

    @Test
    fun `no prompt when the server cannot take a password`() {
        val gate = ConfirmGate<Unit>()
        assertNull(gate.start(ConfirmAction.AGENT_DELETE) { })
        assertNull(
            gate.refused(
                ConfirmRefusal(ConfirmRefusal.UNAVAILABLE, UiText.Raw("web"), supported.copy(required = true, password = false)),
            ),
        )
    }
}

private object ConfirmPlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object ConfirmNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

@RunWith(RobolectricTestRunner::class)
class ConfirmRequestTest {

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

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { tempFolder.newFile("$name.preferences_pb") }

    private suspend fun repository(): ServersRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connections = ConnectionStore(store("connection"), ConfirmPlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connections.save(server.url("/").toString(), "tm-key")
        val provider = ApiProvider(
            ApiFactory(OkHttpClient(), appJson, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, ConfirmNoLegacyStore, appJson),
            scope,
        )
        return ServersRepository(provider, AgentsRepository(provider), preferences)
    }

    private fun reply(body: String, code: Int = 200) =
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body))

    private fun bodyOf(raw: String): JsonObject = appJson.parseToJsonElement(raw).jsonObject

    @Test
    fun `delete sends the password in a json body only when confirming`() = runBlocking {
        val repository = repository()
        reply("""{"ok":true}""")
        repository.delete("a1")
        val plain = server.takeRequest()
        assertEquals("DELETE", plain.method)
        assertEquals(0L, plain.bodySize)

        reply("""{"ok":true}""")
        repository.delete("a1", Confirmation("pw", "123456"))
        val confirmed = server.takeRequest()
        assertEquals("DELETE", confirmed.method)
        assertEquals("/api/agents/a1", confirmed.path?.substringBefore('?'))
        assertTrue(confirmed.getHeader("Content-Type").orEmpty().startsWith("application/json"))
        val body = bodyOf(confirmed.body.readUtf8())
        assertEquals(JsonPrimitive("pw"), body["confirm_password"])
        assertEquals(JsonPrimitive("123456"), body["confirm_otp"])
    }

    @Test
    fun `rotate and create carry the password`() = runBlocking {
        val repository = repository()
        reply("""{"ok":true,"agent":{"id":"a1","api_key_raw":"new-key"}}""")
        assertEquals("new-key", repository.rotateKey("a1", Confirmation("pw")))
        val rotate = server.takeRequest()
        assertEquals(JsonPrimitive("pw"), bodyOf(rotate.body.readUtf8())["confirm_password"])

        reply("""{"ok":true,"agent":{"id":"a2","api_key_raw":"k"}}""")
        repository.create("edge", "http://edge:8090", Confirmation("pw"))
        val create = bodyOf(server.takeRequest().body.readUtf8())
        assertEquals(JsonPrimitive("pw"), create["confirm_password"])
        assertEquals(JsonPrimitive("edge"), create["name"])
    }

    @Test
    fun `a confirmation refusal keeps its code, text and capability`() = runBlocking {
        val repository = repository()
        reply(
            """{"ok":false,"code":"confirm_otp_required","error":"Enter your two-factor code to confirm this action.","confirm":{"version":1,"required":false,"password":true,"otp":true,"actions":["agent_delete"]}}""",
            code = 403,
        )
        try {
            repository.delete("a1", Confirmation("pw"))
            fail("expected a refusal")
        } catch (refusal: ConfirmRefusal) {
            assertEquals(ConfirmRefusal.OTP_REQUIRED, refusal.code)
            assertEquals(UiText.Raw("Enter your two-factor code to confirm this action."), refusal.text)
            assertEquals(true, refusal.capability?.otp)
        }
    }

    @Test
    fun `a rate limit is a refusal that does not ask again`() = runBlocking {
        val repository = repository()
        reply("""{"ok":false,"code":"confirm_rate_limited","error":"Too many failed confirmations. Try again later."}""", code = 429)
        try {
            repository.rotateKey("a1", Confirmation("pw"))
            fail("expected a refusal")
        } catch (refusal: ConfirmRefusal) {
            assertFalse(refusal.asksAgain)
        }
    }

    @Test
    fun `other errors still show the server's text`() = runBlocking {
        val repository = repository()
        reply("""{"error":"Agent not found"}""", code = 404)
        try {
            repository.rotateKey("a1")
            fail("expected an error")
        } catch (error: LocalizedException) {
            assertFalse(error is ConfirmRefusal)
            assertEquals(UiText.Raw("Agent not found"), error.text)
        }
    }
}
