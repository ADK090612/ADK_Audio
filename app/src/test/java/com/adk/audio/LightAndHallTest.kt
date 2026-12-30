package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class LightAndHallTest {
    private fun signal(hz: Int, amplitude: Int) = ByteArray(1024) {
        (128 + amplitude*sin(2*PI*it*hz/48000)).roundToInt().toByte()
    }

    @Test fun silenceAndDCStayDark() {
        val s = Spectrum(1024, 48000)
        for (constant in listOf(0, 128, 255)) assertEquals(Light(), s.analyze(ByteArray(1024) { constant.toByte() }))
    }
    @Test fun bassMidTrebleAndIntensity() {
        fun analyze(hz: Int, amp: Int = 60) = Spectrum(1024, 48000).analyze(signal(hz, amp))
        val a = analyze(94)
        val b = analyze(1200)
        val c = analyze(8100)
        assertTrue(a.red > a.green*10 && a.red > a.blue*10)
        assertTrue(b.green > b.blue*10 && b.green > b.red*10)
        assertTrue(c.blue > c.green*10 && c.blue > c.red*10)
        assertTrue(analyze(1200, 12).level < b.level)
        val s = Spectrum(1024, 48000)
        s.analyze(signal(1200,90))
        repeat(95) { s.analyze(ByteArray(1024)) }
        assertEquals(Light(),s.analyze(ByteArray(1024)))
    }
    @Test fun stereoPanIsIndependentForEachFrequency() {
        val spectrum = Spectrum(2048,48000)
        val stereo = ShortArray(4096) { i ->
            val t = 2*PI*(i/2)/48000
            (10000 * (sin(1000*t) + if (i%2 == 0) sin(94*t) else sin(8000*t))).roundToInt().toShort()
        }
        repeat(48) { spectrum.analyzeStereo(stereo) }
        val light = spectrum.analyzeStereo(stereo)
        assertTrue(light.bassX < -.95f)
        assertTrue(abs(light.midX) < .01f)
        assertTrue(light.highX > .95f)
        assertTrue(light.red > 0 && light.green > 0 && light.blue > 0)
        val mono = Spectrum(1024,48000).analyze(signal(125,80))
        assertEquals(0f,mono.bassX,0f)
    }
    @Test fun shadowIsSymmetricAndBounded() {
        assertNull(StereoStage.from(Profile()))
        for (angle in -60..60 step 5) {
            val stage = StereoStage(angle,150,80)
            for (f in GraphicBands.centers) {
                val a = stage.offsetMb(0,f)
                val b = stage.offsetMb(1,f)
                assertTrue(a in -2400..0 && b in -2400..0)
                assertEquals(a,stage.copy(angle = -angle).offsetMb(1,f))
                if (angle > 0) assertTrue(a <= b)
                if (angle == 0) assertEquals(a,b)
            }
        }
        val right = StereoStage(45,100,100)
        assertTrue(right.offsetMb(0,8000000) < right.offsetMb(0,125000))
        assertEquals(-602,right.copy(cm = 200).offsetMb(1,1000000))
    }
    @Test fun venueSettingsAndPortableBackup() {
        assertEquals(2050, Venue.VIENNA.midMs)
        assertEquals(2175, Venue.VIENNA.decayMs)
        assertEquals(736, Venue.VIENNA.hfRatio)
        assertEquals(11, Venue.VIENNA.plan.delayMs)
        assertEquals(20, Venue.MET.plan.delayMs)
        assertNull(Venue.WEMBLEY.arrival)
        assertTrue(Venue.entries.all { it.seconds.size == 6 && it.plan.roomHfMb <= 0 })
        assertTrue(Venue.entries.map { it.plan }.distinct().size == Venue.entries.size)
        assertTrue((1..100).map { Venue.sendMb(it) }.zipWithNext().all { it.second > it.first })
        assertEquals(-600,Venue.sendMb(100))
        val p = Profile(name = "A", venueId = Venue.SCALA.key, hallEnabled = true, wet = 48)
        val json = ProfileJson.encode(listOf(p))
        assertEquals(p,ProfileJson.decode(json).single().copy(id = p.id))
        assertTrue(runCatching { ProfileJson.decode(json.replace("scala","other")) }.isFailure)
        assertTrue(runCatching { ProfileJson.decode(json.replace("48","101")) }.isFailure)
    }
}
