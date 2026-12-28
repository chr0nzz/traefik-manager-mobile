package dev.chr0nzz.traefikmanager

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.chr0nzz.traefikmanager.data.repo.AccentRepository
import dev.chr0nzz.traefikmanager.data.store.ThemeMode
import dev.chr0nzz.traefikmanager.ui.nav.RootViewModel
import dev.chr0nzz.traefikmanager.ui.nav.AppLockGate
import dev.chr0nzz.traefikmanager.ui.nav.TmApp
import dev.chr0nzz.traefikmanager.ui.theme.TmTheme
import dev.chr0nzz.traefikmanager.widget.OpenAppAction
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var accentRepository: AccentRepository

    private val widgetTarget = mutableStateOf<Pair<String, String?>?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetTarget.value = readWidgetTarget(intent)
    }

    private fun readWidgetTarget(intent: android.content.Intent?): Pair<String, String?>? {
        val destination = intent?.getStringExtra(OpenAppAction.EXTRA_DESTINATION) ?: return null
        return destination to intent.getStringExtra(OpenAppAction.EXTRA_SERVER_ID)
    }

    override fun onStart() {
        super.onStart()
        accentRepository.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val splashEnd = SystemClock.uptimeMillis() + SPLASH_LIMIT_MS
        splash.setKeepOnScreenCondition {
            !accentRepository.state.value.known && SystemClock.uptimeMillis() < splashEnd
        }
        enableEdgeToEdge()
        widgetTarget.value = readWidgetTarget(intent)
        setContent {
            val viewModel: RootViewModel = hiltViewModel()
            val preferences by viewModel.preferences.collectAsState(initial = RootViewModel.DefaultPreferences)
            val accent by accentRepository.state.collectAsStateWithLifecycle()
            val apiState by viewModel.apiState.collectAsStateWithLifecycle()
            val darkTheme = when (preferences.themeMode) {
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
                ThemeMode.System -> isSystemInDarkTheme()
            }
            TmTheme(darkTheme = darkTheme, dynamicColor = preferences.dynamicColor, serverAccent = accent.accent) {
                AppLockGate(enabled = preferences.appLock) {
                    val target by widgetTarget
                    TmApp(
                        apiState = apiState,
                        migrationNotice = preferences.migrationNotice,
                        onNoticeShown = viewModel::onMigrationNoticeShown,
                        widgetDestination = target?.first,
                        widgetServerId = target?.second,
                        onWidgetTargetHandled = { widgetTarget.value = null },
                    )
                }
            }
        }
    }

    private companion object {
        const val SPLASH_LIMIT_MS = 1_500L
    }
}
