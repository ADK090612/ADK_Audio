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

    @Test fun oppositePhaseKeepsTheSameMetersAtLowAndUpperBandEdges() {
        for ((size, rate, hz) in listOf(Triple(4096, 64000, 31.25), Triple(1024, 48000, 19968.75))) {
            val mono = ByteArray(size) { i -> (128 + 55 * sin(2 * PI * i * hz / rate)).roundToInt().toByte() }
            val stereo = ShortArray(size * 2) { i ->
                val sample = (mono[i / 2].toInt().and(255) - 128) * 256
                (if (i % 2 == 0) sample else -sample).toShort()
            }
            val a = Spectrum(size, rate)
            val b = Spectrum(size, rate)
            repeat(32) {
                val expected = a.analyze(mono)
                val actual = b.analyzeStereo(stereo)
                expected.bandLevels.zip(actual.bandLevels).forEachIndexed { band, (x, y) ->
                    assertEquals("rate=$rate hz=$hz band=$band", x, y, .0001f)
                }
            }
        }
    }

    @Test fun doublingOneToneRaisesOnlyItsBandInAMixture() {
        val base = settled(signal(125.0 to 12.0, 1000.0 to 12.0, 8000.0 to 12.0))
        val boosted = settled(signal(125.0 to 12.0, 1000.0 to 24.0, 8000.0 to 12.0))
        assertTrue(boosted.bandLevel(1000000) > base.bandLevel(1000000) + .1f)
        for (band in listOf(125000, 8000000))
            assertEquals(base.bandLevel(band), boosted.bandLevel(band), .005f)
    }

    @Test fun metersMatchDirectDftEnergyAcrossCaptureRates() {
        val size = 128
        for (rate in listOf(8000, 24000, 44100, 48000, 96000, 192000, 384000)) {
            val bytes = ByteArray(size) { i ->
                (128 + 28 * sin(2 * PI * i * 2.3 / size) + 19 * cos(2 * PI * i * 17.4 / size)).roundToInt().toByte()
            }
            val samples = DoubleArray(size) { bytes[it].toInt().and(255).toDouble() }
            val dc = samples.average()
            val window = DoubleArray(size) { .5 - .5 * cos(2 * PI * it / size) }
            val edges = listOf(20.0) + GraphicBands.centers.zipWithNext { a, b -> sqrt(a.toDouble() * b) / 1000 } + 20000.0
            val energy = DoubleArray(10)
            for (bin in 1 until size / 2) {
                val real = samples.indices.sumOf { (samples[it] - dc) * window[it] * cos(2 * PI * bin * it / size) }
                val imag = samples.indices.sumOf { (samples[it] - dc) * window[it] * sin(2 * PI * bin * it / size) }
                val low = if (bin == 1) min((bin - .5) * rate / size, 20.0) else (bin - .5) * rate / size
                val high = (bin + .5) * rate / size
                for (band in energy.indices) {
                    val overlap = (minOf(high, edges[band + 1], rate / 2.0) - maxOf(low, edges[band])).coerceAtLeast(0.0)
                    energy[band] += (real * real + imag * imag) * overlap / (high - low)
                }
            }
            val frame = Spectrum(size, rate).analyze(bytes)
            for (band in energy.indices) {
                val rms = sqrt(energy[band] * 2 / (size * window.sumOf { it * it }))
                val level = (ln1p(rms) / ln1p(128.0)).coerceIn(0.0, 1.0) * .55
                assertEquals("sampleRate=$rate band=$band", if (level < .005) 0f else level.toFloat(), frame.bandLevels[band], .0001f)
            }
        }
    }
}
