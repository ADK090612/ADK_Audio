package com.adk.audio

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.platform.AppUpdateState
import com.adk.audio.ui.UpdateDownloadProgress
import org.junit.Rule
import org.junit.Test

/** Renders download states without network requests, installation or saved-setting changes. */
class UpdateProgressTest {
    @get:Rule val ui = createComposeRule()

    private fun bar(value: ProgressBarRangeInfo) = ui.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, value))

    @Test fun receivedBytesAndPercentageAdvanceBeforeVerification() {
        val state = mutableStateOf(AppUpdateState(busy = true, message = R.string.update_downloading,
            progress = 0f, totalBytes = 4L * 1024 * 1024))
        ui.setContent { MaterialTheme { UpdateDownloadProgress(state.value) } }
        ui.onNodeWithText("0%", substring = true).assertIsDisplayed()
        ui.runOnIdle {
            state.value = state.value.copy(progress = .25f, downloadedBytes = 1024L * 1024)
        }
        ui.onNodeWithText("25%", substring = true).assertIsDisplayed()
        ui.onNodeWithText("/", substring = true).assertIsDisplayed()
        bar(ProgressBarRangeInfo(.25f, 0f..1f)).assertIsDisplayed()
        ui.runOnIdle { state.value = state.value.copy(message = R.string.update_verifying, progress = 1f) }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ui.onNodeWithText(context.getString(R.string.update_verifying)).assertIsDisplayed()
        ui.onNodeWithText("25%", substring = true).assertDoesNotExist()
        bar(ProgressBarRangeInfo(1f, 0f..1f)).assertIsDisplayed()
    }

    @Test fun unknownLengthShowsReceivedSizeAndIndeterminateProgress() {
        val state = AppUpdateState(busy = true, message = R.string.update_downloading,
            downloadedBytes = 2L * 1024 * 1024)
        ui.setContent { MaterialTheme { UpdateDownloadProgress(state) } }
        bar(ProgressBarRangeInfo.Indeterminate).assertIsDisplayed()
        ui.onNodeWithText("%", substring = true).assertDoesNotExist()
        ui.onNodeWithText("2", substring = true).assertIsDisplayed()
    }
}
