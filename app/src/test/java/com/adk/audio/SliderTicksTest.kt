package com.adk.audio

import com.adk.audio.ui.SliderTicks
import com.adk.audio.ui.bandColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.*
import org.junit.Test

class SliderTicksTest {
    @Test fun marksInBothDirectionsAndAcrossZero() {
        val t = SliderTicks(10)
        assertFalse(t.crossed(-10,-9,100))
        assertFalse(t.crossed(-9,-1,120))
        assertTrue(t.crossed(-1,0,140))
        assertFalse(t.crossed(0,1,200))
        assertTrue(t.crossed(9,10,230))
        assertFalse(t.crossed(10,10,260))
        assertFalse(t.crossed(10,9,300))
        assertTrue(t.crossed(1,-1,350))
        assertTrue(t.crossed(-9,-10,410))
        assertTrue(t.crossed(-11,-10,480))
    }
    @Test fun rapidMovementIsCoalescedAndDistancesUseDisplayedMetres() {
        val t = SliderTicks(100)
        assertFalse(t.crossed(150,199,0))
        assertTrue(t.crossed(199,200,100))
        assertFalse(t.crossed(200,300,114))
        assertTrue(t.crossed(300,100,180))
        assertTrue(SliderTicks(1).crossed(0,1,0))
    }
    @Test fun rgbEndpointsAndZero() {
        assertEquals(Color.Red.toArgb(),bandColor(15f).toArgb())
        assertEquals(Color.Green.toArgb(),bandColor(0f).toArgb())
        assertEquals(Color.Blue.toArgb(),bandColor(-15f).toArgb())
        assertEquals(Color.Yellow.toArgb(),bandColor(7.5f).toArgb())
        assertEquals(Color.Cyan.toArgb(),bandColor(-7.5f).toArgb())
    }
}
