package com.adk.audio.platform

import android.media.audiofx.Visualizer
import kotlinx.coroutines.*

/** Read-only visualization for the visible app or its user-enabled widget service. Independent of mix EQ. */
suspend fun watchOutput(minimumIntervalMs: Long = 0L, draw: (Light) -> Unit) = withContext(Dispatchers.Default) {
    val visualizer = Visualizer(0)
    try {
        val bounds = Visualizer.getCaptureSizeRange()
        val size = Integer.highestOneBit(minOf(bounds.last(), 4096)).coerceAtLeast(bounds.first())
        check(visualizer.setCaptureSize(size) == Visualizer.SUCCESS)
        check(visualizer.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED) == Visualizer.SUCCESS)
        check(visualizer.setEnabled(true) == Visualizer.SUCCESS)
        val buffer = ByteArray(size)
        val sampleRate = visualizer.samplingRate / 1000
        if (com.adk.audio.BuildConfig.DEBUG)
            android.util.Log.d("ADK-visualizer-format", "sampleRateHz=$sampleRate captureSize=$size")
        val analyzer = Spectrum(size, sampleRate)
        var lastFrame: Light? = null
        while (isActive) {
            check(visualizer.getWaveForm(buffer) == Visualizer.SUCCESS)
            val light = analyzer.analyze(buffer)
            ensureActive()
            // Spectrum reuses its settled silent frame. Publish it once so
            // widgets do not redraw and send identical bitmaps while idle.
            if (light !== lastFrame) {
                draw(light)
                lastFrame = light
            }
            delay(maxOf(minimumIntervalMs, if (light.level == 0f) 180L else 40L))
        }
    } finally {
        runCatching { visualizer.setEnabled(false) }
        visualizer.release()
    }
}
