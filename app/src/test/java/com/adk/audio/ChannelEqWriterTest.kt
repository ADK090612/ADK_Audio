package com.adk.audio

import com.adk.audio.data.Levels
import com.adk.audio.platform.ChannelEqWriter
import com.adk.audio.platform.GraphicBands
import org.junit.Assert.*
import org.junit.Test

class ChannelEqWriterTest {
    private fun levels(value: Int) = Levels(GraphicBands.centers.associateWith { value })
    private class Native {
        val events = mutableListOf<String>()
        val gains = mutableMapOf<Int, Float>()
        val bands = mutableMapOf<Pair<Int, Int>, Int>()
        var failAt: Pair<Int, Int>? = null
        fun input(ch: Int, db: Float) { events += "gain"; gains[ch] = db }
        fun band(ch: Int, i: Int, mb: Int) {
            events += "band"
            if (failAt == ch to i) throw IllegalStateException("Layout changed")
            bands[ch to i] = mb
        }
        fun apply(w: ChannelEqWriter, count: Int, mb: Int, db: Float) =
            w.write(count, Levels(GraphicBands.centers.associateWith { mb }), db, ::input, ::band)
        fun assertAll(count: Int, mb: Int, db: Float) {
            for (ch in 0 until count) {
                assertEquals(db, gains.getValue(ch), 0f)
                for (i in 0..9) assertEquals(mb, bands.getValue(ch to i))
            }
        }
    }

    @Test fun growthRewritesEveryChannelEvenWithUnchangedValues() {
        val w = ChannelEqWriter(); val n = Native()
        for (count in listOf(2, 6, 12)) {
            n.events.clear(); n.bands.clear(); n.gains.clear()
            n.apply(w, count, -900, -8f)
            assertEquals(List(count) { "gain" }, n.events.take(count))
            assertEquals(count * 11, n.events.size)
            n.assertAll(count, -900, -8f)
        }
    }

    @Test fun shrinkRewritesTheSurvivingLayout() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 12, 650, -8f)
        n.events.clear(); n.bands.clear(); n.gains.clear()
        n.apply(w, 2, 650, -8f)
        assertEquals(22, n.events.size)
        n.assertAll(2, 650, -8f)
        assertEquals(setOf(0, 1), n.gains.keys)
    }

    @Test fun stableLayoutAndValuesDoNotWriteAgain() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 6, 300, -4.5f); n.events.clear()
        repeat(5) { n.apply(w, 6, 300, -4.5f) }
        assertTrue(n.events.isEmpty())
        val seeded = ChannelEqWriter()
        seeded.seed(6, levels(300), -4.5f)
        n.apply(seeded, 6, 300, -4.5f)
        assertTrue(n.events.isEmpty())
        seeded.invalidate()
        n.apply(seeded, 6, 300, -4.5f)
        assertEquals(66, n.events.size)
    }

    @Test fun strongerAttenuationPrecedesEveryBoost() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 6, 0, 0f); n.events.clear()
        n.apply(w, 6, 1200, -13.5f)
        assertEquals(List(6) { "gain" }, n.events.take(6))
        assertEquals(List(60) { "band" }, n.events.drop(6))
        n.assertAll(6, 1200, -13.5f)
    }

    @Test fun gainRelaxesOnlyAfterCutsFinish() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 6, 1200, -13.5f); n.events.clear()
        n.apply(w, 6, 0, 0f)
        assertEquals(List(60) { "band" } + List(6) { "gain" }, n.events)
        n.assertAll(6, 0, 0f)
    }

    @Test fun layoutChangeKeepsOldHeadroomUntilNewCutsAreComplete() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 2, 1200, -13.5f); n.events.clear()
        val gains = mutableListOf<Float>()
        w.write(12, levels(0), 0f, { ch, db -> gains += db; n.input(ch, db) }, n::band)
        assertEquals(List(12) { -13.5f } + List(12) { 0f }, gains)
        assertEquals(List(12) { "gain" } + List(120) { "band" } + List(12) { "gain" }, n.events)
    }

    @Test fun partialWriteIsRetriedInFullWithoutReleasingHeadroom() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 2, 1200, -13.5f)
        n.failAt = 4 to 3
        assertThrows(IllegalStateException::class.java) { n.apply(w, 6, 0, 0f) }
        assertFalse(w.ready)
        assertEquals(-13.5f, n.gains.getValue(4), 0f)
        n.failAt = null; n.events.clear()
        n.apply(w, 6, 0, 0f)
        assertEquals(72, n.events.size)
        n.assertAll(6, 0, 0f)
    }

    @Test fun resetWithSameChannelCountInvalidatesAllBandsAndGain() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 2, -800, -5f)
        w.invalidate(); n.bands.clear(); n.gains.clear(); n.events.clear()
        n.apply(w, 2, -800, -5f)
        n.assertAll(2, -800, -5f)
        assertEquals(22, n.events.size)
    }

    @Test fun wholeStageRestorationAlsoFollowsTheInputGuard() {
        val w = ChannelEqWriter(); val n = Native()
        w.write(6, levels(500), -6.5f, n::input, n::band) { ch ->
            assertEquals(-6.5f, n.gains.getValue(ch), 0f)
            for (i in 0..9) n.band(ch, i, 500)
        }
        assertEquals(List(6) { "gain" }, n.events.take(6))
        n.assertAll(6, 500, -6.5f)
    }

    @Test fun earlyProtectionOnlyRestoresLostAttenuationOnCurrentLayout() {
        val w = ChannelEqWriter(); val n = Native()
        n.apply(w, 12, 650, -8f)
        n.events.clear()
        n.gains[0] = -12f
        n.gains[6] = -7.99f
        n.gains[9] = Float.NaN
        n.gains[11] = 0f
        w.protectInput(2, { fail("old layout"); 0f }, n::input)
        repeat(2) { w.protectInput(12, n.gains::getValue, n::input) }
        assertEquals(listOf("gain", "gain"), n.events)
        assertEquals(-12f, n.gains.getValue(0), 0f)
        assertEquals(-8f, n.gains.getValue(9), 0f)
        assertEquals(-8f, n.gains.getValue(11), 0f)
        w.invalidate()
        w.protectInput(12, { fail("invalid cache"); 0f }, n::input)
        w.seed(12, levels(0), 3f)
        w.protectInput(12, { fail("positive gain"); 0f }, n::input)
    }

    @Test fun invalidNativeCountsOrGainNeverWriteAnything() {
        val w = ChannelEqWriter(); val n = Native()
        for (count in listOf(0, -1, 33))
            assertThrows(IllegalArgumentException::class.java) { n.apply(w, count, 0, 0f) }
        assertThrows(IllegalArgumentException::class.java) { n.apply(w, 2, 0, Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) {
            w.write(2, Levels(), 0f, n::input, n::band)
        }
        assertTrue(n.events.isEmpty())
    }
}
