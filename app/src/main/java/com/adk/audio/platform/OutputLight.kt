package com.adk.audio.platform

import android.media.audiofx.Visualizer
import kotlinx.coroutines.*

/** Read-only visualization for the visible app or its user-enabled widget service. Independent of mix EQ. */
suspend fun watchOutput(minimumIntervalMs: Long = 0L, draw: (Light) -> Unit) = withContext(Dispatchers.Default) {
    val visualizer = Visualizer(0)
    try {
        val bounds = Visualizer.getCaptureSizeRange()
        val size = Integer.highestOneBit(minOf(bounds.last(), 1024)).coerceAtLeast(bounds.first())
        check(visualizer.setCaptureSize(size) == Visualizer.SUCCESS)
        check(visualizer.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED) == Visualizer.SUCCESS)
        check(visualizer.setEnabled(true) == Visualizer.SUCCESS)
        val buffer = ByteArray(size)
        val analyzer = Spectrum(size, visualizer.samplingRate / 1000)
        while (isActive) {
            check(visualizer.getWaveForm(buffer) == Visualizer.SUCCESS)
            val light = analyzer.analyze(buffer)
            ensureActive()
            draw(light)
            delay(maxOf(minimumIntervalMs, if (light.level == 0f) 180L else 40L))
        }
    } finally {
        runCatching { visualizer.setEnabled(false) }
        visualizer.release()
    }
}
