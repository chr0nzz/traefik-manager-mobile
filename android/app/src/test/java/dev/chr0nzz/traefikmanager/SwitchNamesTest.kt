package dev.chr0nzz.traefikmanager

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dev.chr0nzz.traefikmanager.data.store.ConnectionStore
import dev.chr0nzz.traefikmanager.data.store.CredentialCipher
import dev.chr0nzz.traefikmanager.data.store.LegacyStoreReader
import dev.chr0nzz.traefikmanager.data.store.PreferencesStore
import dev.chr0nzz.traefikmanager.data.store.SnapshotStore
import dev.chr0nzz.traefikmanager.di.AppModule
import dev.chr0nzz.traefikmanager.ui.settings.AgentConfigScreen
import dev.chr0nzz.traefikmanager.ui.settings.AppearanceScreen
import dev.chr0nzz.traefikmanager.ui.settings.ChannelDraft
import dev.chr0nzz.traefikmanager.ui.settings.ChannelEditorSheet
import dev.chr0nzz.traefikmanager.ui.settings.FormToggle
import dev.chr0nzz.traefikmanager.ui.settings.NotificationsScreen
import dev.chr0nzz.traefikmanager.ui.settings.TestState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp")
class SwitchNamesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val parts = mutableMapOf<Class<*>, Any>()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val cipher = object : CredentialCipher {
            override fun encrypt(plain: String): String = plain
            override fun decrypt(encoded: String): String = encoded
        }
        val legacy = object : LegacyStoreReader {
            override fun read(key: String): String? = null
            override fun hasAnyEntry(): Boolean = false
            override fun clear() = Unit
        }
        val json = AppModule.provideJson()
        val snapshots = folder.newFolder()
        val connections = ConnectionStore(store("connection"), cipher)
        parts[Context::class.java] = ApplicationProvider.getApplicationContext<Context>()
        parts[CoroutineScope::class.java] = scope
        parts[OkHttpClient::class.java] = OkHttpClient()
        parts[Json::class.java] = json
        parts[LegacyStoreReader::class.java] = legacy
        parts[ConnectionStore::class.java] = connections
        parts[PreferencesStore::class.java] = PreferencesStore(store("preferences"))
        parts[SnapshotStore::class.java] = SnapshotStore({ snapshots }, json)
        runBlocking { connections.enterDemo() }
    }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun store(name: String) = File(folder.newFolder(), "$name.preferences_pb").let { PreferenceDataStoreFactory.create { it } }

    private fun make(type: Class<*>): Any = parts[type] ?: type.constructors.first().let { made ->
        made.newInstance(*made.parameterTypes.map(::make).toTypedArray()).also { parts[type] = it }
    }

    private inline fun <reified T : Any> make(): T = make(T::class.java) as T

    private fun words(id: Int, vararg args: Any): String = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    private fun ScreenHost.named(name: String): ShownSwitch {
        await("a switch named $name") { switches().any { it.name.startsWith(name) } }
        assertEquals("one toggle for each switch", switches().size, toggles())
        switches().forEach { assertTrue("$it", it.name.isNotBlank() && it.height >= 48f) }
        return switches().single { it.name.startsWith(name) }
    }

    private fun ScreenHost.flips(title: String) {
        val before = named(title).on
        tap(title)
        await("$title is switched") { named(title).on != before }
        settle()
        assertEquals(!before, named(title).on)
    }

    private fun appearance(biometric: Boolean) =
        ScreenHost { AppearanceScreen(onClose = {}, biometricAvailable = biometric, viewModel = make()) }

    @Test
    fun `the switches of Appearance are their rows`() {
        val screen = appearance(biometric = true)
        assertTrue(words(R.string.appearance_hide_nav_body) in screen.named(words(R.string.appearance_hide_nav)).name)
        screen.flips(words(R.string.appearance_hide_nav))
        assertTrue(screen.named(words(R.string.appearance_lock)).enabled)
        assertEquals(3, screen.switches().size)
    }

    @Test
    fun `a row that is off limits stays disabled`() {
        val screen = appearance(biometric = false)
        val lock = screen.named(words(R.string.appearance_lock))
        assertEquals(false to false, lock.enabled to lock.on)
        assertEquals(false, screen.canTap(words(R.string.appearance_lock)))
    }

    @Test
    fun `the switches of Notifications have a name and a channel keeps its buttons`() {
        val screen = ScreenHost {
            NotificationsScreen(onClose = {}, viewModel = make(), channelsViewModel = make(), pushViewModel = make())
        }
        assertEquals(false, screen.named(words(R.string.push_title)).enabled)
        screen.flips(words(R.string.route_checks_title))
        val channel = screen.switches().first { shown ->
            screen.shows(words(R.string.common_edit_named, shown.name))
        }
        assertTrue(screen.canTap(words(R.string.channels_test_named, channel.name)))
        assertTrue(screen.canTap(words(R.string.common_remove_named, channel.name)))
    }

    @Test
    fun `the switches of the channel editor are their rows`() {
        var draft by mutableStateOf(ChannelDraft(kind = "gotify"))
        var changes = 0
        val screen = ScreenHost {
            ChannelEditorSheet(draft, false, TestState.Idle, null, { draft = it; changes++ }, {}, {}, {})
        }
        screen.flips(words(R.string.common_enabled))
        assertEquals(1, changes)
    }

    @Test
    fun `the switches of an agent are their rows`() {
        parts[SavedStateHandle::class.java] = SavedStateHandle(mapOf("agentId" to "demo-agent-1"))
        val screen = ScreenHost { AgentConfigScreen(onClose = {}, viewModel = make()) }
        screen.flips(words(R.string.agent_skip_tls_verification))
        assertTrue(screen.switches().size > 3)
    }

    @Test
    fun `a switch of the static config is its row`() {
        var on by mutableStateOf(false)
        var changes = 0
        val screen = ScreenHost { FormToggle("Debug", on, { on = it; changes++ }, subtitle = "More logs") }
        assertEquals("Debug, More logs", screen.named("Debug").name)
        screen.flips("Debug")
        screen.tap("More logs")
        assertEquals(false to 2, on to changes)
    }

    @Test
    fun `no switch stands beside its text without a name`() {
        val bare = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            Regex("""(?<![\w.])Switch\(""").findAll(text).mapNotNull { found ->
                var depth = 0
                val end = (found.range.last until text.length).first { at ->
                    when (text[at]) {
                        '(' -> depth++
                        ')' -> depth--
                    }
                    depth == 0
                }
                val call = text.substring(found.range.first, end)
                if ("onCheckedChange = null" in call || "contentDescription = " in call) null else "${file.name}: $call"
            }
        }.toList()
        assertEquals(emptyList<String>(), bare)
    }
}
