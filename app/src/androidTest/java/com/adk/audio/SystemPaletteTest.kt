package com.adk.audio

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.adk.audio.ui.Pill
import com.adk.audio.ui.Toggle
import com.adk.audio.ui.theme.ADKAudioTheme
import com.adk.audio.ui.theme.Snow
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/** Uses the device palette without changing wallpaper, display mode or volume. */
class SystemPaletteTest {
    @get:Rule val compose = createComposeRule()
    @Test fun lightControlsUseSystemPalette() = checkPalette(false)
    @Test fun darkControlsUseSystemPalette() = checkPalette(true)

    private fun checkPalette(dark: Boolean) {
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        lateinit var actual: ColorScheme
        lateinit var expected: ColorScheme
        var density = 1f
        val checked = mutableStateOf(true)
        compose.setContent {
            val context = LocalContext.current
            if (Build.VERSION.SDK_INT >= 31) {
                expected = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else error("Dynamic colors require API 31")
            density = LocalDensity.current.density
            ADKAudioTheme(dark) {
                actual = MaterialTheme.colorScheme
                Surface {
                    Column(Modifier.fillMaxWidth()) {
                        Pill("Accent", Modifier.fillMaxWidth().testTag("accent"), accent = true) {}
                        Box(Modifier.fillMaxWidth().testTag("toggle")) {
                            Toggle("Toggle", checked.value) { checked.value = it }
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(expected.primary, actual.primary)
            assertEquals(expected.onPrimary, actual.onPrimary)
            assertEquals(expected.primaryContainer, actual.primaryContainer)
            assertEquals(if (dark) Color.Black else Snow, actual.background)
        }
        fun sameColor(expected: Color, actual: Color) {
            assertEquals(expected.red, actual.red, .015f)
            assertEquals(expected.green, actual.green, .015f)
            assertEquals(expected.blue, actual.blue, .015f)
        }
        val button = compose.onNodeWithTag("accent").captureToImage().toPixelMap()
        sameColor(expected.primary, button[(6*density).roundToInt(), button.height/2])
        val toggle = compose.onNodeWithTag("toggle").captureToImage().toPixelMap()
        sameColor(expected.primary, toggle[toggle.width-(38*density).roundToInt(), toggle.height/2])
        sameColor(expected.onPrimary, toggle[toggle.width-(14*density).roundToInt(), toggle.height/2])
        compose.onNode(isToggleable()).performClick()
        compose.runOnIdle { assertFalse(checked.value) }
    }
}
