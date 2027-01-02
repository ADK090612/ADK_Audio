package com.adk.audio.platform

import android.media.audiofx.DynamicsProcessing
import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import kotlin.math.abs
import kotlin.math.roundToInt

/** One system effect handles input gain and all ten bands. No double EQ. */
internal class TenBandEffect(private val session: Session, profile: Profile,
    private val replaced: (DynamicsProcessing) -> Unit = {}) {
    private val centers = GraphicBands.centers
    private fun band(index: Int, mb: Int) =
        DynamicsProcessing.EqBand(true, GraphicBands.edges[index], mb / 100f)

    private fun config(profile: Profile, spatial: Boolean, guard: Float? = null,
                       channels: Int = 2, stage: StereoStage? = null): DynamicsProcessing.Config {
        val values = GraphicBands.plan(profile.levels).levels
        val eq = DynamicsProcessing.Eq(true, true, centers.size)
        centers.forEachIndexed { i, frequency -> eq.setBand(i, band(i, values.byFrequency.getValue(frequency))) }
        return DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, channels,
            true, centers.size, false, 0, spatial, if (spatial) centers.size else 0, false
        ).setPreferredFrameDuration(32f)
            .setInputGainAllChannelsTo(guard ?: profile.gainFor(values))
            .setPreEqAllChannelsTo(eq).apply {
                if (spatial && stage != null) {
                    for (ch in 0 until channels) setPostEqByChannelIndex(ch, postStage(stage, ch, channels))
                } else if (spatial) setPostEqAllChannelsTo(postStage(null, 0))
            }.build()
    }

    private var supportsStage = true
    // The platform writes every band of even a disabled PostEQ, per channel.
    // Allocate it on demand and retain it across subsequent spatial edits.
    private var hasPostEq = profile.spatial
    private var current: StereoStage? = null
    private var unknown = true
    private var appliedChannels = 0

    var effect: DynamicsProcessing = run {
        require(session.id > 0)
        val initial = config(profile, hasPostEq)
        try { DynamicsProcessing(0, session.id, initial) }
        catch (failure: RuntimeException) {
            // On S24 an existing player can retain an effect after the controlling
            // process exits. The first initialization can fail while reclaiming it.
            val recovered = if (useSamsungSoundPanel(android.os.Build.MODEL))
                runCatching { DynamicsProcessing(0, session.id, initial) }.getOrNull() else null
            recovered ?: run {
                hasPostEq = !hasPostEq
                supportsStage = hasPostEq
                DynamicsProcessing(0, session.id, config(profile, hasPostEq))
            }
        }
    }
        private set
    private var configuredChannels = effect.channelCount
    private fun postStage(stage: StereoStage?, ch: Int, channels: Int = 2) =
        DynamicsProcessing.Eq(true, stage != null, centers.size).apply {
            for (i in centers.indices) setBand(i, band(i, stage?.bandMb(ch, i, channels) ?: 0))
        }

    private fun verifyStage(stage: StereoStage?, channels: Int, write: Boolean): String? {
        if (!hasPostEq) return if (stage == null) null else "PostEQ"
        val request = stage?.takeIf { it.supports(channels) }
        try {
            val changed = unknown || current != request || appliedChannels != channels
            if (write && changed) {
                if (request == null) for (ch in 0 until channels)
                    effect.setPostEqByChannelIndex(ch, postStage(null,ch,channels))
                else for (ch in 0 until channels) {
                    val before = current
                    val same = !unknown && channels == appliedChannels && before != null &&
                        centers.indices.all { before.bandMb(ch,it,channels) == request.bandMb(ch,it,channels) }
                    if (!same) effect.setPostEqByChannelIndex(ch,postStage(request,ch,channels))
                }
                current = request
                appliedChannels = channels
                unknown = false
            }
            // A known disabled, neutral stage needs no per-band read on each EQ edit.
            if (request == null && !changed) return null
            for (ch in 0 until channels) {
                val eq = effect.getPostEqByChannelIndex(ch)
                check(eq.isInUse && eq.isEnabled == (request != null) && eq.bandCount == centers.size)
                if (request != null) for (index in centers.indices) {
                    val actual = eq.getBand(index)
                    check(actual.isEnabled && abs(actual.cutoffFrequency - GraphicBands.edges[index]) < .5f &&
                        abs(actual.gain*100 - request.bandMb(ch, index, channels)) <= .5f)
                }
            }
            return null
        } catch (failure: RuntimeException) {
            // Disable every channel if even one write or readback failed.
            unknown = true
            if (effect.hasControl()) {
                val liveChannels = effect.channelCount
                check(liveChannels in 1..32)
                for (ch in 0 until liveChannels) effect.setPostEqByChannelIndex(ch,postStage(null,ch,liveChannels))
                // An unconfirmed bypass must not leave one channel coloured.
                for (ch in 0 until liveChannels) check(!effect.getPostEqByChannelIndex(ch).isEnabled)
                current = null
            }
            return failure.javaClass.simpleName
        }
    }
    private val writer = ChannelEqWriter().apply {
        val levels = GraphicBands.plan(profile.levels).levels
        seed(configuredChannels, levels, profile.gainFor(levels))
    }

    init {
        appliedChannels = configuredChannels
        unknown = false
    }

    fun invalidate() {
        writer.invalidate()
        unknown = true
    }

    fun protectInput() {
        if (effect.hasControl() && effect.enabled)
            writer.protectInput(effect.channelCount, effect::getInputGainByChannelIndex, effect::setInputGainbyChannel)
    }

    // An early reset probe is not a replacement for the final all-channel
    // verification. Avoid blocking the next OPEN on a healthy outgoing insert.
    fun resetDetected(before: EqualizerState): Boolean = runCatching {
        if (before.phase != EffectPhase.CONFIRMED || !writer.ready || unknown ||
            !effect.hasControl() || !effect.enabled) return@runCatching true
        val channels = effect.channelCount
        if (channels != configuredChannels || channels !in 1..32) return@runCatching true
        val gain = before.preampDb ?: return@runCatching true
        for (ch in listOf(0, channels - 1).distinct()) {
            val actualGain = effect.getInputGainByChannelIndex(ch)
            if (!actualGain.isFinite() || abs(actualGain - gain) > .05f) return@runCatching true
            val eq = effect.getPreEqByChannelIndex(ch)
            if (!eq.isInUse || !eq.isEnabled || eq.bandCount != centers.size) return@runCatching true
            for (i in centers.indices) {
                val actual = eq.getBand(i)
                if (!actual.isEnabled || !actual.gain.isFinite() || !actual.cutoffFrequency.isFinite() ||
                    abs(actual.cutoffFrequency - GraphicBands.edges[i]) > .5f ||
                    (actual.gain * 100).roundToInt() != before.readback.byFrequency[centers[i]])
                    return@runCatching true
            }
            if (hasPostEq) {
                val post = effect.getPostEqByChannelIndex(ch)
                if (!post.isInUse || post.isEnabled != (current != null) || post.bandCount != centers.size)
                    return@runCatching true
                val stage = current
                if (stage != null) for (i in centers.indices) {
                    val actual = post.getBand(i)
                    if (!actual.isEnabled || !actual.gain.isFinite() || !actual.cutoffFrequency.isFinite() ||
                        abs(actual.cutoffFrequency - GraphicBands.edges[i]) > .5f ||
                        abs(actual.gain * 100 - stage.bandMb(ch, i, channels)) > .5f)
                        return@runCatching true
                }
            }
        }
        false
    }.getOrDefault(true)

    private fun refreshLayout(profile: Profile, requested: StereoStage?) {
        val old = effect
        check(old.hasControl())
        val count = old.channelCount
        check(count in 1..32)
        val guard = writer.guardFor(profile.gainFor(GraphicBands.plan(profile.levels).levels))
        // The native engine can report a new count while retaining its old DSP arrays.
        // A new public wrapper reinitializes that architecture on the SAME insert.
        // Keep the old client alive and enabled until its fully seeded successor owns it.
        val stage = requested?.takeIf { supportsStage && it.supports(count) }
        var spatial = stage != null || (hasPostEq && count == configuredChannels)
        val next = try {
            DynamicsProcessing(0, session.id, config(profile, spatial, guard, count, stage))
        } catch (failure: RuntimeException) {
            if (spatial == hasPostEq) throw failure
            // If a device rejects an architecture change, retain the last working one.
            spatial = hasPostEq
            val fallback = DynamicsProcessing(0, session.id, config(profile, spatial, guard, count))
            supportsStage = spatial
            fallback
        }
        val actual: Int
        try {
            check(next.hasControl() && next.setEnabled(true) == 0)
            actual = next.channelCount
            check(actual in 1..32)
        } catch (failure: RuntimeException) {
            next.release()
            throw failure
        }
        effect = next
        configuredChannels = actual
        hasPostEq = spatial
        invalidate()
        writer.seed(configuredChannels, GraphicBands.plan(profile.levels).levels, guard)
        current = stage.takeIf { spatial && count == actual }
        appliedChannels = configuredChannels
        unknown = count != actual
        try { replaced(next) }
        finally { runCatching { old.setControlStatusListener(null); old.setEnableStatusListener(null); old.release() } }
    }

    private fun writeBands(levels: Levels, gain: Float, channels: Int) {
        // AllChannels setters cache the construction-time count in the Android wrapper.
        // Explicit indices also reach channels added by a later format change.
        writer.write(channels, levels, gain, effect::setInputGainbyChannel,
            { ch, i, value -> effect.setPreEqBandByChannelIndex(ch, i, band(i, value)) },
            { ch -> effect.setPreEqByChannelIndex(ch, DynamicsProcessing.Eq(true, true, centers.size).apply {
                centers.forEachIndexed { i, f -> setBand(i, band(i, levels.byFrequency.getValue(f))) }
            }) })
        if (!effect.enabled) {
            val result = effect.setEnabled(true)
            check(result == 0) { "setEnabled($result)" }
        }
    }

    // Lightweight in-gesture feedback. The normal commit verifies both channels.
    fun preview(profile: Profile, frequency: Int, mb: Int): Boolean {
        if (!writer.ready || !effect.hasControl() || !effect.enabled || effect.channelCount != configuredChannels) return false
        val levels = GraphicBands.adjust(profile.levels, frequency, mb)
        return try {
            writeBands(levels, profile.gainFor(levels), effect.channelCount)
            true
        } catch (e: RuntimeException) {
            invalidate()
            throw e
        }
    }

    fun reconcile(base: EqualizerState, profile: Profile, write: Boolean, requestedStage: StereoStage?): EqualizerState {
        // Repair a reset or a layout race in the same control turn, without disabling EQ.
        for (attempt in 0..1) {
            try {
                val result = inspect(base, profile, write, requestedStage)
                val repair = result.phase == EffectPhase.MISMATCH || (supportsStage && result.spatialError != null)
                if (!write || attempt == 1 || !repair) {
                    if (write && !repair && result.phase == EffectPhase.CONFIRMED)
                        configuredChannels = result.verifiedChannels
                    return result
                }
                if (effect.channelCount != configuredChannels) refreshLayout(profile, requestedStage)
            } catch (failure: RuntimeException) {
                invalidate()
                if (!write || attempt == 1 || !effect.hasControl()) throw failure
                if (failure is IllegalArgumentException || effect.channelCount != configuredChannels)
                    refreshLayout(profile, requestedStage)
            }
        }
        error("Unreachable")
    }

    private fun inspect(base: EqualizerState, profile: Profile, write: Boolean, requestedStage: StereoStage?): EqualizerState {
        if (!effect.hasControl()) {
            invalidate()
            return base.copy(phase = EffectPhase.NO_CONTROL, enabled = effect.enabled)
        }
        val plan = GraphicBands.plan(profile.levels)
        val expected = plan.levels.byFrequency
        val gain = profile.gainFor(plan.levels)
        var channels = effect.channelCount
        check(channels in 1..32)
        val upgrade = !hasPostEq && supportsStage && requestedStage?.supports(channels) == true
        if (write && upgrade) {
            refreshLayout(profile, requestedStage)
            channels = effect.channelCount
            check(channels in 1..32 && channels == configuredChannels)
        } else if (write && channels != configuredChannels) {
            // Try the public indexed setters first. Many native engines already
            // resized their DSP; rebuilding their architecture would reset EQ
            // and rewrite every parameter before the new format can use it.
            // A stale native layout is rebuilt by the bounded repair above.
            invalidate()
        }
        if (write) {
            writeBands(plan.levels, gain, channels)
        }
        val stageError = verifyStage(requestedStage?.takeIf { it.supports(channels) }, channels, write)
        val levels = mutableMapOf<Int, Int>()
        var matched = true
        var gainConfirmed = true
        for (ch in 0 until channels) {
            val stage = effect.getPreEqByChannelIndex(ch)
            check(stage.isInUse && stage.isEnabled && stage.bandCount == centers.size)
            val actualGain = effect.getInputGainByChannelIndex(ch)
            if (!actualGain.isFinite() || abs(actualGain-gain) > .05f) gainConfirmed = false
            centers.forEachIndexed { i, frequency ->
                val actual = stage.getBand(i)
                check(actual.isEnabled && actual.gain.isFinite() &&
                    abs(actual.cutoffFrequency-GraphicBands.edges[i]) <= .5f)
                val mb = (actual.gain*100).roundToInt()
                if (ch == 0) levels[frequency] = mb
                if (expected[frequency] != mb) matched = false
            }
        }
        if (!matched || !gainConfirmed || effect.channelCount != channels) {
            matched = false
            invalidate()
        }
        val enabled = effect.enabled
        val control = effect.hasControl()
        val phase = when {
            !control -> EffectPhase.NO_CONTROL
            !enabled -> EffectPhase.DISABLED
            !matched || !gainConfirmed -> EffectPhase.MISMATCH
            else -> EffectPhase.CONFIRMED
        }
        return base.copy(phase = phase, control = control, enabled = enabled,
            low = GraphicBands.MIN, high = GraphicBands.MAX, readback = Levels(levels),
            preampDb = gain.takeIf { gainConfirmed && control && enabled },
            preampError = if (gainConfirmed) null else "InputGain", limited = plan.limited,
            spatialVerified = phase == EffectPhase.CONFIRMED && requestedStage?.supports(channels) == true && stageError == null,
            requestedChannels = requestedStage?.requestedChannels ?: 0,
            speakerAttenuationMb = if (phase == EffectPhase.CONFIRMED && stageError == null)
                requestedStage?.takeIf { it.supports(channels) }?.headroomMb(channels) ?: 0 else 0,
            spatialError = stageError,
            verifiedChannels = if (phase == EffectPhase.CONFIRMED) channels else 0)
    }
}
