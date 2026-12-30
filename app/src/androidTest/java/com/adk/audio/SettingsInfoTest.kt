package com.adk.audio

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Navigates only; never changes audio, permissions or saved user settings. */
class SettingsInfoTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun versionAndInfoTabSurviveRecreationWithoutChangingSettings() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp
        val rt = app.runtime
        val before = runBlocking { rt.settings.filterNotNull().first() }
        val profiles = runBlocking { rt.repository.all.first() }
        val presets = runBlocking { rt.repository.profiles.savedEq() }
        val locale = app.localized(before.language)
        fun text(id: Int) = locale.getString(id)
        fun tap(label: String) {
            compose.onNode(hasText(label) and hasClickAction()).performClick()
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.settings)).performClick()
        tap(text(R.string.app_info))
        compose.onNodeWithText(text(R.string.app_info)).assertIsSelected()
        compose.onNodeWithText("0.0.1").assertIsDisplayed()
        assertEquals("0.0.1", BuildConfig.VERSION_NAME)
        compose.onNodeWithText(text(R.string.licenses)).assertExists()
        compose.onNodeWithText(text(R.string.auto_switch)).assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.app_info)).assertIsSelected()
        compose.onNodeWithText("0.0.1").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(text(R.string.settings_general)).assertIsSelected()
        compose.onNodeWithText(text(R.string.auto_switch)).assertExists()
        if (rt.audio.samsungPanel) compose.onNodeWithText(text(R.string.samsung_eq)).assertExists()
        val packageInfo = app.packageManager.getPackageInfo(app.packageName,
            android.content.pm.PackageManager.GET_SERVICES or android.content.pm.PackageManager.GET_PERMISSIONS)
        assertFalse(packageInfo.services.orEmpty().any { it.name.endsWith(".StereoCaptureService") })
        assertFalse(packageInfo.requestedPermissions.orEmpty().contains("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"))
        assertEquals(before, runBlocking { rt.repository.settings.first() })
        assertEquals(profiles, runBlocking { rt.repository.all.first() })
        assertEquals(presets, runBlocking { rt.repository.profiles.savedEq() })
    }
}
