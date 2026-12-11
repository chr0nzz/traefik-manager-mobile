package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.api.ApiFactory
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteOverride
import dev.chr0nzz.traefikmanager.data.repo.LauncherCache
import dev.chr0nzz.traefikmanager.data.repo.LauncherRepository
import dev.chr0nzz.traefikmanager.data.repo.LauncherSnapshot
import dev.chr0nzz.traefikmanager.data.repo.NavCountsStore
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import dev.chr0nzz.traefikmanager.data.repo.RoutesSnapshot
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.store.AppLanguage
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyCredentialsMigration
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private object LauncherPlainCipher : CredentialCipher {
    override fun encrypt(plain: String): String = plain
    override fun decrypt(encoded: String): String = encoded
}

private object LauncherNoLegacyStore : LegacyStoreReader {
    override fun read(key: String): String? = null
    override fun hasAnyEntry(): Boolean = false
    override fun clear() = Unit
}

@RunWith(RobolectricTestRunner::class)
class LauncherCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val gate = CountDownLatch(1)
    private val routeCalls = AtomicInteger()
    private lateinit var dir: File

    private fun reply(body: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun dispatcher(app: String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            return when (request.path.orEmpty().substringBefore('?')) {
                "/api/routes" -> {
                    routeCalls.incrementAndGet()
                    gate.await(20, TimeUnit.SECONDS)
                    reply("""{"apps":[{"id":"routes.yml::$app","name":"$app","rule":"Host(`$app.example.com`)","enabled":true,"target":"http://10.0.0.5:80"}],"middlewares":[],"configErrors":[]}""")
                }
                "/api/dashboard/config" -> reply("""{"route_overrides":{"routes.yml::$app":{"display_name":"Live $app"}}}""")
                "/api/settings/ui" -> reply("""{"ok":true,"ui_prefs":{"dashPodDensity":"icons"}}""")
                else -> reply("{}")
            }
        }
    }

    @Before
    fun setUp() {
        dir = tempFolder.newFolder("snapshots")
        first.dispatcher = dispatcher("fresh")
        second.dispatcher = dispatcher("other")
        first.start()
        second.start()
    }

    @After
    fun tearDown() {
        gate.countDown()
        scope.cancel()
        runCatching { first.shutdown() }
        runCatching { second.shutdown() }
    }

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { tempFolder.newFile("$name.preferences_pb") }

    private class Wiring(
        val connections: ConnectionStore,
        val repository: LauncherRepository,
    )

    private suspend fun wiring(connect: suspend (ConnectionStore) -> Unit): Wiring {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connections = ConnectionStore(store("connection"), LauncherPlainCipher)
        val preferences = PreferencesStore(store("preferences"))
        connect(connections)
        val provider = ApiProvider(
            ApiFactory(OkHttpClient(), json, AppLanguage(context)),
            connections,
            preferences,
            LegacyCredentialsMigration(context, connections, preferences, LauncherNoLegacyStore, json),
            scope,
        )
        val snapshots = SnapshotStore({ dir }, json)
        val serverScope = ServerScope(provider, scope, snapshots)
        val routes = RoutesRepository(provider, snapshots, serverScope, NavCountsStore(serverScope))
        return Wiring(connections, LauncherRepository(provider, routes, snapshots, serverScope, scope))
    }

    private fun base(server: MockWebServer) = server.url("/").toString()

    private suspend fun seed(baseUrl: String, app: String) {
        val seeder = SnapshotStore({ dir }, json)
        seeder.claim(baseUrl)
        val key = seeder.keyFor(baseUrl, null)
        val route = Route(id = "routes.yml::$app", name = app, rule = "Host(`$app.example.com`)", enabled = false)
        seeder.write(
            RoutesRepository.SNAPSHOT,
            key,
            RoutesSnapshot(listOf(route), emptyList(), emptyList()),
            RoutesSnapshot.serializer(),
        )
        seeder.write(
            LauncherRepository.SNAPSHOT,
            key,
            LauncherCache(DashboardConfig(routeOverrides = mapOf(route.id to RouteOverride(displayName = "Cached $app"))), "icons"),
            LauncherCache.serializer(),
        )
    }

    private fun names(snapshot: LauncherSnapshot?): List<String> =
        snapshot?.groups.orEmpty().flatMap { group -> group.apps.map { it.name } }

    private fun cachedFiles(): List<String> = dir.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".json") }

    @Test
    fun `cached launcher shows before the network returns`() = runBlocking {
        seed(base(first), "cached")
        val wiring = wiring { it.save(base(first), "tm-key") }
        val shown = withTimeout(10_000) { wiring.repository.snapshot.first { it != null } }
        assertEquals(listOf("Cached cached"), names(shown))
        assertEquals("icons", shown?.density)
        assertFalse(shown!!.groups.first().apps.first().route.enabled)
        assertEquals(1, gate.count)
    }

    @Test
    fun `a refresh replaces the cached launcher and is saved`() = runBlocking {
        seed(base(first), "cached")
        val wiring = wiring { it.save(base(first), "tm-key") }
        withTimeout(10_000) { wiring.repository.snapshot.first { it != null } }
        gate.countDown()
        val refreshed = withTimeout(10_000) { wiring.repository.refresh() }
        assertEquals(listOf("Live fresh"), names(refreshed))
        assertEquals(listOf("Live fresh"), names(wiring.repository.snapshot.value))

        val reread = SnapshotStore({ dir }, json)
        reread.claim(base(first))
        val key = reread.keyFor(base(first), null)
        val cache = reread.read(LauncherRepository.SNAPSHOT, key, LauncherCache.serializer())
        assertEquals("Live fresh", cache?.config?.routeOverrides?.get("routes.yml::fresh")?.displayName)
        assertEquals("icons", cache?.density)
        val routes = reread.read(RoutesRepository.SNAPSHOT, key, RoutesSnapshot.serializer())
        assertEquals(listOf("fresh"), routes?.routes?.map { it.name })
    }

    @Test
    fun `another connection's launcher is never shown and is removed`() = runBlocking {
        seed(base(second), "other")
        val wiring = wiring { it.save(base(first), "tm-key") }
        withTimeout(10_000) { while (cachedFiles().isNotEmpty()) delay(10) }
        wiring.repository.restore()
        assertNull(wiring.repository.snapshot.value)
        assertTrue(cachedFiles().isEmpty())
    }

    @Test
    fun `switching connection drops the old launcher and its files`() = runBlocking {
        seed(base(first), "cached")
        val wiring = wiring { it.save(base(first), "tm-key") }
        withTimeout(10_000) { wiring.repository.snapshot.first { it != null } }
        wiring.connections.save(base(second), "tm-key")
        withTimeout(10_000) { wiring.repository.snapshot.first { it == null } }
        withTimeout(10_000) { while (cachedFiles().isNotEmpty()) delay(10) }
        wiring.repository.restore()
        assertFalse(names(wiring.repository.snapshot.value).contains("Cached cached"))
        assertTrue(cachedFiles().isEmpty())
    }

    @Test
    fun `an unclaimed store refuses reads and writes`() = runBlocking {
        seed(base(first), "cached")
        val unclaimed = SnapshotStore({ dir }, json)
        val key = unclaimed.keyFor(base(first), null)
        val started = System.currentTimeMillis()
        assertNull(unclaimed.read(LauncherRepository.SNAPSHOT, key, LauncherCache.serializer()))
        assertTrue(System.currentTimeMillis() - started >= 9_000)
    }

    @Test
    fun `disconnecting drops the launcher from memory and disk`() = runBlocking {
        seed(base(first), "cached")
        val wiring = wiring { it.save(base(first), "tm-key") }
        withTimeout(10_000) { wiring.repository.snapshot.first { it != null } }
        wiring.connections.clear()
        withTimeout(10_000) { wiring.repository.snapshot.first { it == null } }
        withTimeout(10_000) { while (cachedFiles().isNotEmpty()) delay(10) }
    }

    @Test
    fun `demo mode is never cached`() = runBlocking {
        val wiring = wiring { it.enterDemo() }
        val refreshed = withTimeout(20_000) { wiring.repository.refresh() }
        assertTrue(refreshed.groups.isNotEmpty())
        assertTrue(cachedFiles().isEmpty())
        assertEquals(0, routeCalls.get())
    }
}
