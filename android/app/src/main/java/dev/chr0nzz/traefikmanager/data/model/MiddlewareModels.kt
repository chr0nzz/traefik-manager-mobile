package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.Serializable
import dev.chr0nzz.traefikmanager.R

@Serializable
data class MiddlewareTemplate(
    val id: String = "",
    val name: String = "",
    val yaml: String = "",
)

@Serializable
data class MiddlewareTemplatesResponse(
    val templates: List<MiddlewareTemplate> = emptyList(),
)

@Serializable
data class TemplateBody(
    val name: String,
    val yaml: String,
)

@Serializable
data class HtpasswdRequest(
    val username: String,
    val password: String,
)

@Serializable
data class HtpasswdResponse(
    val ok: Boolean = false,
    val entry: String = "",
    val error: String? = null,
)

@Serializable
data class DigestRequest(
    val username: String,
    val password: String,
    val realm: String = "",
)

enum class MiddlewareProtocol(val wire: String) {
    Http("http"),
    Tcp("tcp"),
    ;

    companion object {
        fun from(value: String): MiddlewareProtocol =
            entries.firstOrNull { it.wire == value.lowercase() } ?: Http
    }
}

data class MiddlewareForm(
    val name: String = "",
    val protocol: MiddlewareProtocol = MiddlewareProtocol.Http,
    val yaml: String = "",
    val configFile: String = "",
    val isEdit: Boolean = false,
    val originalName: String = "",
    val originalProtocol: MiddlewareProtocol = MiddlewareProtocol.Http,
) {
    val validationError: UiText?
        get() = when {
            name.isBlank() -> UiText.of(R.string.middlewares_error_no_name)
            EntityNames.problem(name) != null -> EntityNames.problem(name)
            yaml.isBlank() -> UiText.of(R.string.middlewares_error_empty)
            else -> null
        }

    val isValid: Boolean get() = validationError == null
}

object MiddlewareFormEncoder {

    fun fields(form: MiddlewareForm, agentId: String?): List<Pair<String, String>> = listOf(
        "middlewareName" to form.name.trim(),
        "middlewareContent" to form.yaml.trim(),
        "mwProtocol" to form.protocol.wire,
        "isMwEdit" to form.isEdit.toString(),
        "originalMwId" to form.originalName,
        "originalMwProtocol" to form.originalProtocol.wire,
        "configFile" to form.configFile,
        "agent_id" to agentId.orEmpty(),
    )
}

object MiddlewareUsage {

    fun countsFor(routes: List<Route>, middlewares: List<MiddlewareDef>): Map<String, Int> {
        val referenced = mutableMapOf<String, Int>()
        routes.forEach { route ->
            val names = (route.middlewareNames + route.entrypointMiddlewares)
                .map { "${route.protocol.lowercase()}:${it.substringBefore('@')}" }
                .toSet()
            names.forEach { name -> referenced[name] = (referenced[name] ?: 0) + 1 }
        }
        val chainMembers = middlewares.flatMap { middleware ->
            chainRefs(middleware.yaml).map { "${middleware.key.type}:${it.substringBefore('@')}" to middleware.key.used }
        }
        chainMembers.forEach { (member, owner) ->
            val ownerUses = referenced[owner] ?: 0
            if (ownerUses > 0) referenced[member] = (referenced[member] ?: 0) + ownerUses
        }
        return middlewares.associate { it.key.used to (referenced[it.key.used] ?: 0) }
    }

    fun liveUsers(envelope: ProtoEnvelope): Map<String, List<String>> = buildMap {
        listOf("http" to envelope.http, "tcp" to envelope.tcp).forEach { (proto, items) ->
            items.forEach { item ->
                if (!item.name.endsWith("@file")) return@forEach
                val users = item.usedBy.orEmpty().filter { it.contains('@') && !it.endsWith("@file") }
                if (users.isNotEmpty()) put("$proto:${item.name.substringBefore('@')}", users)
            }
        }
    }

    fun externalUsersFor(
        live: Map<String, List<String>>,
        routes: List<Route>,
        middlewares: List<MiddlewareDef>,
    ): Map<String, List<String>> {
        val known = routes.map { it.id }.toSet()
        return middlewares.mapNotNull { middleware ->
            val key = "${middleware.type.ifEmpty { "http" }.lowercase()}:${middleware.name.substringBefore('@')}"
            val users = live[key].orEmpty().filter { it !in known }.sorted()
            if (users.isEmpty()) null else middleware.key.used to users
        }.toMap()
    }

    private val CHAIN_ITEM = Regex("""^\s*-\s*(.+?)\s*$""", RegexOption.MULTILINE)

    private fun chainRefs(yaml: String): List<String> {
        if (!yaml.contains("chain:")) return emptyList()
        val afterChain = yaml.substringAfter("chain:", "")
        return CHAIN_ITEM.findAll(afterChain)
            .map { it.groupValues[1].trim('"', '\'', ' ') }
            .filter { it.isNotEmpty() }
            .toList()
    }
}
