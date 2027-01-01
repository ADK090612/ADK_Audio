package com.adk.audio

import android.os.Debug
import android.util.Log
import com.adk.audio.platform.GraphicBands
import com.adk.audio.platform.Light
import com.adk.audio.platform.Spectrum
import com.adk.audio.platform.bandLevel
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** In-memory signals only: these checks never play or record audio. */
class SpectrumDeviceTest {
    private fun signal(size: Int, frequency: Double) = ByteArray(size) { i ->
        (128 + 55 * sin(2 * PI * i * frequency / 48000)).roundToInt().toByte()
    }

    @Test fun allTenMetersAndSilenceOnDevice() {
        for ((index, frequency) in GraphicBands.centers.withIndex()) {
            val spectrum = Spectrum(4096, 48000)
            val pcm = signal(4096, frequency / 1000.0)
            var frame = Light()
            repeat(32) { frame = spectrum.analyze(pcm) }
            assertEquals(index, frame.bandLevels.indices.maxBy { frame.bandLevels[it] })
            assertTrue(frame.bandLevel(frequency) > .5f)
            val silence = ByteArray(4096) { 128.toByte() }
            repeat(120) { frame = spectrum.analyze(silence) }
            assertEquals(Light(), frame)
        }
    }

    @Test fun reportAnalysisCpuCost() {
        for (size in listOf(1024, 4096)) {
            val spectrum = Spectrum(size, 48000)
            val pcm = signal(size, 1000.0)
            repeat(600) { spectrum.analyze(pcm) }
            val samples = LongArray(11) {
                val start = Debug.threadCpuTimeNanos()
                repeat(300) { spectrum.analyze(pcm) }
                (Debug.threadCpuTimeNanos() - start) / 300
            }.sorted()
            Log.i("ADK-spectrum-cost", "size=$size medianCpuNs=${samples[samples.size / 2]}")
        }
    }
}
