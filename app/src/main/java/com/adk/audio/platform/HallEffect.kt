package com.adk.audio.platform

import android.media.audiofx.AudioEffect
import android.media.audiofx.EnvironmentalReverb
import com.adk.audio.data.Profile
import com.adk.audio.data.ReverbPlan
import com.adk.audio.data.Venue
import com.adk.audio.data.RoomSource

enum class HallStatus { OFF, WAITING, UNSUPPORTED, NO_CONTROL, FAILED, CONFIRMED }

data class HallState(val status: HallStatus = HallStatus.OFF, val decayMs: Int? = null,
    val hfRatio: Int? = null, val sendMb: Int? = null, val hfMb: Int? = null, val earlyMs: Int? = null)

/** Android's auxiliary effects need a cooperating player's send. Accept only a verified insert. */
internal class HallEffect(private val changed: (Boolean) -> Unit) {
    private var effect: EnvironmentalReverb? = null
    private var sessionId: Int? = null
    private var target: Pair<ReverbPlan,Int>? = null

    private var earlySupported = true

    private fun matches(r: EnvironmentalReverb.Settings, plan: ReverbPlan, send: Int) =
        r.decayTime == plan.decayMs && r.decayHFRatio.toInt() == plan.hfRatio &&
            r.roomLevel.toInt() == send && r.diffusion.toInt() == plan.diffusion &&
            r.density.toInt() == plan.density && r.roomHFLevel.toInt() == plan.roomHfMb &&
            r.reverbLevel.toInt() == -200

    // Some implementations expose the early pair as no-ops. Only report an exact readback.
    private fun early(e: EnvironmentalReverb, plan: ReverbPlan) {
        if (!earlySupported) return
        val before = e.properties
        earlySupported = runCatching {
            e.reflectionsDelay = plan.delayMs
            e.reflectionsLevel = plan.earlyMb.toShort()
            e.reflectionsDelay == plan.delayMs && e.reflectionsLevel.toInt() == plan.earlyMb
        }.getOrDefault(false)
        if (!earlySupported && e.hasControl()) {
            val after = e.properties
            if (before.reflectionsDelay != after.reflectionsDelay) e.reflectionsDelay = before.reflectionsDelay
            if (before.reflectionsLevel != after.reflectionsLevel) e.reflectionsLevel = before.reflectionsLevel
        }
    }

    fun release() {
        val e = effect
        effect = null
        sessionId = null
        target = null
        earlySupported = true
        e?.dispose()
    }

    fun reconcile(on: Boolean, session: Session?, caps: Capabilities?, p: Profile, write: Boolean,
        stage: StereoStage?): HallState {
        val status = when {
            !p.hallEnabled || p.wet <= 0 -> HallStatus.OFF
            !on -> HallStatus.UNSUPPORTED
            caps?.reverb == false -> HallStatus.UNSUPPORTED
            session == null || session.id <= 0 -> HallStatus.WAITING
            else -> null
        }
        if (status != null || session?.id != sessionId) release()
        if (status != null) return HallState(status)
        val venue = if (p.customRoom) {
            p.room.predict(RoomSource.from(p)).plan
        } else Venue.find(p.venueId)?.plan ?: run { release(); return HallState(HallStatus.FAILED) }
        // Only compensate distance after the post-EQ pair has been verified.
        val send = venue.sendMb(p.wet, stage?.distanceRatio ?: 1.0)
        return try {
            val e = effect ?: EnvironmentalReverb(0, requireNotNull(session).id).also { engine ->
                effect = engine
                sessionId = session.id
                check(engine.descriptor.connectMode == AudioEffect.EFFECT_INSERT)
                engine.rearmOnAttach(session.id)
                engine.setControlStatusListener { source, control ->
                    if (source === effect) { target = null; changed(control) }
                }
                engine.setEnableStatusListener { source, _ -> if (source === effect) changed(false) }
            }
            if (!e.hasControl()) return HallState(HallStatus.NO_CONTROL)
            if (write) {
                // A decoder can reset the native parameters without changing
                // session or control. Invalidate the cache before diffing, and
                // restore this insert in place instead of dropping the tail.
                target?.let { (plan, level) ->
                    val actual = e.properties
                    if (!matches(actual, plan, level) || earlySupported &&
                        (actual.reflectionsDelay != plan.delayMs || actual.reflectionsLevel.toInt() != plan.earlyMb))
                        target = null
                }
                val previous = target
                val old = previous?.first
                if (previous == null || old != venue || previous.second != send) {
                    if (previous == null || send < previous.second) e.roomLevel = send.toShort()
                    if (old?.decayMs != venue.decayMs) e.decayTime = venue.decayMs
                    if (old?.hfRatio != venue.hfRatio) e.decayHFRatio = venue.hfRatio.toShort()
                    if (old?.roomHfMb != venue.roomHfMb) e.roomHFLevel = venue.roomHfMb.toShort()
                    if (old?.delayMs != venue.delayMs || old.earlyMb != venue.earlyMb) early(e, venue)
                    if (old?.diffusion != venue.diffusion) e.diffusion = venue.diffusion.toShort()
                    if (old?.density != venue.density) e.density = venue.density.toShort()
                    if (old == null) e.reverbLevel = -200
                    if (previous != null && send > previous.second) e.roomLevel = send.toShort()
                    target = venue to send
                }
                e.turnOn()
            }
            val r = e.properties
            check(e.hasControl() && e.enabled && matches(r, venue, send))
            HallState(HallStatus.CONFIRMED, r.decayTime, r.decayHFRatio.toInt(), r.roomLevel.toInt(),
                r.roomHFLevel.toInt(), r.reflectionsDelay.takeIf {
                    earlySupported && venue.earlyMb > -9000 && it == venue.delayMs && r.reflectionsLevel.toInt() == venue.earlyMb
                })
        } catch (_: RuntimeException) {
            release()
            HallState(HallStatus.FAILED)
        }
    }
}
