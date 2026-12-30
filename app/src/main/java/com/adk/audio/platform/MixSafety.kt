package com.adk.audio.platform

import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import kotlin.math.roundToInt

/** The S24 base model muted Apple Music with both DP and stock EQ on session zero. */
internal fun useSamsungSoundPanel(model: String) = model.startsWith("SM-S921", ignoreCase = true)

/** A temporary, route-bound lease. Never restore a session-zero insert from preferences. */
enum class MixMode {
    OFF, TESTING, ON, FAILED;
    val selected get() = this == TESTING || this == ON
}

internal class MixTrial {
    var mode = MixMode.OFF
        private set
    private var output: Output? = null
    private var until = 0L

    fun start(route: Output, now: Long) {
        output = route
        until = now + TIMEOUT_MS
        mode = MixMode.TESTING
    }

    fun valid(route: Output?, now: Long) =
        mode.selected && output == route && (mode == MixMode.ON || now < until)

    fun accept(route: Output?, now: Long) {
        if (mode != MixMode.TESTING) return
        if (valid(route, now)) mode = MixMode.ON else stop()
    }

    fun stop(failed: Boolean = false) {
        output = null
        mode = if (failed) MixMode.FAILED else MixMode.OFF
    }

    companion object { const val TIMEOUT_MS = 15000L }
}

/** Also used when the stock equalizer cannot obtain the auto preamp.
 * Keep the user's ten controls intact. Only the hardware copy uses its coarser centers.
 * Session zero never instantiates DynamicsProcessing, even for a non-zero preamp.
 * A common band offset approximates attenuation. Do not introduce positive gain here. */
internal fun mixBandPlan(profile: Profile, centers: List<Int>, low: Int, high: Int): BandPlan {
    require(low <= 0 && high >= 0 && low < high)
    val graphic = GraphicBands.plan(profile.levels).levels
    val sampled = GraphicBands.forDevice(graphic, centers, GraphicBands.MIN, GraphicBands.MAX).levels.byFrequency
    val offset = (profile.gainFor(graphic) * 100).roundToInt()
    val maxBoost = sampled.values.maxOrNull()?.coerceAtLeast(0) ?: 0
    val trim = minOf(offset, -maxBoost)
    val adjusted = Levels(sampled.mapValues { (_, level) -> level + trim })
    val plan = planBands(centers, low, high, adjusted)
    return plan.copy(limited = plan.limited || trim != offset || centers != GraphicBands.centers)
}
