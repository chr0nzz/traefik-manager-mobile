package dev.chr0nzz.traefikmanager.data.store

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

@Singleton
class SnapshotStore(
    private val root: () -> File,
    private val json: Json,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        json: Json,
    ) : this({ File(context.filesDir, DIR) }, json)

    private val dir: File by lazy { root().apply { mkdirs() } }

    private val lock = Mutex()

    @Volatile
    private var owner: Owner = Owner.Unknown

    private val claimed = CompletableDeferred<Unit>()

    private suspend fun awaitClaim() {
        withTimeoutOrNull(CLAIM_WAIT_MS) { claimed.await() }
    }

    private sealed interface Owner {
        data object Unknown : Owner
        data object Nobody : Owner
        data class Connection(val baseUrl: String) : Owner
    }

    suspend fun <T> read(name: String, server: String, serializer: KSerializer<T>): T? =
        withContext(Dispatchers.IO) {
            awaitClaim()
            if (!allowed(server)) return@withContext null
            val file = fileFor(name, server)
            if (!file.exists()) return@withContext null
            if (System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS) {
                file.delete()
                return@withContext null
            }
            runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
                file.delete()
                null
            }
        }

    suspend fun <T> write(name: String, server: String, value: T, serializer: KSerializer<T>) {
        withContext(Dispatchers.IO) {
            awaitClaim()
            lock.withLock {
                if (!allowed(server)) return@withLock
                runCatching {
                    val payload = json.encodeToString(serializer, value)
                    if (payload.length > MAX_BYTES) return@runCatching
                    val file = fileFor(name, server)
                    val tmp = File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(payload)
                    if (!tmp.renameTo(file)) {
                        file.writeText(payload)
                        tmp.delete()
                    }
                }
            }
        }
    }

    suspend fun keyFor(baseUrl: String, agentId: String?): String =
        baseUrl + "|" + agentId.orEmpty()

    suspend fun forget(name: String, server: String) {
        withContext(Dispatchers.IO) { runCatching { fileFor(name, server).delete() } }
    }

    suspend fun claim(baseUrl: String?) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val marker = File(dir, OWNER_FILE)
                val wanted = FORMAT + baseUrl?.let { slug(it) }.orEmpty()
                val stored = runCatching { marker.readText() }.getOrNull()
                if (stored != wanted) {
                    dir.listFiles()?.forEach { if (it.name != OWNER_FILE) it.deleteRecursively() }
                    runCatching { marker.writeText(wanted) }
                }
                owner = if (baseUrl == null) Owner.Nobody else Owner.Connection(baseUrl)
                claimed.complete(Unit)
            }
        }
    }

    private fun allowed(server: String): Boolean = when (val current = owner) {
        Owner.Unknown, Owner.Nobody -> false
        is Owner.Connection -> server.startsWith(current.baseUrl + "|")
    }

    private fun fileFor(name: String, server: String) = File(dir, "$name-${slug(server)}.json")

    companion object {
        const val DIR = "snapshots"
        private const val OWNER_FILE = "owner"
        private const val FORMAT = "v2:"
        private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_BYTES = 2 * 1024 * 1024
        private const val CLAIM_WAIT_MS = 10_000L

        fun slug(server: String): String {
            val cleaned = server.ifBlank { "host" }
            return cleaned.hashCode().toUInt().toString(16)
        }
    }
}
