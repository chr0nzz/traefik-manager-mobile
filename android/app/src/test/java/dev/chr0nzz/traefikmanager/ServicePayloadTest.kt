package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.ServicePayload
import dev.chr0nzz.traefikmanager.di.AppModule
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ServicePayloadTest {

    @Test
    fun `a new service always says it has no original name`() {
        val sent = body(ServicePayload(name = "web", type = "loadBalancer"))
        assertEquals("", sent["originalName"]?.jsonPrimitive?.content)
        assertEquals(setOf("name", "type", "originalName"), sent.keys)
    }

    @Test
    fun `an edited service keeps its original name`() {
        val sent = body(ServicePayload(name = "web", type = "loadBalancer", originalName = "old"))
        assertEquals("old", sent["originalName"]?.jsonPrimitive?.content)
    }

    private fun body(payload: ServicePayload): JsonObject {
        val json = AppModule.provideJson()
        return json.encodeToJsonElement(ServicePayload.serializer(), payload).jsonObject
    }
}
