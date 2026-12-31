package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import kotlinx.serialization.Serializable
import dev.chr0nzz.traefikmanager.data.model.AddDecisionRequest
import dev.chr0nzz.traefikmanager.data.model.CrowdSecSnapshot
import dev.chr0nzz.traefikmanager.data.model.CsAlert
import dev.chr0nzz.traefikmanager.data.model.CsDecision
import dev.chr0nzz.traefikmanager.data.model.CsDecisionFeed
import dev.chr0nzz.traefikmanager.data.model.CsDecisionPage
import dev.chr0nzz.traefikmanager.data.model.CsDecisionQuery
import dev.chr0nzz.traefikmanager.data.model.CsDecisionsSummary
import dev.chr0nzz.traefikmanager.data.model.CsRead
import javax.inject.Inject
import javax.inject.Singleton
import dev.chr0nzz.traefikmanager.data.model.UiText

@Serializable
private data class StoredCrowdSec(
    val decisions: List<CsDecision> = emptyList(),
    val alerts: List<CsAlert> = emptyList(),
    val alertLimit: Int? = null,
    val alertsCapped: Boolean? = null,
    val counts: CsDecisionsSummary? = null,
    val version: String? = null,
)

private data class CachedRead(val snapshot: CrowdSecSnapshot, val loadedAt: Long)

@Singleton
class CrowdSecRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val snapshots: SnapshotStore,
    private val serverScope: ServerScope,
    private val navCounts: NavCountsStore,
) {

    private val cache = mutableMapOf<String, CachedRead>()

    private fun key(): String = serverScope.activeAgentId.value ?: HOST_KEY

    suspend fun server(): ApiState.Ready = apiProvider.ready()

    fun stillOn(server: ApiState.Ready): Boolean = runCatching { apiProvider.stillOn(server) }.isSuccess

    private fun key(on: ApiState.Ready): String = on.agentId ?: HOST_KEY

    fun cached(): CrowdSecSnapshot? = cache[key()]?.snapshot

    suspend fun restore(): CrowdSecSnapshot? {
        cache[key()]?.let { return it.snapshot }
        val ready = runCatching { apiProvider.ready() }.getOrNull() ?: return null
        if (ready.demo) return null
        val stored = snapshots.read(
            SNAPSHOT,
            snapshots.keyFor(ready.baseUrl, ready.agentId),
            StoredCrowdSec.serializer(),
        ) ?: return null
        val snapshot = CrowdSecSnapshot(
            decisions = CsRead.Loaded(stored.decisions),
            alerts = CsRead.Loaded(stored.alerts),
            alertLimit = stored.alertLimit,
            alertsCapped = stored.alertsCapped,
            counts = stored.counts,
            version = stored.version?.takeIf { stored.counts != null },
        )
        if (cache[key()] == null) cache[key()] = CachedRead(snapshot, 0L)
        return snapshot
    }

    fun cachedAge(): Long? = cache[key()]?.let { System.currentTimeMillis() - it.loadedAt }

    fun forget() = cache.clear()

    suspend fun load(full: Boolean, on: ApiState.Ready): CrowdSecSnapshot {
        val previous = cache[key(on)]?.snapshot
        val snapshot = CrowdSecReader.read(on.api, full, previous)
        if (previous != null && snapshot === previous) {
            cache[key(on)] = CachedRead(snapshot, System.currentTimeMillis())
            snapshot.alerts.valueOrNull()?.let { navCounts.report(NavCountsStore.CROWDSEC, it.size, on) }
            return snapshot
        }
        if (snapshot.decisions.ok || snapshot.alerts.ok) {
            cache[key(on)] = CachedRead(snapshot, System.currentTimeMillis())
            if (!on.demo) {
                val complete = snapshot.decisions.ok && snapshot.alerts.ok
                snapshots.write(
                    SNAPSHOT,
                    snapshots.keyFor(on.baseUrl, on.agentId),
                    StoredCrowdSec(
                        decisions = snapshot.decisionList,
                        alerts = snapshot.alertList,
                        alertLimit = snapshot.alertLimit,
                        alertsCapped = snapshot.alertsCapped,
                        counts = snapshot.counts,
                        version = snapshot.version?.takeIf { complete },
                    ),
                    StoredCrowdSec.serializer(),
                )
            }
        }
        snapshot.alerts.valueOrNull()?.let { navCounts.report(NavCountsStore.CROWDSEC, it.size, on) }
        return snapshot
    }

    suspend fun searchDecisions(query: CsDecisionQuery, page: Int): CsRead<CsDecisionPage> =
        runCatching { CrowdSecReader.search(apiProvider.api(), query, page, CsDecisionFeed.PER) }
            .getOrElse { CsRead.Failed(UiText.failure(it, R.string.crowdsec_error_decisions), null) }

    suspend fun addDecision(request: AddDecisionRequest, on: ApiState.Ready) {
        val response = apiProvider.stillOn(on).api.crowdSecAddDecision(request)
        if (!response.isSuccessful) fail(CrowdSecReader.errorMessage(response), R.string.crowdsec_error_add)
        cache.remove(key(on))
    }

    suspend fun deleteDecision(id: Long, on: ApiState.Ready) {
        val response = apiProvider.stillOn(on).api.crowdSecDeleteDecision(id)
        if (!response.isSuccessful) fail(CrowdSecReader.errorMessage(response), R.string.crowdsec_error_delete)
        cache.remove(key(on))
    }

    private companion object {
        const val HOST_KEY = "__host__"
        const val SNAPSHOT = "crowdsec"
    }
}
