package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.api.DemoApi
import dev.chr0nzz.traefikmanager.data.model.AgentUrl
import dev.chr0nzz.traefikmanager.data.model.LocalizedException
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.ui.settings.AgentForm
import dev.chr0nzz.traefikmanager.ui.settings.changesFrom
import dev.chr0nzz.traefikmanager.ui.settings.needsCurrentKey
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentUrlTest {

    private val original = AgentForm(name = "Edge", url = "http://edge:8090")

    private suspend fun demoUpdate(body: JsonObject) =
        runCatching { DemoApi().updateAgent("demo-agent-1", body) }

    @Test
    fun `whitespace and trailing slashes are stripped`() {
        assertEquals("http://edge:8090", AgentUrl.normalize("  http://edge:8090//  "))
        assertFalse(AgentUrl.changed(" http://edge:8090/ ", "http://edge:8090"))
        assertFalse(AgentUrl.changed("http://edge:8090", "http://edge:8090/"))
    }

    @Test
    fun `a different scheme host port or path is a change`() {
        assertTrue(AgentUrl.changed("https://edge:8090", "http://edge:8090"))
        assertTrue(AgentUrl.changed("http://core:8090", "http://edge:8090"))
        assertTrue(AgentUrl.changed("http://edge:9000", "http://edge:8090"))
        assertTrue(AgentUrl.changed("http://edge:8090/tm", "http://edge:8090"))
    }

    @Test
    fun `the current key is sent with a new url`() {
        val form = original.copy(url = "http://edge:9000", currentApiKey = " k ")
        assertTrue(form.needsCurrentKey(original))
        assertEquals(
            mapOf("url" to JsonPrimitive("http://edge:9000"), "current_api_key" to JsonPrimitive("k")),
            form.changesFrom(original),
        )
    }

    @Test
    fun `the current key is left out when the url stays the same`() {
        assertEquals(
            mapOf("name" to JsonPrimitive("Core")),
            original.copy(name = "Core", currentApiKey = "k").changesFrom(original),
        )
        val slash = original.copy(url = "http://edge:8090/", currentApiKey = "k")
        assertFalse(slash.needsCurrentKey(original))
        assertEquals(mapOf("url" to JsonPrimitive("http://edge:8090/")), slash.changesFrom(original))
        assertTrue(original.copy(url = " http://edge:8090 ", currentApiKey = "k").changesFrom(original).isEmpty())
    }

    @Test
    fun `a blank current key is never sent`() {
        val changes = original.copy(url = "http://edge:9000", currentApiKey = "  ").changesFrom(original)
        assertEquals(setOf("url"), changes.keys)
    }

    @Test
    fun `a refused update shows the message from the server`() {
        val body = """{"ok":false,"code":"agent_key_invalid","error":"That key is not right"}"""
        val refusal = retrofit2.HttpException(retrofit2.Response.error<Any>(403, body.toResponseBody(null)))
        assertEquals(UiText.Raw("That key is not right"), UiText.failure(refusal, R.string.agent_error_save))
    }

    @Test
    fun `the demo asks for the current key only with a new url`() = runTest {
        val refused = demoUpdate(buildJsonObject { put("url", "http://other:8090") })
        assertTrue(refused.exceptionOrNull() is LocalizedException)
        val accepted = demoUpdate(
            buildJsonObject {
                put("url", "http://other:8090")
                put("current_api_key", "k")
            },
        )
        assertTrue(accepted.getOrThrow().ok)
        assertTrue(demoUpdate(buildJsonObject { put("name", "edge") }).getOrThrow().ok)
        val slash = demoUpdate(buildJsonObject { put("url", "https://agent-fra.example.com:8090/") })
        assertTrue(slash.getOrThrow().ok)
    }

    @Test
    fun `every demo agent has a config`() = runTest {
        val demo = DemoApi()
        assertEquals(demo.agents().agents.map { it.id to it.url }, demo.agentConfigs().agents.map { it.id to it.url })
    }
}
