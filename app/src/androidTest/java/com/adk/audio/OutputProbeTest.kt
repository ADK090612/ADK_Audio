package com.adk.audio

import android.media.*
import android.media.audiofx.Visualizer
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.math.*

/** Never play a tone in a routine test run. Only for a separately authorized device check. */
class OutputProbeTest {
    private fun awaitIdle(manager: AudioManager) {
        // Output activity can linger for a short time after the preceding test track has drained.
        repeat(30) {
            if (!manager.isMusicActive) return
            Thread.sleep(100)
        }
        check(!manager.isMusicActive) { "Media is playing" }
    }

    @Test fun s24NeverCreatesAMixInsert() {
        assumeTrue(useSamsungSoundPanel(android.os.Build.MODEL))
        val effects = SystemEffects { }
        try {
            val result = effects.reconcile(true, SessionBook(), null, Profile(), mix = true)
            assertEquals(EffectPhase.UNSUPPORTED, result.phase)
            assertFalse(result.enabled)
            assertNull(result.session)
        } finally { effects.release() }
    }

    @Test fun shortOutputCheck() {
        assumeTrue(!useSamsungSoundPanel(android.os.Build.MODEL))
        assumeTrue(InstrumentationRegistry.getArguments().getString("playProbe") == "yes")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        awaitIdle(app.getSystemService(AudioManager::class.java)!!)
        val frames = 33600
        val pcm = ShortArray(2*frames) {
            val t = it/2
            val ramp = min(1.0, min(t, frames-1-t) / 1440.0)
            (260 * ramp * sin(2.0*PI*960*t/48000)).roundToInt().toShort()
        }
        fun probe(label: String): Int {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size*2).build()
            try {
                assertEquals(pcm.size,track.write(pcm,0,pcm.size))
                val meter = Visualizer(0)
                try {
                    check(meter.setCaptureSize(1024) == Visualizer.SUCCESS)
                    check(meter.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS) == Visualizer.SUCCESS)
                    check(meter.setEnabled(true) == Visualizer.SUCCESS)
                    val values = Visualizer.MeasurementPeakRms()
                    track.play()
                    val levels = mutableListOf<Int>()
                    val wave = ByteArray(1024)
                    var maxPower = 0
                    Thread.sleep(235)
                    repeat(6) {
                        Thread.sleep(64)
                        if (meter.getMeasurementPeakRms(values)==Visualizer.SUCCESS) levels.add(values.mRms)
                        if (meter.getWaveForm(wave)==Visualizer.SUCCESS) {
                            val power = wave.sumOf { b -> (b.toInt() and 255) * 1.0 }/wave.size
                            maxPower = max(maxPower,wave.maxOf { b -> abs((b.toInt() and 255)-power).toInt() })
                        }
                    }
                    Log.i("ADK-probe", "$label route=${track.routedDevice?.type} RMS_mB=$levels wave=$maxPower position=${track.playbackHeadPosition}")
                    Thread.sleep(120)
                    return levels.maxOrNull() ?: -9600
                } finally { meter.release() }
            } finally { track.release() }
        }
        val base = probe("reference")
        val book = SessionBook()
        val effects = SystemEffects { }
        try {
            val p = Profile(preampDb = -6f, spatial = true)
            val state = effects.reconcile(true, book, queryCapabilities(), p, mix = true)
            Log.i("ADK-probe","mode=${state.phase} bands=${state.readback.byFrequency} gain=${state.preampDb}")
            assertEquals(EffectPhase.CONFIRMED,state.phase)
            assertEquals(0,state.session?.id)
            assertNull(state.preampDb)
            assertFalse(state.spatialVerified)
            assertTrue(state.readback.byFrequency.values.all { it == -600 })
            val result = probe("revised-mix")
            assertTrue("Measurement unavailable",base > -9000)
            assertTrue("Signal lost",result > base-2000 && result > -9300)
        } finally { effects.release() }
    }

    @Test fun automaticReturn() = runBlocking {
        assumeTrue(!useSamsungSoundPanel(android.os.Build.MODEL))
        assumeTrue(InstrumentationRegistry.getArguments().getString("playProbe") == "yes")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp
        awaitIdle(app.getSystemService(AudioManager::class.java)!!)
        val c = AudioController(app)
        try {
            c.monitor(true)
            c.configure(true,Profile(preampDb = -8f, spatial = true))
            withTimeout(3500) { c.routes.first { it.single != null } }
            c.requestMix(true)
            val status = withTimeout(3500) { c.mixMode.first { it != MixMode.OFF } }
            Log.i("ADK-probe","trial=$status readback=${c.state.value.readback.byFrequency}")
            assertEquals(MixMode.TESTING,status)
            val start = android.os.SystemClock.elapsedRealtime()
            withTimeout(17500) { c.mixMode.first { it == MixMode.OFF } }
            withTimeout(1000) { c.state.first { it.session?.id != 0 } }
            val elapsed = android.os.SystemClock.elapsedRealtime()-start
            Log.i("ADK-probe","auto return after $elapsed ms. Session=${c.state.value.session?.id}")
            assertTrue(elapsed in 13000..17000)
            c.requestMix(true)
            withTimeout(3000) { c.mixMode.first { it == MixMode.TESTING } }
            c.cancelPendingMix()
            withTimeout(1000) { c.mixMode.first { it == MixMode.OFF } }
            withTimeout(1000) { c.state.first { it.session?.id != 0 } }
            Log.i("ADK-probe","cancelled on leaving")
        } finally { c.monitor(false) }
        Unit
    }
}
