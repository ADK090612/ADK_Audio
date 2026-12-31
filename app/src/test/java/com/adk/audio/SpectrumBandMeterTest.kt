package com.adk.audio

import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SpectrumBandMeterTest {
    private fun signal(vararg tones: Pair<Double, Double>, size: Int = 4096): ByteArray = ByteArray(size) { i ->
        (128 + tones.sumOf { (hz, amplitude) -> amplitude * sin(2 * PI * i * hz / 48000) })
            .roundToInt().coerceIn(0, 255).toByte()
    }

    private fun settled(bytes: ByteArray): Light {
        val spectrum = Spectrum(bytes.size, 48000)
        var frame = Light()
        repeat(32) { frame = spectrum.analyze(bytes) }
        return frame
    }

    @Test fun eachEqBandRespondsMostToItsOwnFrequency() {
        GraphicBands.centers.forEachIndexed { index, frequency ->
            val frame = settled(signal(frequency / 1000.0 to 55.0))
            assertEquals(10, frame.bandLevels.size)
            assertTrue(frame.bandLevels.all { it.isFinite() && it in 0f..1f })
            assertEquals("frequency=$frequency", index, frame.bandLevels.indices.maxBy { frame.bandLevels[it] })
            assertTrue(frame.bandLevel(frequency) > .5f)
        }
    }

    @Test fun liveLevelFollowsSignalAmplitudeInsteadOfEqPosition() {
        val quiet = settled(signal(1000.0 to 7.0))
        val loud = settled(signal(1000.0 to 80.0))
        assertTrue(loud.bandLevel(1000000) > quiet.bandLevel(1000000) + .2f)
        assertEquals(0f, loud.bandLevel(123456), 0f)
    }

    @Test fun simultaneousBandsReactIndependently() {
        val frame = settled(signal(125.0 to 25.0, 1000.0 to 25.0, 8000.0 to 25.0))
        listOf(125000, 1000000, 8000000).forEach { assertTrue(frame.bandLevel(it) > .4f) }
        assertTrue(frame.bandLevel(500000) < .08f)
    }

    @Test fun silenceAndDcClearAllThumbMeters() {
        val spectrum = Spectrum(1024, 48000)
        val bytes = signal(1000.0 to 70.0, size = 1024)
        repeat(12) { spectrum.analyze(bytes) }
        var frame = Light()
        repeat(120) { frame = spectrum.analyze(ByteArray(1024) { 128.toByte() }) }
        assertEquals(Light(), frame)
        GraphicBands.centers.forEach { assertEquals(0f, frame.bandLevel(it), 0f) }
    }

    @Test fun monoAndIdenticalStereoGiveTheSameBandLevels() {
        val bytes = signal(1000.0 to 50.0)
        val stereo = ShortArray(bytes.size * 2) { ((bytes[it / 2].toInt().and(255) - 128) * 256).toShort() }
        val a = Spectrum(bytes.size, 48000)
        val b = Spectrum(bytes.size, 48000)
        repeat(24) {
            val mono = a.analyze(bytes)
            val both = b.analyzeStereo(stereo)
            mono.bandLevels.zip(both.bandLevels).forEach { (x, y) -> assertEquals(x, y, .0001f) }
        }
    }

    @Test fun firstLowBandIsNotDroppedByCoarseHighSampleRateCaptures() {
        listOf(48000, 96000, 192000, 384000).forEach { rate ->
            val spectrum = Spectrum(1024, rate)
            val bytes = ByteArray(1024) { i -> (128 + 55 * sin(2 * PI * i * 31.25 / rate)).roundToInt().toByte() }
            var frame = Light()
            repeat(32) { frame = spectrum.analyze(bytes) }
            assertTrue("sampleRate=$rate", frame.bandLevel(31250) > .02f)
            assertTrue(frame.bandLevels.all { it in 0f..1f })
        }
    }
}
