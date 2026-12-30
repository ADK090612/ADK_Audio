package com.adk.audio.data

import kotlin.math.log10
import kotlin.math.roundToInt

// Eröz (2014), Table 2. Historical 125 Hz–4 kHz octave RT in ms and first arrival range.
// Wembley remains a stylistic preset, without a claimed measurement or arrival time.
enum class Venue(val key: String, val arrival: IntRange?, vararg milliseconds: Int) {
    VIENNA("vienna", 9..12, 2400, 2200, 2100, 2000, 1900, 1600),
    BOSTON("boston", 7..15, 2200, 2000, 1800, 1800, 1700, 1500),
    AMSTERDAM("amsterdam", 9..21, 2200, 2200, 2100, 1900, 1800, 1600),
    SCALA("scala", 12..15, 1500, 1400, 1300, 1200, 1000, 900),
    MET("met", 18..22, 1800, 1500, 1300, 1100, 1000, 900),
    WEMBLEY("wembley", null, 3200, 3200, 3200, 3200, 2500, 1950);

    val seconds = milliseconds.map { it / 1000.0 }
    val midMs = (milliseconds[2] + milliseconds[3]) / 2
    val plan: ReverbPlan = run {
        val gap = arrival?.let { (it.first + it.last + 1) / 2 } ?: 42
        // A decay envelope over the first gap, not a wall absorption measurement.
        val retained = seconds.map { kotlin.math.exp(-6 * kotlin.math.ln(10.0) * gap / (1000 * it)) }
        RoomAcoustics.project(seconds, retained, gap)
    }
    val decayMs get() = plan.decayMs
    val hfRatio get() = plan.hfRatio

    companion object {
        fun find(key: String) = entries.firstOrNull { it.key == key }
        // A send amplitude control with a conservative ceiling. Zero releases the effect.
        fun sendMb(intensity: Int) = if (intensity <= 0) -9000 else
            (2000.0 * log10(intensity.coerceAtMost(100) / 100.0)).roundToInt() - 600
    }
}
