package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class ServerAccent(val dark: String = "", val light: String = "") {

    fun valid(): ServerAccent? = takeIf { HEX.matches(dark) && HEX.matches(light) }

    companion object {
        private val HEX = Regex("#[0-9a-fA-F]{6}")

        fun from(element: JsonElement?): ServerAccent? {
            val fields = element as? JsonObject ?: return null
            return ServerAccent(text(fields["dark"]), text(fields["light"])).valid()
        }

        private fun text(element: JsonElement?): String =
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    }
}
