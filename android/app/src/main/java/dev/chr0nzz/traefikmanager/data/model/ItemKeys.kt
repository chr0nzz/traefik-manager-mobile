package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RouteKey(val id: String, val protocol: String, val enabled: Boolean, val configFile: String = "") {

    fun inAnotherFile(other: RouteKey): Boolean = configFile != other.configFile && copy(configFile = other.configFile) == other

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String?): RouteKey? =
            text?.let { runCatching { Json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

val Route.key: RouteKey get() = RouteKey(id, protocol.lowercase(), enabled, configFile)

val Route.inFile: Boolean get() = provider.isEmpty() || provider == "file"

val Route.place: String
    get() = listOf(protocol.uppercase(), configFile).filter { it.isNotEmpty() }.joinToString(UiText.SEPARATOR)

fun List<Route>.exactly(key: RouteKey): Route? = firstOrNull { it.key == key }

fun List<Route>.chosen(key: RouteKey?): Route? {
    if (key == null) return null
    return exactly(key) ?: filter {
        it.id == key.id && it.key.protocol == key.protocol && (key.configFile.isEmpty() || it.configFile == key.configFile)
    }.singleOrNull()
}

fun List<Route>.copyOf(key: RouteKey): Route? = filter { it.inFile && it.key == key }.getOrNull(1)

fun List<Route>.twinsOf(key: RouteKey): List<Route> =
    listOfNotNull(copyOf(key)) + filter { it.inFile && it.id == key.id && it.key != key }

@Serializable
data class MiddlewareKey(val type: String, val name: String, val configFile: String) {

    val used: String get() = "$type:$name"

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String?): MiddlewareKey? =
            text?.let { runCatching { Json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

val MiddlewareDef.key: MiddlewareKey get() = MiddlewareKey(type.ifEmpty { "http" }.lowercase(), name, configFile)

val MiddlewareDef.place: String
    get() = listOf(key.type.uppercase(), configFile).filter { it.isNotEmpty() }.joinToString(UiText.SEPARATOR)

fun List<MiddlewareDef>.copyOf(key: MiddlewareKey): MiddlewareDef? = filter { it.key == key }.getOrNull(1)

fun List<MiddlewareDef>.chosen(key: MiddlewareKey?): MiddlewareDef? {
    if (key == null) return null
    return firstOrNull { it.key == key } ?: filter { it.key.used == key.used }.singleOrNull()
}
