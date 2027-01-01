package com.adk.audio

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.adk.audio.ui.AdkDialog
import com.adk.audio.ui.theme.ADKAudioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DialogActionsTest {
    @get:Rule val ui = createComposeRule()

    @Test fun informationHasOneCloseAction() {
        var closed = false
        ui.setContent {
            var open by remember { mutableStateOf(true) }
            val dismiss = { open = false; closed = true }
            ADKAudioTheme(true) {
                if (open) AdkDialog("Information", dismiss, "Back", accept = dismiss, dismissLabel = null) {
                    Text("Performance optimizations and bug fixes")
                }
            }
        }
        ui.onAllNodes(hasClickAction()).assertCountEquals(1)
        ui.onNodeWithText("Back").performClick()
        ui.onAllNodes(isDialog()).assertCountEquals(0)
        ui.runOnIdle { assertTrue(closed) }
    }

    @Test fun distinctActionsKeepNamedCancelAndConfirmation() {
        var edited = 0
        var saved = 0
        ui.setContent {
            ADKAudioTheme(true) {
                AdkDialog("Duplicate", { edited++ }, "Replace", accept = { saved++ }, dismissLabel = "Edit name") {
                    Text("Existing preset")
                }
            }
        }
        ui.onAllNodes(hasClickAction()).assertCountEquals(2)
        ui.onNodeWithText("Edit name").performClick()
        ui.runOnIdle { assertEquals(1, edited); assertEquals(0, saved) }
        ui.onNodeWithText("Replace").performClick()
        ui.runOnIdle { assertEquals(1, edited); assertEquals(1, saved) }
    }
}
