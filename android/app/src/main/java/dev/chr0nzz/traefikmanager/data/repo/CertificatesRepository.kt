package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.failHttp
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.data.model.CertDeleteRequest
import dev.chr0nzz.traefikmanager.data.model.CertDeleteResponse
import dev.chr0nzz.traefikmanager.data.model.CertManageState
import dev.chr0nzz.traefikmanager.data.model.CertRef
import dev.chr0nzz.traefikmanager.data.model.CertUsage
import dev.chr0nzz.traefikmanager.data.model.CertsResponse
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import dev.chr0nzz.traefikmanager.R

@Singleton
class CertificatesRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val snapshots: SnapshotStore,
    private val navCounts: NavCountsStore,
) {
    suspend fun cached(): CertsResponse? {
        val ready = runCatching { apiProvider.ready() }.getOrNull() ?: return null
        if (ready.demo) return null
        return snapshots.read(
            SNAPSHOT,
            snapshots.keyFor(ready.baseUrl, ready.agentId),
            CertsResponse.serializer(),
        )
    }

    suspend fun server(): ApiState.Ready = apiProvider.ready()

    suspend fun load(on: ApiState.Ready? = null): CertsResponse {
        val ready = on ?: server()
        val response = ready.api.certs()
        navCounts.report(NavCountsStore.CERTIFICATES, response.certs.size, ready)
        if (!ready.demo) {
            snapshots.write(
                SNAPSHOT,
                snapshots.keyFor(ready.baseUrl, ready.agentId),
                response,
                CertsResponse.serializer(),
            )
        }
        return response
    }

    suspend fun manage(on: ApiState.Ready? = null): CertManageState {
        val ready = on ?: server()
        val response = ready.api.certManage(ready.agentId)
        return response.body()?.takeIf { response.isSuccessful }
            ?: CertManageState(reason = CertManageState.TOO_OLD)
    }

    suspend fun usage(exclude: List<String> = emptyList(), on: ApiState.Ready? = null): CertUsage? {
        val ready = on ?: server()
        val response = runCatching { ready.api.certUsage(ready.agentId, exclude.ifEmpty { null }) }.getOrNull()
            ?: return null
        return response.body()?.takeIf { response.isSuccessful }
    }

    suspend fun remove(certs: List<CertRef>, on: ApiState.Ready): CertDeleteResponse {
        val ready = apiProvider.stillOn(on)
        val response = try {
            ready.api.deleteCerts(CertDeleteRequest(server = ready.agentId.orEmpty(), certs = certs))
        } catch (exception: IOException) {
            fail(null, R.string.certs_error_lost_connection)
        }
        if (response.code() == 502 || response.code() == 504) {
            fail(null, R.string.certs_error_lost_connection)
        }
        response.body()?.let { return it }
        val parsed = runCatching {
            json.decodeFromString(CertDeleteResponse.serializer(), response.errorBody()?.string().orEmpty())
        }.getOrNull()
        return parsed ?: failHttp(null, R.string.certs_error_remove, response.code())
    }

    private val json = Json { ignoreUnknownKeys = true }

    private companion object {
        const val SNAPSHOT = "certs"
    }
}
