package com.adk.audio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.localized
import com.adk.audio.ui.*
import com.adk.audio.ui.theme.ADKAudioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Rendering and resources only; never changes saved themes, profiles or playback. */
class DiagramThemeTest {
    @get:Rule val ui = createComposeRule()

    @Test fun listeningMapKeepsMarkerColorsAndAllowsALightBackground() {
        var dark by mutableStateOf(true)
        var markerColors = emptyList<Int>()
        val room = RoomSpec(speakers = SpeakerSetup(Layout.S714, true))
        ui.setContent {
            ADKAudioTheme(dark) {
                val palette = com.adk.audio.ui.theme.LocalDiagramColors.current
                markerColors = listOf(palette.primary.toArgb(), palette.tertiary.toArgb())
                Box(Modifier.width(300.dp).background(MaterialTheme.colorScheme.background).testTag("diagram")) {
                    SpeakerMap(room, Speaker.FL, {}, {}, save = { _, _, _ -> })
                }
            }
        }
        repeat(2) {
            val image = ui.onNodeWithTag("diagram").captureToImage().asAndroidBitmap()
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            val colors = pixels.toSet()
            markerColors.forEach { color -> assertTrue("Marker color changed with dark=$dark", color in colors) }
            if (!dark) {
                val background = image.getPixel((image.width * .13f).toInt(), (image.height * .17f).toInt())
                assertTrue("Light diagram background became dark", android.graphics.Color.red(background) > 180 &&
                    android.graphics.Color.green(background) > 180 && android.graphics.Color.blue(background) > 180)
            }
            ui.runOnIdle { dark = false }
        }
    }

    @Test fun eqCurveUsesTheFullSliderColorsInBothThemes() {
        var dark by mutableStateOf(true)
        val values = listOf(-1500, -750, 0, 750, 1500)
        ui.setContent {
            ADKAudioTheme(dark) {
                Box(Modifier.width(300.dp).testTag("curve")) { MiniCurve(-15f, 15f) { values } }
            }
        }
        repeat(2) {
            val image = ui.onNodeWithTag("curve").captureToImage().asAndroidBitmap()
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            val colors = pixels.toSet()
            values.forEach { gain -> assertTrue("Missing full curve color at $gain, dark=$dark", bandColor(gain / 100f).toArgb() in colors) }
            ui.runOnIdle { dark = false }
        }
    }

    @Test fun chineseSettingsAndReleaseNotesAreAvailable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.localized(Language.ZH)
        assertEquals("设置", context.getString(R.string.settings))
        assertEquals("更新", context.getString(R.string.updates))
        assertTrue(context.getString(R.string.release_notes_013).contains("简体中文"))
        assertTrue(context.getString(R.string.update_download_progress, 25, "1 MB", "4 MB").contains("25%"))
    }
}
