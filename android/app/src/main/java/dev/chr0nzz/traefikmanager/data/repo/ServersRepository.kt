package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.Agent
import dev.chr0nzz.traefikmanager.data.model.AgentConfig
import dev.chr0nzz.traefikmanager.data.model.AgentHealth
import dev.chr0nzz.traefikmanager.data.model.CreateAgentRequest
import dev.chr0nzz.traefikmanager.data.model.ConfirmCapability
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.model.confirmed
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.chr0nzz.traefikmanager.data.model.UiText

data class ServerEntry(
    val id: String?,
    val name: String,
    val url: String = "",
    val health: AgentHealth? = null,
    val agent: Agent? = null,
) {
    val isHost: Boolean get() = id == null

    val reachable: Boolean get() = isHost || health?.ok == true

    val label: UiText get() = if (isHost) UiText.of(R.string.common_host) else UiText.Raw(name)

    val detail: UiText
        get() = when {
            isHost -> UiText.of(R.string.app_name)
            health == null -> UiText.Raw(url)
            health.ok -> UiText.Raw(
                listOfNotNull(
                    health.version?.let { "v$it" },
                    health.latencyMs?.let { "${it}ms" },
                ).joinToString(UiText.SEPARATOR).ifEmpty { url },
            )
            else -> UiText.messageOr(health.error, R.string.server_unreachable)
        }
}

@Singleton
class ServersRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val agentsRepository: AgentsRepository,
    private val preferencesStore: PreferencesStore,
) {

    suspend fun servers(probeHealth: Boolean = true): List<ServerEntry> = coroutineScope {
        val agents = runCatching { agentsRepository.agents() }.getOrDefault(emptyList())
        val host = ServerEntry(id = null, name = "Host")
        if (!probeHealth || agents.isEmpty()) {
            return@coroutineScope listOf(host) + agents.map { ServerEntry(it.id, it.name, it.url, agent = it) }
        }
        val probes = agents.map { agent ->
            async {
                ServerEntry(
                    id = agent.id,
                    name = agent.name.ifEmpty { agent.id },
                    url = agent.url,
                    health = runCatching { apiProvider.api().agentHealth(agent.id) }.getOrNull(),
                    agent = agent,
                )
            }
        }
        listOf(host) + probes.map { it.await() }
    }

    suspend fun select(id: String?) = preferencesStore.setActiveAgent(id)

    suspend fun confirmCapability(): ConfirmCapability? =
        runCatching { apiProvider.apiFor(null).apiKeyStatus().confirm }.getOrNull()

    suspend fun create(name: String, url: String, confirmation: Confirmation? = null): String? {
        if (!(name.isNotBlank() && url.isNotBlank())) fail(null, R.string.error_a_name_and_a_url_are)
        val request = CreateAgentRequest(
            name = name.trim(),
            url = url.trim().trimEnd('/'),
            confirmPassword = confirmation?.password,
            confirmOtp = confirmation?.otp,
        )
        val response = confirmed(R.string.error_could_not_add_the_server) { apiProvider.api().createAgent(request) }
        if (!response.ok) fail(response.error, R.string.error_could_not_add_the_server)
        return response.rawKey
    }

    suspend fun config(id: String): AgentConfig? =
        apiProvider.api().agentConfigs().agents.firstOrNull { it.id == id }

    suspend fun update(id: String, changes: Map<String, JsonElement>) {
        val name = (changes["name"] as? JsonPrimitive)?.content
        val url = (changes["url"] as? JsonPrimitive)?.content
        if (!(name == null || name.isNotBlank())) fail(null, R.string.error_the_name_cannot_be_empty)
        if (!(url == null || url.isNotBlank())) fail(null, R.string.error_the_url_cannot_be_empty)
        val response = apiProvider.api().updateAgent(id, JsonObject(changes))
        if (!response.ok) fail(response.error, R.string.error_could_not_save_the_server)
    }

    suspend fun delete(id: String, confirmation: Confirmation? = null) {
        val response = confirmed(R.string.error_could_not_remove_the_server) {
            if (confirmation == null) {
                apiProvider.api().deleteAgent(id)
            } else {
                apiProvider.api().deleteAgentConfirmed(id, confirmation)
            }
        }
        if (!response.ok) fail(response.error, R.string.error_could_not_remove_the_server)
        if (preferencesStore.preferences.first().activeAgentId == id) preferencesStore.setActiveAgent(null)
    }

    suspend fun rotateKey(id: String, confirmation: Confirmation? = null): String {
        val response = confirmed(R.string.error_could_not_rotate_the_key) {
            if (confirmation == null) {
                apiProvider.api().rotateAgentKey(id)
            } else {
                apiProvider.api().rotateAgentKeyConfirmed(id, confirmation)
            }
        }
        if (!response.ok) fail(response.error, R.string.error_could_not_rotate_the_key)
        return response.rawKey ?: fail(null, R.string.error_the_server_did_not_return_a)
    }

    suspend fun reconcileActive(agents: List<Agent>): Boolean {
        val active = preferencesStore.preferences.first().activeAgentId ?: return false
        if (agents.any { it.id == active }) return false
        preferencesStore.setActiveAgent(null)
        return true
    }
}
