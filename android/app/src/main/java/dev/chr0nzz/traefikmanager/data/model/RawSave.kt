package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
data class RawRoute(
    val raw: String = "",
    val configFile: String = "",
    val proto: String = "",
    val error: String? = null,
    val fingerprints: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class RawRouteSave(
    val content: String,
    val applyShared: Boolean = false,
    val applyRename: Boolean = false,
    val fingerprints: JsonObject = JsonObject(emptyMap()),
    val protocol: String = "",
    val configFile: String = "",
)

@Serializable
data class DefinitionUsers(
    val count: Int = 0,
    val routes: List<String> = emptyList(),
)

@Serializable
data class SharedChange(
    val name: String = "",
    val file: String = "",
    val usedBy: DefinitionUsers = DefinitionUsers(),
) {
    fun note(): UiText {
        val shown = usedBy.routes.joinToString(", ")
        return when {
            usedBy.count == 0 -> UiText.of(R.string.routes_raw_shared_unused, name, file)
            usedBy.count > usedBy.routes.size ->
                UiText.plural(R.plurals.routes_raw_shared_used_some, usedBy.count, name, file, usedBy.count, shown)
            else -> UiText.plural(R.plurals.routes_raw_shared_used, usedBy.count, name, file, usedBy.count, shown)
        }
    }
}

@Serializable
data class RenamedCopy(
    val from: String = "",
    val to: String = "",
    val file: String = "",
    val usedBy: DefinitionUsers = DefinitionUsers(),
)

sealed interface RawSaveQuestion {

    fun notes(): List<UiText>

    data class Shared(val changes: List<SharedChange>) : RawSaveQuestion {
        override fun notes(): List<UiText> = changes.map { it.note() }
    }

    data class Copy(val copy: RenamedCopy) : RawSaveQuestion {
        override fun notes(): List<UiText> = listOfNotNull(
            UiText.of(R.string.routes_raw_copy_from, copy.from, copy.file),
            UiText.of(R.string.routes_raw_copy_to, copy.to),
            copy.usedBy.takeIf { it.count > 0 }?.let {
                UiText.plural(R.plurals.routes_raw_copy_used, it.count, it.count, copy.from, it.routes.joinToString(", "))
            },
        )
    }

    companion object {

        @Serializable
        private data class Refusal(
            val needsConfirm: Boolean = false,
            val sharedChanges: List<SharedChange> = emptyList(),
            val renamedCopy: RenamedCopy? = null,
        )

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun from(body: String): RawSaveQuestion? {
            val refusal = runCatching { json.decodeFromString(Refusal.serializer(), body) }.getOrNull() ?: return null
            return when {
                refusal.renamedCopy != null -> Copy(refusal.renamedCopy)
                refusal.needsConfirm -> Shared(refusal.sharedChanges)
                else -> null
            }
        }
    }
}
