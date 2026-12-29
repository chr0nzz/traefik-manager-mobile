package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class MiddlewareKey(val type: String, val name: String, val configFile: String) {
    val used: String get() = "$type:$name"
}

val MiddlewareDef.key: MiddlewareKey
    get() = MiddlewareKey(MiddlewareProtocol.from(type.ifEmpty { "http" }).wire, name, configFile)

@Serializable
data class MiddlewareChoice(val type: String, val name: String, val configFile: String, val alone: Boolean) {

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

    private val VERSION = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?""")

    private val BLOCK = Regex("""(?:---[ \t]+)?\{?\s*["']?(http|tcp)["']?[ \t]*:""")

    fun requireOne(chosen: MiddlewareKey, version: String?, all: List<MiddlewareDef>) {
        val other = all.copyOf(chosen) ?: all.firstOrNull {
            it.name == chosen.name && it.key != chosen && (chosen.configFile.isEmpty() || it.configFile == chosen.configFile)
        }.takeUnless { tellsTypesApart(version) }
        if (other != null) refuse(other)
    }

    fun requireFree(form: MiddlewareForm, edited: MiddlewareKey?, all: List<MiddlewareDef>) {
        if (edited != null) all.copyOf(edited)?.let(::refuse)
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

    private fun List<MiddlewareDef>.copyOf(key: MiddlewareKey): MiddlewareDef? = filter { it.key == key }.getOrNull(1)

    private fun tellsTypesApart(version: String?): Boolean {
        val found = version?.trim()?.let(VERSION::matchEntire)?.destructured?.toList()?.map { it.toIntOrNull() ?: return false } ?: return false
        return compareValuesBy(found, listOf(1, 17, 3), { it[0] }, { it[1] }, { it[2] }) >= 0
    }

    private fun refuse(other: MiddlewareDef): Nothing {
        val place = listOf(other.key.type.uppercase(), other.configFile).filter { it.isNotEmpty() }.joinToString(UiText.SEPARATOR)
        throw LocalizedException(UiText.of(R.string.middlewares_error_twin, other.name, place))
    }
}
