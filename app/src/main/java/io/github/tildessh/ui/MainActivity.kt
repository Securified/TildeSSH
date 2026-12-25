package io.github.tildessh.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.tildessh.AppIntents
import io.github.tildessh.appContainer
import io.github.tildessh.ui.theme.TildeTheme
import io.github.tildessh.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    /** Set when opened from the session notification. TildeRoot shows the terminal once unlocked. */
    val showTerminalRequest = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = appContainer
        showTerminalRequest.value = savedInstanceState?.getBoolean(SHOW_TERMINAL_STATE) == true
        // Hides terminal output and host details from accessibility services that aren't assistive tools.
        window.decorView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        // A recreated activity has already handled its intent.
        if (savedInstanceState == null) handle(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                container.currentSettings.filterNotNull()
                    .map { ScreenPrivacy(blockCapture = it.blockScreenshots, hideRecents = it.blockScreenshots || it.appLock) }
                    .distinctUntilChanged()
                    .collect(::applyScreenPrivacy)
            }
        }

        setContent {
            val settings = container.currentSettings.collectAsStateWithLifecycle().value ?: return@setContent
            TildeTheme(settings.theme, settings.dynamicColor, settings.pureBlack) {
                // Bar icons follow the app's theme, which can differ from the system's.
                val dark = MaterialTheme.colorScheme.isDark()
                LaunchedEffect(dark) {
                    val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                    enableEdgeToEdge(style, style)
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    TildeRoot(this, settings)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(SHOW_TERMINAL_STATE, showTerminalRequest.value)
        super.onSaveInstanceState(outState)
    }

    private fun handle(intent: Intent) {
        if (!intent.getBooleanExtra(AppIntents.EXTRA_SHOW_TERMINAL, false)) return
        intent.removeExtra(AppIntents.EXTRA_SHOW_TERMINAL)
        showTerminalRequest.value = true
    }

    private data class ScreenPrivacy(val blockCapture: Boolean, val hideRecents: Boolean)

    private companion object {
        const val SHOW_TERMINAL_STATE = "show_terminal_request"
    }

    /** App lock also hides the Recents thumbnail, which is taken before the lock engages. */
    private fun applyScreenPrivacy(privacy: ScreenPrivacy) {
        if (privacy.blockCapture) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        setRecentsScreenshotEnabled(!privacy.hideRecents)
    }
}
