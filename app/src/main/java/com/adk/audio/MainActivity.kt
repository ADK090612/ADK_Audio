package com.adk.audio

import android.view.ContextThemeWrapper
import android.media.audiofx.AudioEffect
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.*
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.data.*
import com.adk.audio.ui.Dashboard
import com.adk.audio.ui.theme.ADKAudioTheme

class MainActivity : ComponentActivity() {
    private val vm by viewModels<AudioViewModel>()
    private var foreground by mutableStateOf(false)
    private val panel get() = intent.action == AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm.runtime.registrations.open(intent.getStringExtra(com.adk.audio.platform.DeviceRegistrations.EXTRA_DEVICE))
        // Keep the system starting window until local settings can render the first screen.
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (vm.runtime.settings.value == null) return false
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            val settings by vm.runtime.settings.collectAsStateWithLifecycle()
            val s = settings ?: return@setContent
            val dark = when (s.theme) {
                Theme.SYSTEM -> isSystemInDarkTheme()
                Theme.LIGHT -> false
                Theme.DARK -> true
            }
            val config = LocalConfiguration.current
            val context = remember(config, s.language) {
                ContextThemeWrapper(this, R.style.Theme_ADKAudio).apply {
                    applyOverrideConfiguration(android.content.res.Configuration().apply {
                        setLocale(config.preferredLocale(s.language))
                    })
                }
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CompositionLocalProvider(
                androidx.activity.compose.LocalActivityResultRegistryOwner provides this,
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides this,
                LocalConfiguration provides context.resources.configuration,
                LocalContext provides context) {
                ADKAudioTheme(dark) {
                    Dashboard(vm, s, foreground) { enabled ->
                        vm.change { it.copy(enabled = enabled) }
                    }
                }
            }
        }
    }
    override fun onStart() {
        super.onStart()
        foreground = true
        vm.visible(true)
        if (panel) {
            val id = runCatching { intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1) }.getOrDefault(-1)
            callingPackage?.let { vm.runtime.audio.panel(id, it) }
            setResult(RESULT_OK)
        }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.runtime.registrations.open(intent.getStringExtra(com.adk.audio.platform.DeviceRegistrations.EXTRA_DEVICE))
    }
    override fun onStop() {
        foreground = false
        vm.visible(false)
        super.onStop()
    }
}
