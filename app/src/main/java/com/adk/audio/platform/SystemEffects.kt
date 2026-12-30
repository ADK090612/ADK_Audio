package com.adk.audio.platform

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import kotlin.math.abs

internal fun queryCapabilities(): Capabilities? = runCatching {
    val effects = AudioEffect.queryEffects() ?: return null
    val types = effects.map { it.type }
    Capabilities(AudioEffect.EFFECT_TYPE_EQUALIZER in types,
        AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING in types,
        AudioEffect.EFFECT_TYPE_BASS_BOOST in types, effects.size,
        effects.any { it.type == AudioEffect.EFFECT_TYPE_ENV_REVERB && it.connectMode == AudioEffect.EFFECT_INSERT })
}.getOrNull()

// S24 can keep an enabled effect module after its controller process exits.
// A replacement handle can report enabled while AudioFlinger still shows the
// new client as disabled. Re-arm once, only on an owned positive-session insert.
internal fun AudioEffect.rearmOnAttach(sessionId: Int) {
    if (sessionId <= 0 || !useSamsungSoundPanel(android.os.Build.MODEL) || !hasControl() || !enabled) return
    if (setEnabled(false) == AudioEffect.SUCCESS) turnOn()
}

internal fun AudioEffect.turnOn() {
    if (!enabled) {
        val result = setEnabled(true)
        check(result == AudioEffect.SUCCESS) { "setEnabled($result)" }
    }
}

internal fun AudioEffect.dispose() {
    runCatching { setControlStatusListener(null); setEnableStatusListener(null) }
    runCatching { if (hasControl() && enabled) setEnabled(false) }
    runCatching { release() }
}

/** All calls and callbacks use the audio-control looper. No audio is captured. */
internal class SystemEffects(private val changed: (Boolean) -> Unit) {
    private var ten: TenBandEffect? = null
    private var fallbackReason: String? = null
    private var equalizer: Equalizer? = null
    private var dynamics: DynamicsProcessing? = null
    private var attached: Session? = null
    private var lastTarget: Levels? = null
    private var layout = emptyList<Int>()
    private var minMb = 0
    private var maxMb = 0

    fun release() {
        attached = null
        ten?.effect?.dispose()
        ten = null
        fallbackReason = null
        lastTarget = null
        layout = emptyList()
        equalizer?.dispose()
        equalizer = null
        dynamics?.dispose()
        dynamics = null
    }

    private fun observe(effect: AudioEffect) {
        effect.setControlStatusListener { engine, control ->
            if (engine === equalizer || engine === dynamics || engine === ten?.effect) changed(control)
        }
        effect.setEnableStatusListener { engine, _ ->
            if (engine === equalizer || engine === dynamics || engine === ten?.effect) changed(false)
        }
    }

