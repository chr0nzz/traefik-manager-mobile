package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class MiddlewareChoice(val type: String, val name: String, val configFile: String, val alone: Boolean = false) {

    private val key: MiddlewareKey get() = MiddlewareKey(type, name, configFile)

    fun encode(): String = Json.encodeToString(serializer(), this)

    fun find(all: List<MiddlewareDef>): MiddlewareDef? =
        all.firstOrNull { it.key == key }
            ?: all.filter { it.key.used == key.used }.singleOrNull()
            ?: all.filter { it.name == name }.singleOrNull().takeIf { alone }

    companion object {
        fun of(chosen: MiddlewareDef, all: List<MiddlewareDef>): MiddlewareChoice = with(chosen.key) {
            MiddlewareChoice(type, name, configFile, alone = all.count { it.name == name } == 1)
        }

        fun decode(text: String): MiddlewareChoice = runCatching { Json.decodeFromString(serializer(), text) }
            .getOrElse { MiddlewareChoice(type = "", name = text, configFile = "", alone = true) }
    }
}

object MiddlewareTwins {

    private val BLOCK = Regex("""(?:---[ \t]+)?\{?\s*["']?(http|tcp)["']?[ \t]*:""")

    fun requireFree(form: MiddlewareForm, edited: MiddlewareKey?, all: List<MiddlewareDef>) {
        val target = MiddlewareKey(blockType(form.yaml) ?: form.protocol.wire, form.name.trim(), form.configFile)
        val taken = target != edited && all.any {
            it.key != edited && it.key.used == target.used &&
                (it.configFile == target.configFile || it.configFile.isEmpty() || target.configFile.isEmpty())
        }
        if (taken) throw LocalizedException(UiText.of(R.string.middlewares_error_taken, target.name))
    }

    fun blockType(yaml: String): String? {
        val content = yaml.trim().lines().map { it.trim() }
            .dropWhile { it.isEmpty() || it.startsWith("#") || it == "---" || it.startsWith("--- #") }
            .joinToString("\n")
        return BLOCK.matchAt(content, 0)?.groupValues?.get(1)
    }
}
