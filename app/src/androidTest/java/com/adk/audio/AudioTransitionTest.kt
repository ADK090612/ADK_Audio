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
import com.adk.audio.data.Layout
import com.adk.audio.data.RoomSpec
import com.adk.audio.data.SpeakerSetup
import com.adk.audio.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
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

    @Test fun directStereoAtmosRoundTrips() = control {
        assumeTrue(Build.VERSION.SDK_INT >= 32)
        var track: AudioTrack? = track(AudioFormat.CHANNEL_OUT_STEREO, 44100)
        val session = Session(checkNotNull(track).audioSessionId, "test", local = true)
        var replacedAt = 0L
        val ten = TenBandEffect(session, profile) { replacedAt = SystemClock.elapsedRealtime() }
        try {
            val base = EqualizerState(session = session)
            checked(ten.reconcile(base, profile, true, null))
            val handle = ten.effect.id
            repeat(6) { i ->
                track?.stop(); track?.release(); track = null
                val stereo = i % 2 != 0
                val mask = if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_7POINT1POINT4
                track = track(mask, if (stereo) 44100 else 48000, session.id)
                replacedAt = 0L
                val wrapper = ten.effect
                val start = SystemClock.elapsedRealtime()
                val state = ten.reconcile(base, profile, true, null)
                val elapsed = SystemClock.elapsedRealtime() - start
                checked(state)
                assertEquals(handle, ten.effect.id)
                if (stereo && useSamsungSoundPanel(Build.MODEL)) assertSame(wrapper, ten.effect)
                val replaced = if (replacedAt == 0L) "none" else (replacedAt - start).toString()
                note("direct input=${Integer.bitCount(mask)} engine=${state.verifiedChannels} replacementMs=$replaced verifiedMs=$elapsed")
                delay(120)
                checked(ten.reconcile(base, profile, false, null))
            }
        } finally { ten.effect.dispose(); track?.stop(); track?.release() }
    }

    @Test fun controllerFollowsReusedSessionFromPlaybackCallbacks() = control {
        // Other devices can expose a fixed stereo downmix even for 7.1.4 input.
        assumeTrue(Build.VERSION.SDK_INT >= 32 && useSamsungSoundPanel(Build.MODEL))
        val controller = AudioController(InstrumentationRegistry.getInstrumentation().targetContext)
        var track: AudioTrack? = track(AudioFormat.CHANNEL_OUT_STEREO, 44100)
        val id = checkNotNull(track).audioSessionId
        try {
            controller.monitor(true)
            controller.player(track)
            controller.configure(true, profile)
            suspend fun confirmed(count: Int) = withTimeout(4000) {
                controller.state.first { it.session?.id == id && it.phase == EffectPhase.CONFIRMED &&
                    it.verifiedChannels == count }
            }
            checked(confirmed(2))
            // Keep the same session. Do not tell the controller about subsequent tracks.
            for (mask in List(6) { if (it % 2 == 0) AudioFormat.CHANNEL_OUT_7POINT1POINT4 else AudioFormat.CHANNEL_OUT_STEREO }) {
                track?.stop(); track?.release(); track = null
                track = track(mask, session = id)
                val start = SystemClock.elapsedRealtime()
                val channels = Integer.bitCount(mask)
                val state = confirmed(channels)
                note("callback engine=$channels verifiedMs=${SystemClock.elapsedRealtime()-start}")
                checked(state)
                delay(100)
            }
        } finally {
            controller.monitor(false)
            track?.stop(); track?.release()
            withTimeout(4000) { controller.state.first { it.phase == EffectPhase.OFF } }
        }
    }

    @Test fun overlappingMediaSessionsKeepBothEqualized() = control {
        assumeTrue(Build.VERSION.SDK_INT >= 32)
        val first = track(AudioFormat.CHANNEL_OUT_STEREO, 44100)
        var second: AudioTrack? = null
        val book = SessionBook()
        val engines = SessionEngines({ SystemEffects { } }, SystemEffects::release)
        val caps = checkNotNull(queryCapabilities())
        fun sync(): List<EqualizerState> {
            val targets = book.targets
            return engines.reconcile(targets) { i, engine ->
                engine.reconcile(true, book, caps, profile, target = targets[i], stage = null)
            }.also { results ->
                assertEquals(targets, results.map { it.session })
                results.forEach { checked(it) }
            }
        }
        try {
            book.playback(mapOf(first.audioSessionId to 10101))
            sync()
            second = track(AudioFormat.CHANNEL_OUT_7POINT1POINT4)
            book.playback(mapOf(first.audioSessionId to 10101, second.audioSessionId to 10102))
            val start = SystemClock.elapsedRealtime()
            val both = sync()
            assertEquals(2, both.size)
            note("overlap engines=${both.map { it.verifiedChannels }} verifiedMs=${SystemClock.elapsedRealtime()-start}")
            first.stop()
            book.playback(mapOf(second.audioSessionId to 10102))
            assertEquals(second.audioSessionId, sync().single().session?.id)
        } finally { engines.clear(); first.release(); second?.stop(); second?.release() }
    }

    @Test fun resetAttenuationIsRestoredBeforeBandReadback() = control {
        assumeTrue(Build.VERSION.SDK_INT >= 32)
        val track = track(AudioFormat.CHANNEL_OUT_7POINT1POINT4)
        val session = Session(track.audioSessionId, "test", local = true)
        val ten = TenBandEffect(session, profile)
        try {
            val base = EqualizerState(session = session)
            checked(ten.reconcile(base, profile, true, null))
            val count = ten.effect.channelCount
            for (ch in 0 until count) ten.effect.setInputGainbyChannel(ch, 0f)
            val start = SystemClock.elapsedRealtime()
            ten.protectInput()
            note("protected engine=$count guardMs=${SystemClock.elapsedRealtime()-start}")
            checked(ten.reconcile(base, profile, false, null))
        } finally { ten.effect.dispose(); track.stop(); track.release() }
    }

    @Test fun spatialCanBeEnabledAndEditedAfterEqOnlyAttach() = control {
        val track = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(track.audioSessionId, "test", local = true)
        val ten = TenBandEffect(session, profile)
        try {
            val base = EqualizerState(session = session)
            checked(ten.reconcile(base, profile, true, null))
            val id = ten.effect.id
            val spatial = profile.copy(spatial = true)
            val stage = StereoStage(30, 160, 70)
            val first = ten.reconcile(base, spatial, true, stage)
            checked(first)
            assertTrue(first.spatialVerified)
            val upgraded = ten.effect
            assertEquals(id, upgraded.id)
            val edited = ten.reconcile(base, spatial, true, stage.copy(angle = -20))
            checked(edited)
            assertTrue(edited.spatialVerified)
            checked(ten.reconcile(base, profile, true, null))
            assertSame(upgraded, ten.effect)
            for (ch in 0 until ten.effect.channelCount) assertFalse(ten.effect.getPostEqByChannelIndex(ch).isEnabled)
        } finally { ten.effect.dispose(); track.stop(); track.release() }
    }

    @Test fun spatialSurvivesRepeatedStereoAndMultichannelChanges() = control {
        assumeTrue(Build.VERSION.SDK_INT >= 32)
        var track: AudioTrack? = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(checkNotNull(track).audioSessionId, "test", local = true)
        val room = RoomSpec(speakers = SpeakerSetup(Layout.S714, enabled = true))
        val spatial = profile.copy(spatial = true, room = room)
        val stage = StereoStage(0, 185, 70, room)
        val ten = TenBandEffect(session, spatial)
        try {
            val base = EqualizerState(session = session)
            val first = ten.reconcile(base, spatial, true, stage)
            checked(first)
            assertTrue(first.spatialVerified)
            val id = ten.effect.id
            repeat(4) { i ->
                track?.stop(); track?.release(); track = null
                val mask = if (i % 2 == 0) AudioFormat.CHANNEL_OUT_7POINT1POINT4 else AudioFormat.CHANNEL_OUT_STEREO
                track = track(mask, session = session.id)
                val start = SystemClock.elapsedRealtime()
                val state = ten.reconcile(base, spatial, true, stage)
                checked(state)
                assertTrue(state.spatialVerified)
                assertEquals(id, ten.effect.id)
                note("spatial engine=${state.verifiedChannels} verifiedMs=${SystemClock.elapsedRealtime()-start}")
            }
        } finally { ten.effect.dispose(); track?.stop(); track?.release() }
    }

    @Test fun nativeResetIsRepairedInTheSameReconcile() = control {
        val track = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(track.audioSessionId, "test", local = true)
        val ten = TenBandEffect(session, profile.copy(spatial = true))
        try {
            val before = ten.reconcile(EqualizerState(session = session), profile, true, null)
            checked(before)
            assertFalse(ten.resetDetected(before))
            val handle = ten.effect.id
            val channels = ten.effect.channelCount
            for (ch in 0 until channels) {
                ten.effect.setInputGainbyChannel(ch, 0f)
                ten.effect.setPreEqByChannelIndex(ch, DynamicsProcessing.Eq(true, false, 10))
                ten.effect.setPostEqByChannelIndex(ch, DynamicsProcessing.Eq(true, true, 10))
            }
            assertTrue(ten.resetDetected(before))
            checked(ten.reconcile(EqualizerState(session = session), profile, true, null))
            assertEquals(handle, ten.effect.id)
            for (ch in 0 until ten.effect.channelCount) assertFalse(ten.effect.getPostEqByChannelIndex(ch).isEnabled)
        } finally { ten.effect.dispose(); track.stop(); track.release() }
    }

    @Test fun reverbResetIsRepairedWithoutDroppingTheInsert() = control {
        val caps = checkNotNull(queryCapabilities())
        assumeTrue("No insert reverb on this device", caps.reverb)
        val track = track(AudioFormat.CHANNEL_OUT_STEREO)
        val session = Session(track.audioSessionId, "test", local = true)
        val hall = HallEffect { }
        val request = profile.copy(hallEnabled = true, wet = 40)
        try {
            val before = hall.reconcile(true, session, caps, request, true, null)
            assertEquals(HallStatus.CONFIRMED, before.status)
            // Reach our own private handle only to emulate a native parameter reset.
            // No Android hidden API, extra effect client or control transfer is used.
            val field = HallEffect::class.java.getDeclaredField("effect").apply { isAccessible = true }
            val effect = field.get(hall) as android.media.audiofx.EnvironmentalReverb
            val id = effect.id
            effect.roomLevel = -9000
            effect.decayTime = 100
            val repaired = hall.reconcile(true, session, caps, request, true, null)
            assertEquals(HallStatus.CONFIRMED, repaired.status)
            assertEquals(before.decayMs, repaired.decayMs)
            assertEquals(before.sendMb, repaired.sendMb)
            assertEquals(id, (field.get(hall) as android.media.audiofx.EnvironmentalReverb).id)
        } finally { hall.release(); track.stop(); track.release() }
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
