package com.adk.audio

import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.platform.*
import com.adk.audio.ui.*
import com.adk.audio.ui.theme.ADKAudioTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** No playback, output switches, permission grants or changes to user settings. */
class RequestedFeaturesTest {
    @get:Rule val ui = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp

    @Test fun settingsDeviceButtonAndUpdateScreen() {
        val vm = AudioViewModel(app)
        val context = app.localized(Language.KO)
        var destination: Page? = null
        ui.setContent {
            val activity = LocalContext.current as androidx.activity.ComponentActivity
            CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides context.resources.configuration,
                androidx.activity.compose.LocalActivityResultRegistryOwner provides activity,
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides activity,
                LocalUpdateBackdropY provides 650f) {
                ADKAudioTheme(true) {
                    val eq = EqualizerState()
                    val lights = remember { Lights(false, false, mutableStateOf(Light())) {} }
                    val screen = Screen(vm, Settings(), eq, Routes(), listOf(baseProfile), baseProfile, eq, lights, {}) {
                        destination = it
                    }
                    androidx.compose.foundation.layout.Column { SettingsPage(screen, false) }
                }
            }
        }
        ui.onNodeWithText(context.getString(R.string.device_settings)).performClick()
        ui.runOnIdle { assertEquals(Page.DEVICES, destination) }
        ui.onNodeWithText(context.getString(R.string.updates)).performClick()
        ui.onNodeWithText(BuildConfig.BUILD_NUMBER).assertDoesNotExist()
        ui.onNodeWithText(context.getString(R.string.update_settings)).assertDoesNotExist()
        ui.onNodeWithText(context.getString(R.string.release_notes)).assertDoesNotExist()
        ui.onNodeWithText(context.getString(R.string.check_updates)).assertExists()
        ui.onNodeWithText(context.getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME).assertExists()
        val versionBounds = ui.onNodeWithText(context.getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME).fetchSemanticsNode().boundsInRoot
        val buttonBounds = ui.onNodeWithText(context.getString(R.string.check_updates)).fetchSemanticsNode().boundsInRoot
        assertEquals(650f, versionBounds.center.y, 1.5f)
        assertTrue(buttonBounds.top > versionBounds.bottom + 24f)
        ui.onNodeWithText(context.getString(R.string.check_updates)).performClick()
        ui.waitUntil(45000) { !app.runtime.updates.state.value.busy }
        ui.onNodeWithText(context.getString(R.string.update_current)).assertExists()
        ui.onAllNodes(isDialog()).assertCountEquals(0)
        ui.onNodeWithText(context.getString(R.string.app_info)).performClick()
        ui.onNodeWithText(BuildConfig.BUILD_NUMBER).assertExists()
        val buildLayout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        ui.onNodeWithText(BuildConfig.BUILD_NUMBER).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
            it(buildLayout)
        }
        assertEquals(1, buildLayout.single().lineCount)
        assertFalse(buildLayout.single().hasVisualOverflow)
        ui.onNodeWithText(context.getString(R.string.release_notes)).assertExists()
        ui.onNodeWithText(context.getString(R.string.release_notes)).performClick()
        ui.waitForIdle()
        ui.waitUntil(5000) {
            ui.onAllNodesWithText(context.getString(R.string.release_notes_012)).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText(context.getString(R.string.release_notes_012)).assertExists()
    }

    @Test fun primaryAccentMatchesBetweenThemes() {
        var dark: androidx.compose.ui.graphics.Color? = null
        var light: androidx.compose.ui.graphics.Color? = null
        ui.setContent {
            ADKAudioTheme(true) { dark = MaterialTheme.colorScheme.primary }
            ADKAudioTheme(false) { light = MaterialTheme.colorScheme.primary }
        }
        ui.runOnIdle { assertNotNull(light); assertEquals(light, dark) }
    }

    @Test fun loaderUsesNativeDeviceThemeInLightAndDark() {
        ui.runOnIdle {
            listOf(false, true).forEach { dark ->
                val loader = deviceProgressBar(app, dark)
                val style = android.util.TypedValue()
                assertTrue(loader.context.theme.resolveAttribute(android.R.attr.progressBarStyleSmall, style, true))
                assertTrue(style.resourceId != 0)
                assertTrue(loader.isIndeterminate)
                assertNotNull(loader.indeterminateDrawable)
                assertEquals(android.widget.ProgressBar::class.java, loader.javaClass)
                android.util.Log.i("ADK-native-loader", loader.context.resources.getResourceName(style.resourceId))
            }
        }
    }

    @Test fun widgetInflatesAndReusesRoomAndVenueArt() {
        val context = app.localized(Language.KO)
        ui.runOnIdle {
            val root = RemoteViews(app.packageName, R.layout.adk_widget).apply(context, FrameLayout(context))
            listOf(R.id.widget_device, R.id.widget_next, R.id.widget_room, R.id.widget_room_icon,
                R.id.widget_speakers, R.id.widget_background).forEach { assertNotNull(root.findViewById<android.view.View>(it)) }
            val p = baseProfile.copy(customRoom = true)
            fun pixels(bitmap: android.graphics.Bitmap): IntArray = IntArray(bitmap.width * bitmap.height).also {
                bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
            val room = pixels(widgetRoomIcon(p))
            val wider = pixels(widgetRoomIcon(p.copy(room = p.room.copy(width = 120))))
            assertFalse(room.contentEquals(wider))
            val vienna = pixels(widgetRoomIcon(baseProfile.copy(venueId = "vienna")))
            val boston = pixels(widgetRoomIcon(baseProfile.copy(venueId = "boston")))
            assertFalse(vienna.contentEquals(boston))
            val quiet = pixels(widgetBackdrop(Light()))
            val active = pixels(widgetBackdrop(Light(red = .7f, green = .4f, blue = .6f, level = .8f)))
            assertFalse(quiet.contentEquals(active))
        }
    }

    @Test fun widgetShowsMatchingSavedEqName() {
        val preset = EqPreset.capture("Widget EQ", baseProfile, null)
        assertEquals("Widget EQ", widgetEqName(baseProfile, null, listOf(preset)))
        val changed = baseProfile.copy(levels = preset.levels.with(GraphicBands.centers.first(), 300))
        assertNull(widgetEqName(changed, null, listOf(preset)))
        val history = EqHistory(EqScope("route", baseProfile.id, null), EqFrame(changed, null), preset)
        assertEquals("Widget EQ" to true, widgetSavedEq(history, changed, null, "route"))
        assertNull(widgetSavedEq(history, changed, null, "another-output"))
    }

    @Test fun installerRejectsSameVersionAndInvalidApk() {
        val updates = app.runtime.updates
        try {
            updates.verify(File(app.applicationInfo.sourceDir), BuildConfig.VERSION_NAME)
            fail("The installed APK is not a newer update")
        } catch (_: IllegalStateException) { }
        val invalid = File(app.cacheDir, "invalid-update-test.apk")
        try {
            invalid.writeText("invalid APK")
            try { updates.verify(invalid, BuildConfig.VERSION_NAME); fail("Invalid APK accepted") }
            catch (_: IllegalStateException) { }
        } finally { invalid.delete() }
    }

    @Test fun githubCheckWorksWithoutAuthentication() {
        val updates = app.runtime.updates
        InstrumentationRegistry.getInstrumentation().runOnMainSync { updates.check() }
        val result = runBlocking { withTimeout(90000) {
            updates.state.first { !it.busy && it.message != null }
        } }
        assertNotEquals(R.string.update_check_failed, result.message)
        assertNotNull(result.remoteVersion)
        assertTrue(result.message in setOf(R.string.update_current, R.string.update_available))
        android.util.Log.i("ADK-update-check", "GitHub version=${result.remoteVersion}, status=${app.getString(result.message!!)}")
    }
}
