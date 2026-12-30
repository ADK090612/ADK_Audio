package com.adk.audio

import android.media.*
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import com.adk.audio.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Zero PCM and zero track volume. No focus, routing, capture or saved-state changes. */
class AudioTransitionTest {
    private val profile = Profile(autoGain = false, preampDb = -8f,
        levels = Levels(GraphicBands.centers.mapIndexed { i, f -> f to if (i % 2 == 0) 350 else -650 }.toMap()))

    private fun idle() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = checkNotNull(app.getSystemService(AudioManager::class.java))
        repeat(30) { if (!manager.isMusicActive) return; Thread.sleep(100) }
        assumeFalse("User media is active", manager.isMusicActive)
    }

    private fun track(mask: Int, rate: Int = 48000, session: Int = 0): AudioTrack {
        val count = rate / 2 * Integer.bitCount(mask)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(mask).build())
            .setSessionId(session).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(count * 2)
            .build().also {
                assertEquals(AudioTrack.SUCCESS, it.setVolume(0f))
                assertEquals(count, it.write(ShortArray(count), 0, count))
                assertEquals(AudioTrack.SUCCESS, it.setLoopPoints(0, rate / 2, -1))
                it.play()
            }
    }

    private fun checked(result: EqualizerState) {
        assertEquals(EffectPhase.CONFIRMED, result.phase)
        assertTrue(result.enabled && result.control)
        assertEquals(GraphicBands.plan(profile.levels).levels, result.readback)
        assertEquals(profile.preampDb, checkNotNull(result.preampDb), .05f)
        assertNull(result.spatialError)
        assertTrue(result.verifiedChannels in 1..32)
    }

    private fun note(text: String) {
        Log.i("ADK-transition", text)
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply { putString("stream", text+"\n") })
    }

    private fun control(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        idle()
        val thread = HandlerThread("ADK transition test").apply { start() }
        try { withContext(Handler(thread.looper).asCoroutineDispatcher(), block) }
        finally { thread.quitSafely(); thread.join(2000) }
    }

    @Test fun sameSessionSurvivesChannelAndSampleRateChanges() = control {
        assumeTrue(Build.VERSION.SDK_INT >= 32)
        var track: AudioTrack? = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(checkNotNull(track).audioSessionId, "test", local = true)
        val started = SystemClock.elapsedRealtime()
        val ten = TenBandEffect(session, profile)
        try {
            val handle = ten.effect.id
            checked(ten.reconcile(EqualizerState(session = session), profile, true, null))
            note("initialAttachAndVerifyMs=${SystemClock.elapsedRealtime()-started}")
            val formats = listOf(
                AudioFormat.CHANNEL_OUT_5POINT1 to 48000,
                AudioFormat.CHANNEL_OUT_7POINT1POINT4 to 48000,
                AudioFormat.CHANNEL_OUT_STEREO to 44100,
                AudioFormat.CHANNEL_OUT_STEREO to 96000,
                AudioFormat.CHANNEL_OUT_STEREO to 48000)
            for ((mask, rate) in formats) {
                track?.stop(); track?.release(); track = null
                track = track(mask, rate, session.id)
                for (settle in listOf(0L, 24L, 64L, 128L)) {
                    delay(settle)
                    val started = SystemClock.elapsedRealtime()
                    val state = ten.reconcile(EqualizerState(session = session), profile, true, null)
                    checked(state)
                    assertEquals(handle, ten.effect.id)
                    note("inputChannels=${Integer.bitCount(mask)} rate=$rate engineChannels=${state.verifiedChannels} reconcileMs=${SystemClock.elapsedRealtime()-started}")
                }
            }
        } finally {
            ten.effect.dispose()
            track?.stop(); track?.release()
        }
    }

    @Test fun nativeResetIsRepairedInTheSameReconcile() = control {
        val track = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(track.audioSessionId, "test", local = true)
        val ten = TenBandEffect(session, profile)
        try {
            checked(ten.reconcile(EqualizerState(session = session), profile, true, null))
            val handle = ten.effect.id
            val channels = ten.effect.channelCount
            for (ch in 0 until channels) {
                ten.effect.setInputGainbyChannel(ch, 0f)
                ten.effect.setPreEqByChannelIndex(ch, DynamicsProcessing.Eq(true, false, 10))
                ten.effect.setPostEqByChannelIndex(ch, DynamicsProcessing.Eq(true, true, 10))
            }
            checked(ten.reconcile(EqualizerState(session = session), profile, true, null))
            assertEquals(handle, ten.effect.id)
            for (ch in 0 until ten.effect.channelCount) assertFalse(ten.effect.getPostEqByChannelIndex(ch).isEnabled)
        } finally { ten.effect.dispose(); track.stop(); track.release() }
    }

    @Test fun fallbackAttenuationSurvivesSameSessionFormatChanges() = control {
        val caps = checkNotNull(queryCapabilities()).copy(dynamics = false)
        assumeTrue(caps.eq)
        var track: AudioTrack? = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(checkNotNull(track).audioSessionId, "test", local = true)
        val effects = SystemEffects { }
        val book = SessionBook()
        try {
            for ((mask, rate) in listOf(AudioFormat.CHANNEL_OUT_STEREO to 48000,
                AudioFormat.CHANNEL_OUT_5POINT1 to 48000, AudioFormat.CHANNEL_OUT_STEREO to 44100)) {
                track?.stop(); track?.release(); track = null
                track = track(mask, rate, session.id)
                delay(80)
                val state = effects.reconcile(true, book, caps, profile, target = session, stage = null)
                assertEquals(EffectPhase.CONFIRMED, state.phase)
                assertTrue(state.enabled && state.control)
                assertEquals(-8f, checkNotNull(state.preampDb), .06f)
                assertNull(state.preampError)
                assertTrue(state.verifiedChannels in 1..32)
            }
        } finally { effects.release(); track?.stop(); track?.release() }
    }

    @Test fun manualAttenuationFailureUsesSafeBandsAndRecovers() = control {
        val caps = checkNotNull(queryCapabilities()).copy(dynamics = false)
        assumeTrue(caps.eq)
        val track = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(track.audioSessionId, "test", local = true)
        val effects = SystemEffects { }
        var takeover: DynamicsProcessing? = null
        try {
            val book = SessionBook()
            val before = effects.reconcile(true, book, caps, profile, target = session, stage = null)
            assertEquals(EffectPhase.CONFIRMED, before.phase)
            assertEquals(-8f, checkNotNull(before.preampDb), .06f)
            takeover = DynamicsProcessing(1, session.id, DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                false, 0, false, 0, false, 0, false).build())
            assertTrue(takeover.hasControl())
            takeover.turnOn()
            val safe = effects.reconcile(true, book, caps, profile, target = session, stage = null)
            assertEquals(EffectPhase.CONFIRMED, safe.phase)
            assertNotNull(safe.preampError)
            assertNull(safe.preampDb)
            assertTrue(safe.limited && safe.needsRecovery())
            assertTrue(safe.readback.byFrequency.values.all { it <= 0 })
            assertFalse(effects.preview(profile, GraphicBands.centers.first(), 500))
            takeover.dispose(); takeover = null
            val restored = effects.reconcile(true, book, caps, profile, target = session, stage = null)
            assertEquals(EffectPhase.CONFIRMED, restored.phase)
            assertEquals(before.readback, restored.readback)
            assertEquals(-8f, checkNotNull(restored.preampDb), .06f)
            assertNull(restored.preampError)
        } finally { takeover?.dispose(); effects.release(); track.stop(); track.release() }
    }
}
