package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.di.AppModule
import java.io.File
import java.net.URLDecoder
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.RecordedRequest
import org.junit.rules.TemporaryFolder

private object WiringCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object WiringNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

class ServerWiring(folder: TemporaryFolder, scope: CoroutineScope) {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = folder.newFolder()
    private val stores = folder.newFolder()
    val json = AppModule.provideJson()
    val connections = ConnectionStore(store("connection"), WiringCipher)
    val preferences = PreferencesStore(store("preferences"))
    val snapshots = SnapshotStore({ dir }, json)
    val provider by lazy {
        ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, WiringNoLegacyStore, json),
            scope,
        )
    }
    val serverScope by lazy { ServerScope(provider, scope, snapshots) }
    val routes by lazy { RoutesRepository(provider, snapshots, serverScope, NavCountsStore(serverScope)) }

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { File(stores, "$name.preferences_pb") }
}

fun RecordedRequest.formFields(): Map<String, String> = body.readUtf8()
    .split('&')
    .filter { it.isNotEmpty() }
    .associate { pair ->
        val (key, value) = pair.split('=', limit = 2)
        URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
    }
