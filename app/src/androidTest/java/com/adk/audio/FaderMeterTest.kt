package com.adk.audio

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.adk.audio.ui.Fader
import com.adk.audio.ui.theme.ADKAudioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FaderMeterTest {
    @get:Rule val ui = createComposeRule()

    @Test fun liveSoundFillsOnlyTheBarAndKeepsThumbGainAndSilentDesign() {
        val strength = mutableFloatStateOf(0f)
        val commits = mutableListOf<Float>()
        ui.setContent {
            ADKAudioTheme(true) {
                Fader("1K", "meter-band", 3.5f, -15f, 15f, Modifier.width(64.dp), 240.dp, true,
                    meter = { strength.floatValue }) { commits.add(it) }
            }
        }
        val slider = ui.onNodeWithContentDescription("meter-band")
        val quiet = slider.captureToImage().toPixelMap()
        ui.runOnIdle { strength.floatValue = .8f }
        val loud = slider.captureToImage().toPixelMap()
        var changed = 0
        for (y in 0 until quiet.height) for (x in 0 until quiet.width)
            if (quiet[x, y] != loud[x, y]) changed++
        assertTrue(changed > 20)
        val density = quiet.height / 240f
        val centerX = quiet.width / 2f
        val centerY = (16f + (15f - 3.5f) / 30f * 208f) * density
        val innerRadius = 25f * .54f * density * .75f
        for (y in 0 until quiet.height) for (x in 0 until quiet.width) {
            val dx = x - centerX
            val dy = y - centerY
            if (dx * dx + dy * dy < innerRadius * innerRadius)
                assertEquals("Thumb changed at ($x,$y)", quiet[x, y], loud[x, y])
        }
        assertEquals(3.5f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
        assertTrue(commits.isEmpty())
        ui.runOnIdle { strength.floatValue = 0f }
        val silentAgain = slider.captureToImage().toPixelMap()
        for (y in 0 until quiet.height) for (x in 0 until quiet.width)
            assertEquals("($x,$y)", quiet[x, y], silentAgain[x, y])
        assertTrue(commits.isEmpty())
    }

    @Test fun trackTapsStepOneDbWhilePendingReadbackAndThumbTapDoesNothing() {
        val actual = mutableFloatStateOf(0f)
        val commits = mutableListOf<Float>()
        ui.setContent {
            ADKAudioTheme(true) {
                Fader("1K", "tap-band", actual.floatValue, -15f, 15f, Modifier.width(64.dp), 240.dp, true) { commits.add(it) }
            }
        }
        ui.mainClock.autoAdvance = false
        val slider = ui.onNodeWithContentDescription("tap-band")
        fun tap(above: Boolean) {
            slider.performTouchInput { click(Offset(center.x, height * if (above) .12f else .92f)) }
            ui.mainClock.advanceTimeByFrame()
        }
        tap(true)
        tap(true)
        tap(false)
        assertEquals(listOf(1f, 2f, 1f), commits)
        assertEquals(1f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
        slider.performTouchInput {
            click(Offset(center.x, height * (16f + 14f / 30f * 208f) / 240f))
        }
        ui.mainClock.advanceTimeByFrame()
        assertEquals(3, commits.size)
        actual.floatValue = 1f
        ui.mainClock.advanceTimeBy(1200)
        assertEquals(1f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
    }

    @Test fun trackTapsStopAtTheGainLimit() {
        val commits = mutableListOf<Float>()
        ui.setContent {
            ADKAudioTheme(true) {
                Fader("1K", "limit-band", 14.6f, -15f, 15f, Modifier.width(64.dp), 240.dp, true) { commits.add(it) }
            }
        }
        ui.mainClock.autoAdvance = false
        val slider = ui.onNodeWithContentDescription("limit-band")
        slider.performTouchInput { click(Offset(center.x, 0f)) }
        ui.mainClock.advanceTimeByFrame()
        assertEquals(listOf(15f), commits)
        slider.performTouchInput { click(Offset(center.x, 0f)) }
        ui.mainClock.advanceTimeByFrame()
        assertEquals(listOf(15f), commits)
    }

    @Test fun horizontalBandScrollDoesNotTriggerGainSteps() {
        val commits = mutableListOf<Float>()
        lateinit var scroll: ScrollState
        ui.setContent {
            ADKAudioTheme(true) {
                scroll = rememberScrollState()
                Row(Modifier.width(96.dp).horizontalScroll(scroll)) {
                    repeat(4) { band ->
                        Fader("EQ", "scroll-$band", 0f, -15f, 15f, Modifier.width(64.dp), 240.dp, true) { commits.add(it) }
                    }
                }
            }
        }
        ui.onNodeWithContentDescription("scroll-0").performTouchInput {
            swipe(Offset(width * .85f, height * .15f), Offset(width * .1f, height * .15f), 300)
        }
        ui.runOnIdle { assertTrue(scroll.value > 0); assertTrue(commits.isEmpty()) }
    }
}