    private fun gain(session: Session, db: Float, write: Boolean): Float? {
        require(session.id > 0)
        if (db == 0f && write) {
            dynamics?.dispose()
            dynamics = null
            return null
        }
        if (db == 0f && dynamics == null) return null
        val effect = dynamics ?: run {
            check(write)
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                false, 0, false, 0, false, 0, false
            ).build()
            DynamicsProcessing(0, session.id, config).also { dynamics = it; observe(it) }
        }
        check(effect.hasControl())
        if (write) {
            effect.setInputGainAllChannelsTo(db)
            effect.turnOn()
        }
        check(effect.enabled && effect.hasControl())
        check(effect.channelCount in 1..32)
        for (i in 0 until effect.channelCount) check(abs(effect.getInputGainByChannelIndex(i) - db) < .06f)
        return db
    }

    fun preview(profile: Profile, frequency: Int, mb: Int): Boolean {
        ten?.let { return it.preview(profile, frequency, mb) }
        val eq = equalizer ?: return false
        if (attached?.id == 0 || layout.isEmpty() || !eq.hasControl() || !eq.enabled) return false
        val graphic = GraphicBands.adjust(profile.levels, frequency, mb)
        val projected = GraphicBands.forDevice(graphic, layout, minMb, maxMb).levels
        val gain = profile.gainFor(graphic, projected)
        val pre = dynamics?.takeIf { it.hasControl() && it.enabled }
        val before = pre?.getInputGainByChannelIndex(0)
        // Defer the first auto boost until commit when no attenuation stage exists yet.
        if (profile.autoGain && gain < 0f && before == null) return false
        if (before != null && gain < before) pre.setInputGainAllChannelsTo(gain)
        layout.forEachIndexed { index, center ->
            val band = index.toShort()
            val value = projected.byFrequency.getValue(center).toShort()
            if (eq.getBandLevel(band) != value) eq.setBandLevel(band, value)
        }
        if (before != null && gain > before) pre.setInputGainAllChannelsTo(gain)
        return true
    }

    fun channelCountChanged(before: Int): Boolean {
        val processor = ten ?: return false
        return runCatching { processor.effect.channelCount != before }.getOrDefault(true)
    }

    fun reconcile(
        requested: Boolean, sessions: SessionBook, caps: Capabilities?, profile: Profile, write: Boolean = true,
        mix: Boolean = false, target: Session? = sessions.active, stage: StereoStage? = StereoStage.from(profile)
    ): EqualizerState {
        if (mix && useSamsungSoundPanel(android.os.Build.MODEL)) {
            release()
            return EqualizerState(phase = EffectPhase.UNSUPPORTED)
        }
        val session = if (mix) Session.OutputMix else target
        val base = EqualizerState(session = session, sessions = sessions.count)
        if (!requested || session == null || session.id != attached?.id) release()
        if (!requested) return base
        if (session == null) return base.copy(phase = EffectPhase.WAITING)
        if (session.id <= 0 && !mix) return base.copy(phase = EffectPhase.UNSUPPORTED)
        attached = session
        if (!mix && caps?.dynamics != false && equalizer == null && fallbackReason == null) {
            try {
                val processor = ten ?: TenBandEffect(session, profile).also {
                    ten = it
                    it.effect.rearmOnAttach(session.id)
                    observe(it.effect)
                }
                return processor.reconcile(base, profile, write, stage)
            } catch (e: RuntimeException) {
                ten?.effect?.dispose()
                ten = null
                fallbackReason = e.message?.takeIf { it.startsWith("setEnabled(") } ?: e.javaClass.simpleName
            }
        }
        if (caps?.eq == false) return base.copy(phase = EffectPhase.UNSUPPORTED, error = fallbackReason)
        return try {
            val eq = equalizer ?: Equalizer(if (mix) -1 else 0, session.id).also { engine ->
                // A session-zero engine may already be in use by a different equalizer.
                if (mix) {
                    try { check(engine.hasControl() && !engine.enabled) }
                    catch (problem: RuntimeException) { engine.release(); throw problem }
                }
                equalizer = engine
                observe(engine)
            }
            if (!eq.hasControl()) {
                dynamics?.dispose()
                dynamics = null
                return base.copy(phase = EffectPhase.NO_CONTROL, enabled = eq.enabled)
            }
            val count = eq.numberOfBands.toInt()
            require(count in 1..128)
            val range = eq.bandLevelRange
            val low = range[0].toInt()
            val high = range[1].toInt()
            val centers = List(count) { eq.getCenterFreq(it.toShort()) }
            var plan = if (mix) mixBandPlan(profile, centers, low, high)
                else GraphicBands.forDevice(profile.levels, centers, low, high)
            val desiredGain = if (mix) 0f else profile.gainFor(GraphicBands.plan(profile.levels).levels, plan.levels)
            // Establish additional attenuation first. Release it only once the previous boost is gone.
            val oldGain = runCatching { dynamics?.getInputGainByChannelIndex(0) }.getOrNull() ?: 0f
            val beforeWrite = if (write && !mix && desiredGain < 0f) runCatching {
                if (desiredGain < oldGain) gain(session, desiredGain, true)
                else gain(session, oldGain, false) // verify the existing attenuation before boosting
            } else null
            fun writeBands(target: BandPlan) {
                lastTarget = target.levels
                centers.forEachIndexed { i, f ->
                    val value = target.levels.byFrequency.getValue(f).toShort()
                    if (eq.getBandLevel(i.toShort()) != value) eq.setBandLevel(i.toShort(), value)
                }
            }
            if (write) {
                layout = centers
                minMb = low
                maxMb = high
                if (profile.autoGain && beforeWrite?.isFailure == true)
                    plan = mixBandPlan(profile, centers, low, high).copy(limited = true)
                writeBands(plan)
                eq.turnOn()
            }
            val control = eq.hasControl()
            val enabled = eq.enabled
            val pre = runCatching {
                if (mix) null else if (!enabled || !control) {
                    dynamics?.dispose()
                    dynamics = null
                    null
                } else if (beforeWrite != null && beforeWrite.getOrThrow() == desiredGain) desiredGain
                else gain(session, desiredGain, write)
            }
            if (pre.isFailure) {
                // A device can reject the final gain even after the initial control check.
                // Apply the same cut-only projection before releasing the old gain.
                if (write && profile.autoGain && desiredGain < 0f && control && enabled && beforeWrite?.isFailure != true) {
                    plan = mixBandPlan(profile, centers, low, high).copy(limited = true)
                    writeBands(plan)
                }
                dynamics?.dispose()
                dynamics = null
            }
            val actual = Levels(centers.indices.associate { centers[it] to eq.getBandLevel(it.toShort()).toInt() })
            val rounded = lastTarget?.let { roundedByHardware(it, actual) } == true
            val status = when {
                !control -> EffectPhase.NO_CONTROL
                !enabled -> EffectPhase.DISABLED
                actual != lastTarget && !rounded -> EffectPhase.MISMATCH
                else -> EffectPhase.CONFIRMED
            }
            base.copy(phase = status, control = control, enabled = enabled, readback = actual,
                spatialError = if (profile.spatial) "PostEQ" else null,
                low = low, high = high, rounded = rounded, limited = plan.limited, error = fallbackReason, preampDb = pre.getOrNull(),
                preampError = pre.exceptionOrNull()?.javaClass?.simpleName)
        } catch (e: RuntimeException) {
            release()
            val reason = e.message?.takeIf { it.startsWith("setEnabled(") } ?: e.javaClass.simpleName
            base.copy(phase = EffectPhase.FAILED, error = reason)
        }
    }
}
