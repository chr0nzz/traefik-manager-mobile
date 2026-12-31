package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class UiPrefs(
    @SerialName("showRouteIcons") val showRouteIcons: Boolean = false,
    @SerialName("dashPodDensity") val dashPodDensity: String = "list",
    @SerialName("logLines") val logLines: Int? = null,
    @SerialName("pqLines") val pqLines: Int? = null,
)

@Serializable
data class UiPrefsRequest(@SerialName("ui_prefs") val uiPrefs: UiPrefs)

@Serializable
data class UiPrefsResponse(
    val ok: Boolean = true,
    @SerialName("ui_prefs") val uiPrefs: UiPrefs = UiPrefs(),
    @SerialName("log_line_steps") val logLineSteps: List<Int> = emptyList(),
    val accent: JsonElement? = null,
)

@Serializable
data class RouteOverride(
    @SerialName("icon_type") val iconType: String = "",
    @SerialName("icon_url") val iconUrl: String = "",
    @SerialName("icon_slug") val iconSlug: String = "",
    @SerialName("display_name") val displayName: String = "",
    val hidden: Boolean = false,
    val url: String = "",
    @SerialName("link_disabled") val linkDisabled: Boolean = false,
    val group: String = "",
)

@Serializable
data class CustomGroup(val name: String = "")

object NameList : KSerializer<List<String>?> {
    private val names = ListSerializer(String.serializer()).nullable

    override val descriptor: SerialDescriptor = names.descriptor

    override fun serialize(encoder: Encoder, value: List<String>?) = names.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<String>? {
        val json = decoder as? JsonDecoder ?: return names.deserialize(decoder)
        val items = json.decodeJsonElement() as? JsonArray ?: return null
        return items.mapNotNull { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content }
    }
}

@Serializable
data class DashboardConfig(
    @SerialName("route_overrides") val routeOverrides: Map<String, RouteOverride> = emptyMap(),
    @SerialName("custom_groups") val customGroups: List<CustomGroup> = emptyList(),
    @SerialName("tm_route_name") val tmRouteName: String = "traefik-manager",
    val server: String = "",
    @SerialName("group_order") @Serializable(NameList::class) val groupOrder: List<String>? = null,
)

object RouteIcons {

    private val TRAILING = Regex("[-_](service|svc|router|app|container|pod)s?$", RegexOption.IGNORE_CASE)
    private val PORT = Regex(":\\d+$")
    private val ILLEGAL = Regex("[^a-z0-9-]")

    fun slugFor(route: Route): String {
        val base = route.serviceName.ifEmpty { route.name }.substringBefore('@')
        return base
            .replace(PORT, "")
            .replace(TRAILING, "")
            .lowercase()
            .replace(ILLEGAL, "")
    }

    fun urlFor(route: Route, config: DashboardConfig, baseUrl: String): String? {
        val root = baseUrl.trimEnd('/')
        val override = config.routeOverrides[route.id]

        if (override != null && override.iconType == "url" && override.iconUrl.isNotEmpty()) {
            return override.iconUrl
        }

        val slug = when {
            override != null && override.iconType == "slug" && override.iconSlug.isNotEmpty() ->
                override.iconSlug.lowercase().replace(ILLEGAL, "")
            route.name.equals(config.tmRouteName, ignoreCase = true) ->
                return "$root/static/icons/icon.png"
            else -> slugFor(route)
        }
        return if (slug.isEmpty()) null else "$root/api/dashboard/icon/$slug"
    }

    fun shorterSlugs(slug: String): List<String> {
        val out = mutableListOf<String>()
        var current = slug
        while (current.isNotEmpty()) {
            val parts = current.split('-')
            val shorter = if (parts.size > 2) parts.dropLast(1).joinToString("-") else parts[0]
            if (shorter.isEmpty() || shorter == current) break
            out += shorter
            current = shorter
        }
        return out
    }

    fun urlsFor(route: Route, config: DashboardConfig, baseUrl: String): List<String> {
        val root = baseUrl.trimEnd('/')
        val out = mutableListOf<String>()
        urlFor(route, config, baseUrl)?.let { out += it }
        for (shorter in shorterSlugs(slugFor(route))) {
            val next = "$root/api/dashboard/icon/$shorter"
            if (next !in out) out += next
        }
        return out
    }

    fun monogram(name: String): String {
        val kept = name.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
        return kept.take(2).uppercase().ifEmpty { "?" }
    }
}
