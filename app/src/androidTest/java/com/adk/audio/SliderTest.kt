package com.adk.audio

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import com.adk.audio.ui.BottomBar
import com.adk.audio.ui.Page
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.adk.audio.ui.Fader
import com.adk.audio.ui.theme.ADKAudioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SliderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backgroundRequiresConfirmationOnlyWhenTurningOff() = checkConfirmation(false)
    @Test fun autoStartRequiresConfirmationOnlyWhenTurningOff() = checkConfirmation(true)

    private fun checkConfirmation(boot: Boolean) {
        val enabled = mutableStateOf(true)
        val values = mutableListOf<Boolean>()
        lateinit var cancel: String
        lateinit var off: String
        compose.setContent {
            cancel = androidx.compose.ui.res.stringResource(R.string.cancel)
            off = androidx.compose.ui.res.stringResource(R.string.background_disable)
            ADKAudioTheme(true) {
                com.adk.audio.ui.ConfirmOffSwitch(enabled.value, boot = boot) { enabled.value = it; values.add(it) }
            }
        }
        val toggle = compose.onNode(isToggleable())
        toggle.performClick()
        compose.onNode(isDialog()).assertExists()
        assertTrue(values.isEmpty())
        compose.onNodeWithText(cancel).performClick()
        compose.waitForIdle()
        toggle.assertIsOn()
        assertTrue(values.isEmpty())
        toggle.performTouchInput { swipeLeft() }
        compose.onNode(isDialog()).assertExists()
        assertTrue(values.isEmpty())
        compose.onNodeWithText(off).performClick()
        toggle.assertIsOff()
        assertEquals(listOf(false),values)
        toggle.performTouchInput { swipeRight() }
        compose.onNode(isDialog()).assertDoesNotExist()
        toggle.assertIsOn()
        assertEquals(listOf(false,true),values)
    }

    @Test fun dragTabSwitchAndChoicesCommitOnce() {
        val page = mutableStateOf(Page.EQ)
        val on = mutableStateOf(false)
        val choice = mutableIntStateOf(0)
        var commits = 0
        compose.setContent {
            ADKAudioTheme(true) {
                androidx.compose.foundation.layout.Column {
                    BottomBar(page.value) { page.value = it; commits++ }
                    com.adk.audio.ui.Toggle("Switch",on.value) { on.value = it; commits++ }
                    com.adk.audio.ui.Toggle("Disabled",false,enabled=false) { commits++ }
                    com.adk.audio.ui.Choices(listOf("Room","Speakers"),choice.intValue) { choice.intValue=it; commits++ }
                }
            }
        }
        val tabs = compose.onAllNodes(isSelectable())
        tabs[0].performTouchInput { swipe(center,center.copy(x = center.x + 2f * width), 320L) }
        compose.waitForIdle()
        assertEquals(Page.SETTINGS,page.value)
        assertEquals(1,commits)
        compose.onNodeWithText("Switch").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertTrue(on.value)
        compose.onNodeWithText("Switch").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertFalse(on.value)
        compose.onNodeWithText("Disabled").performTouchInput { swipeRight() }
        compose.onNodeWithText("Room").performTouchInput { swipe(center, center.copy(x = center.x + width), 260L) }
        compose.waitForIdle()
        assertEquals(1,choice.intValue)
        assertEquals(4,commits)
    }

    @Test fun redGreenBlueThumbsInBothThemes() {
        val dark = mutableStateOf(true)
        compose.setContent {
            ADKAudioTheme(dark.value) {
                Row(Modifier.testTag("rgb")) {
                    listOf(15f,0f,-15f).forEachIndexed { index, v ->
                        Fader("EQ","band$index",v,-15f,15f,Modifier.width(64.dp),240.dp,true) {}
                    }
                }
            }
        }
        for (theme in listOf(true,false)) {
            compose.runOnIdle { dark.value = theme }
            compose.waitForIdle()
            for (channel in 0..2) {
                val b = compose.onNodeWithContentDescription("band$channel").captureToImage().toPixelMap()
                val y = when (channel) {
                    0 -> b.height/15
                    1 -> b.height/2
                    else -> b.height - b.height/15
                }
                val color = b[b.width/2, y - b.height/36]
                listOf(color.red,color.green,color.blue).forEachIndexed { i, actual ->
                    assertEquals(if (i == channel) 1f else 0f, actual, .03f)
                }
            }
        }
    }

    @Test fun bottomTabHasNoSecondHighlightWhilePressed() {
        val selected = mutableStateOf(Page.EQ)
        compose.setContent {
            ADKAudioTheme(true) { BottomBar(selected.value) { selected.value = it } }
        }
        val tabs = compose.onAllNodes(isSelectable())
        val tab = tabs[2]
        val before = tab.captureToImage().toPixelMap()
        tab.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(160)
        val pressed = tab.captureToImage().toPixelMap()
        assertEquals(before[before.width/4,before.height/2],pressed[pressed.width/4,pressed.height/2])
        tab.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(Page.SETTINGS,selected.value)
        tab.assertIsSelected()
    }

    @Test fun faderKeepsEndPositionUntilReadback() {
        val actual = mutableFloatStateOf(0f)
        val commits = mutableListOf<Float>()
        compose.setContent {
            ADKAudioTheme(true) {
                Fader("1K","band",actual.floatValue,-15f,15f,Modifier.width(52.dp),240.dp,true) { commits += it }
            }
        }
        compose.mainClock.autoAdvance = false
        val node = compose.onNodeWithContentDescription("band")
        fun displayed() = node.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        node.performTouchInput { swipe(center, center.copy(y = center.y*.4f),260L) }
        compose.mainClock.advanceTimeBy(120L)
        assertEquals(1,commits.size)
        assertTrue(commits.first() > 3f)
        assertEquals(commits.first(),displayed(),.01f)
        node.performTouchInput { swipe(center,center.copy(y = center.y*1.3f),180L) }
        compose.mainClock.advanceTimeBy(100L)
        assertEquals(2,commits.size)
        actual.floatValue = commits.first()
        compose.mainClock.advanceTimeBy(100L)
        assertEquals(commits.last(),displayed(),.01f)
        actual.floatValue = commits.last()
        compose.mainClock.advanceTimeBy(1200L)
        assertEquals(commits.last(),displayed(),.01f)
    }
}
