package dev.chr0nzz.traefikmanager.data.api

import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.Traefik38
import dev.chr0nzz.traefikmanager.data.model.TransportTls
import dev.chr0nzz.traefikmanager.data.model.TransportTlsGate
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface ApiState {
    data object Loading : ApiState
    data object Disconnected : ApiState
    data class Ready(
        val api: TmApi,
        val baseUrl: String,
        val demo: Boolean,
        val agentId: String?,
        val apiKey: String? = null,
    ) : ApiState {
        val place: String get() = "$demo|$baseUrl|$agentId"
    }
}

@Singleton
class ApiProvider @Inject constructor(
    private val factory: ApiFactory,
    private val connectionStore: ConnectionStore,
    private val preferencesStore: PreferencesStore,
    private val migration: LegacyCredentialsMigration,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    val state: StateFlow<ApiState> = flow {
        migration.runIfNeeded()
        emitAll(
            combine(
                connectionStore.connection,
                preferencesStore.preferences.map { it.activeAgentId }.distinctUntilChanged(),
            ) { connection, agentId ->
                when {
                    connection == null -> ApiState.Disconnected
                    connection.demo -> ApiState.Ready(DemoApi(), connection.baseUrl, true, null)
                    else -> ApiState.Ready(
                        api = factory.create(connection.baseUrl, connection.apiKey, agentId),
                        baseUrl = connection.baseUrl,
                        demo = false,
                        agentId = agentId,
                        apiKey = connection.apiKey,
                    )
                }
            },
        )
    }.stateIn(scope, SharingStarted.Eagerly, ApiState.Loading)

    suspend fun ready(): ApiState.Ready =
        state.first { it is ApiState.Ready } as ApiState.Ready

    suspend fun api(): TmApi = ready().api

    private fun sameServer(server: ApiState.Ready, now: ApiState): Boolean =
        now is ApiState.Ready && now.place == server.place

    fun isOn(server: ApiState.Ready): Boolean = sameServer(server, state.value)

    fun stillOn(server: ApiState.Ready): ApiState.Ready =
        if (isOn(server)) server else fail(null, R.string.error_server_changed)

    suspend fun awaitLeft(server: ApiState.Ready) {
        state.first { it !is ApiState.Loading && !sameServer(server, it) }
    }

    suspend fun traefik38(): Boolean = runCatching { Traefik38.traefik(api().traefikVersion().version) }.getOrDefault(false)

    suspend fun supports38(): Boolean = traefik38() &&
        runCatching { Traefik38.supported("3.8.0", apiFor(null).managerVersion().version) }.getOrDefault(false)

    suspend fun transportTlsGate(): TransportTlsGate = runCatching {
        TransportTls.gate(api().traefikVersion().version, apiFor(null).managerVersion().version)
    }.getOrDefault(TransportTlsGate())

    suspend fun apiFor(agentId: String?): TmApi {
        val ready = ready()
        if (ready.demo) return ready.api
        if (agentId == ready.agentId) return ready.api
        return factory.create(ready.baseUrl, ready.apiKey, agentId)
    }
}
