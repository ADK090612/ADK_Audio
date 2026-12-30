package com.adk.audio.platform

import android.media.audiofx.DynamicsProcessing
import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import kotlin.math.abs
import kotlin.math.roundToInt

/** One system effect handles input gain and all ten bands. No double EQ. */
internal class TenBandEffect(session: Session, profile: Profile) {
    private val centers = GraphicBands.centers
    private fun band(index: Int, mb: Int) =
        DynamicsProcessing.EqBand(true, GraphicBands.edges[index], mb / 100f)

    private fun config(profile: Profile, spatial: Boolean): DynamicsProcessing.Config {
        val values = GraphicBands.plan(profile.levels).levels
        val eq = DynamicsProcessing.Eq(true, true, centers.size)
        centers.forEachIndexed { i, frequency -> eq.setBand(i, band(i, values.byFrequency.getValue(frequency))) }
        return DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, centers.size, false, 0, spatial, if (spatial) centers.size else 0, false
        ).setPreferredFrameDuration(32f)
            .setInputGainAllChannelsTo(profile.gainFor(values))
            .setPreEqAllChannelsTo(eq).apply {
                if (spatial) setPostEqAllChannelsTo(postStage(null, 0))
            }.build()
    }

    private var supportsStage = true
    private var current: StereoStage? = null
    private var unknown = true
    private var appliedChannels = 0

    val effect: DynamicsProcessing = run {
        require(session.id > 0)
        val full = config(profile, true)
        try { DynamicsProcessing(0, session.id, full) }
        catch (failure: RuntimeException) {
            // On S24 an existing player can retain an effect after the controlling
            // process exits. The first initialization can fail while reclaiming it.
            val recovered = if (useSamsungSoundPanel(android.os.Build.MODEL))
                runCatching { DynamicsProcessing(0, session.id, full) }.getOrNull() else null
            recovered ?: run {
                supportsStage = false
                DynamicsProcessing(0, session.id, config(profile,false))
            }
        }
    }
    private fun postStage(stage: StereoStage?, ch: Int, channels: Int = 2) =
        DynamicsProcessing.Eq(true, stage != null, centers.size).apply {
            for (i in centers.indices) setBand(i, band(i, stage?.bandMb(ch, i, channels) ?: 0))
        }

    private fun verifyStage(stage: StereoStage?, channels: Int, write: Boolean): String? {
        if (!supportsStage) return if (stage == null) null else "PostEQ"
        val request = stage?.takeIf { it.supports(channels) }
        try {
            val switchingOff = current != null && request == null
            if (write && (unknown || current != request || appliedChannels != channels)) {
                if (request == null) effect.setPostEqAllChannelsTo(postStage(null,0))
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
            if (request == null && !switchingOff && !unknown && current == null)
                return null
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
                effect.setPostEqAllChannelsTo(postStage(null,0))
                // An unconfirmed bypass must not leave one channel coloured.
                for (ch in 0 until channels) check(!effect.getPostEqByChannelIndex(ch).isEnabled)
                current = null
            }
            return failure.javaClass.simpleName
        }
    }
    private var prior: Levels? = null
    private var previousGain: Float? = null

    private fun writeBands(levels: Levels, gain: Float) {
        val expected = levels.byFrequency
        val earlier = previousGain
        // Increase attenuation before boosting, and release it after reducing boosts.
        if (earlier == null || gain < earlier) effect.setInputGainAllChannelsTo(gain)
        centers.forEachIndexed { i, frequency ->
            val value = expected.getValue(frequency)
            if (prior?.byFrequency?.get(frequency) != value)
                effect.setPreEqBandAllChannelsTo(i, band(i, value))
        }
        if (earlier != null && gain > earlier) effect.setInputGainAllChannelsTo(gain)
        if (!effect.enabled) {
            val result = effect.setEnabled(true)
            check(result == 0) { "setEnabled($result)" }
        }
        previousGain = gain
        prior = levels
    }

    // Lightweight in-gesture feedback. The normal commit verifies both channels.
    fun preview(profile: Profile, frequency: Int, mb: Int): Boolean {
        if (prior == null || !effect.hasControl() || !effect.enabled) return false
        val levels = GraphicBands.adjust(profile.levels, frequency, mb)
        return try {
            writeBands(levels, profile.gainFor(levels))
            true
        } catch (e: RuntimeException) {
            prior = null
            previousGain = null
            throw e
        }
    }

    fun reconcile(base: EqualizerState, profile: Profile, write: Boolean, requestedStage: StereoStage?): EqualizerState {
        if (!effect.hasControl()) {
            prior = null
            unknown = true
            previousGain = null
            return base.copy(phase = EffectPhase.NO_CONTROL, enabled = effect.enabled)
        }
        val plan = GraphicBands.plan(profile.levels)
        val expected = plan.levels.byFrequency
        val gain = profile.gainFor(plan.levels)
        val channels = effect.channelCount
        check(channels in 1..32)
        if (write) {
            writeBands(plan.levels, gain)
        }
        val stageError = verifyStage(requestedStage, channels, write)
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
        if (!matched) prior = null
        if (!gainConfirmed) previousGain = null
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
