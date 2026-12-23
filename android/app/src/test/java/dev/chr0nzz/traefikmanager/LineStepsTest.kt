package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.UiPrefs
import dev.chr0nzz.traefikmanager.data.model.UiPrefsRequest
import dev.chr0nzz.traefikmanager.data.model.UiPrefsResponse
import dev.chr0nzz.traefikmanager.data.repo.LineSteps
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LineStepsTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    @Test
    fun `server steps are used when valid and fall back otherwise`() {
        assertEquals(listOf(250, 1000, 5000, 20000), LineSteps.clean(listOf(20000, 250, 5000, 1000)))
        assertEquals(LineSteps.DEFAULT, LineSteps.clean(emptyList()))
        assertEquals(LineSteps.DEFAULT, LineSteps.clean(listOf(100, 100, 200, 300)))
        assertEquals(LineSteps.DEFAULT, LineSteps.clean(listOf(0, 100, 200, 300)))
        assertEquals(LineSteps.DEFAULT, LineSteps.clean(listOf(100, 200, 300, 60000)))
    }

    @Test
    fun `the logs start at the saved count or the first step, the card at the saved count or the largest`() {
        val steps = listOf(100, 500, 5000, 20000)
        assertEquals(500, LineSteps(steps, logLines = 500).logOrFirst())
        assertEquals(100, LineSteps(steps, logLines = 777).logOrFirst())
        assertEquals(5000, LineSteps(steps, pqLines = 5000).pqOrLast())
        assertEquals(20000, LineSteps(steps, pqLines = null).pqOrLast())
    }

    @Test
    fun `saving one count does not send the other preferences`() {
        val body = json.encodeToString(UiPrefsRequest.serializer(), UiPrefsRequest(UiPrefs(pqLines = 1000)))
        assertEquals("""{"ui_prefs":{"pqLines":1000}}""", body)
        assertFalse(body.contains("logLines"))
    }

    @Test
    fun `the steps and counts are read from the preferences response`() {
        val response = json.decodeFromString(
            UiPrefsResponse.serializer(),
            """{"ok":true,"ui_prefs":{"logLines":200,"pqLines":1000},"log_line_steps":[100,200,500,1000]}""",
        )
        assertEquals(listOf(100, 200, 500, 1000), response.logLineSteps)
        assertEquals(200, response.uiPrefs.logLines)
        assertEquals(1000, response.uiPrefs.pqLines)
    }
}
