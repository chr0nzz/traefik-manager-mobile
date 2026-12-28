package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.BackupEntry
import dev.chr0nzz.traefikmanager.data.model.BackupKind
import dev.chr0nzz.traefikmanager.data.model.CreateBackupResponse
import dev.chr0nzz.traefikmanager.data.model.GitCommit
import dev.chr0nzz.traefikmanager.data.model.GitDiff
import dev.chr0nzz.traefikmanager.data.model.GitPushRequest
import dev.chr0nzz.traefikmanager.data.model.GitStatus
import dev.chr0nzz.traefikmanager.data.model.RestoreResponse
import javax.inject.Inject
import javax.inject.Singleton

data class BackupsSnapshot(
    val entries: List<BackupEntry> = emptyList(),
    val staticConfigured: Boolean? = null,
    val kindKnown: Boolean = true,
)

@Singleton
class BackupsRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val serversRepository: ServersRepository,
    private val routesRepository: RoutesRepository,
) {

    suspend fun server(): ApiState.Ready = apiProvider.ready()

    suspend fun list(on: ApiState.Ready): BackupsSnapshot {
        val api = on.api
        val agentId = on.agentId ?: return BackupsSnapshot(
            entries = api.hubBackups().map {
                BackupEntry(it.name, it.size, it.modified, kindOf(it.kind))
            },
        )
        check(agentId.isNotEmpty())
        val response = api.agentBackups()
        val rows = response.backups.orEmpty()
        return BackupsSnapshot(
            entries = rows.map { BackupEntry(it.name, it.size, it.date, kindOf(it.kind)) },
            staticConfigured = response.staticConfigured,
            kindKnown = rows.isEmpty() || rows.any { it.kind.isNotEmpty() },
        )
    }

    suspend fun create(on: ApiState.Ready): CreateBackupResponse = apiProvider.stillOn(on).api.createBackup()

    suspend fun createStatic(on: ApiState.Ready): CreateBackupResponse {
        val server = apiProvider.stillOn(on)
        if (server.agentId != null) fail(null, R.string.backups_agent_static_included)
        return server.api.createStaticBackup()
    }

    suspend fun delete(name: String, on: ApiState.Ready) {
        val response = apiProvider.stillOn(on).api.deleteBackup(name)
        if (!response.worked) fail(response.error ?: response.message, R.string.backups_error_delete)
    }

    suspend fun restore(name: String, on: ApiState.Ready): RestoreResponse {
        val response = apiProvider.stillOn(on).api.restoreBackup(name)
        if (!response.worked) fail(response.error, R.string.backups_error_restore)
        routesRepository.notifyChangedExternally()
        return response
    }

    suspend fun restartTraefik(on: ApiState.Ready) {
        val response = apiProvider.stillOn(on).api.restartTraefik()
        if (!response.ok) fail(response.error, R.string.error_could_not_restart_traefik)
    }

    private suspend fun gitTarget(on: ApiState.Ready): String? {
        val agentId = on.agentId ?: return null
        val hostBacked = runCatching { serversRepository.config(agentId)?.gitHostBackup }.getOrNull() ?: false
        return if (hostBacked) agentId else null
    }

    suspend fun gitStatus(on: ApiState.Ready): GitStatus = on.api.gitStatus(gitTarget(on))

    suspend fun gitCommits(on: ApiState.Ready): List<GitCommit> = on.api.gitCommits(gitTarget(on))

    suspend fun gitDiff(sha: String, on: ApiState.Ready): GitDiff = on.api.gitDiff(sha, gitTarget(on))

    suspend fun gitPush(message: String, on: ApiState.Ready) {
        val target = gitTarget(apiProvider.stillOn(on))
        val response = apiProvider.stillOn(on).api.gitPush(GitPushRequest(message.trim()), target)
        if (!response.ok) fail(response.error ?: response.message, R.string.backups_git_error_push)
    }

    suspend fun gitRestore(sha: String, on: ApiState.Ready) {
        val target = gitTarget(apiProvider.stillOn(on))
        val response = apiProvider.stillOn(on).api.gitRestore(sha, target)
        if (!response.ok) fail(response.error ?: response.message, R.string.backups_git_error_restore)
        routesRepository.notifyChangedExternally()
    }

    private fun kindOf(raw: String) = when (raw.lowercase()) {
        "static" -> BackupKind.Static
        "certs" -> BackupKind.Certs
        else -> BackupKind.Routes
    }
}
