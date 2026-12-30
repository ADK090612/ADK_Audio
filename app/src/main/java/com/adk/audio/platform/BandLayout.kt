package com.adk.audio.platform

import com.adk.audio.data.Levels
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Frequencies use the same mHz unit as android.media.audiofx.Equalizer. */
object GraphicBands {
    val centers = listOf(31250, 62500, 125000, 250000, 500000,
        1000000, 2000000, 4000000, 8000000, 16000000)
    // The platform expects upper edges (Hz), not the nominal labels on the sliders.
    val edges = centers.zipWithNext { a, b -> sqrt(a.toDouble()*b).toFloat()/1000f } + 20000f
    const val MIN = -1500
    const val MAX = 1500

    fun plan(saved: Levels): BandPlan {
        val data = saved.byFrequency
        if (data.isEmpty() || data.keys.all { it in centers }) return planBands(centers, MIN, MAX, saved)
        // The initial S24 layout saved edited bands only. Fill unchanged neighbours with 0 dB.
        val old = listOf(60000,230000,910000,3600000,14000000)
        val input = if (data.keys.all { it in old }) old.associateWith { data[it] ?: 0 } else data
        return planBands(centers, MIN, MAX, resample(Levels(input), centers)).copy(limited = true)
    }

    fun resample(levels: Levels, target: List<Int>): Levels {
        val map = levels.byFrequency.toSortedMap()
        if (map.isEmpty()) return Levels()
        return Levels(target.associateWith { f ->
            val l = map.keys.lastOrNull { it <= f } ?: map.firstKey()
            val r = map.keys.firstOrNull { it >= f } ?: map.lastKey()
            val t = if (l == r) 0.0 else ln(f.toDouble()/l)/ln(r.toDouble()/l)
            (map.getValue(l) + (map.getValue(r) - map.getValue(l))*t).roundToInt()
        })
    }

    /** Project a ten-band edit onto a device layout without feeding the projection back to storage.
     * Each source contributes to its two nearest log-frequency neighbours on a coarser layout.
     * Normalising per destination preserves flat curves, including the first and last bands. */
    fun forDevice(saved: Levels, target: List<Int>, low: Int, high: Int): BandPlan {
        require(target.size in 1..128 && target.all { it > 0 } && target.distinct().size == target.size)
        if (saved.byFrequency.keys.any { it !in centers } && saved.byFrequency.keys.all { it in target }) {
            return planBands(target, low, high, saved)
        }
        val source = plan(saved)
        val projected = when {
            target == centers -> source.levels
            target.size >= centers.size -> resample(source.levels, target)
            else -> {
                val sorted = target.sorted()
                val sums = DoubleArray(sorted.size)
                val weights = DoubleArray(sorted.size)
                fun add(i: Int, weight: Double, mb: Int) {
                    sums[i] += weight * mb
                    weights[i] += weight
                }
                for ((f, mb) in source.levels.byFrequency) {
                    val right = sorted.indexOfFirst { it >= f }
                    when (right) {
                        -1 -> add(sorted.lastIndex, 1.0, mb)
                        0 -> add(0, 1.0, mb)
                        else -> {
                            val left = sorted[right - 1].toDouble()
                            val t = ln(f / left) / ln(sorted[right] / left)
                            add(right - 1, 1 - t, mb)
                            add(right, t, mb)
                        }
                    }
                }
                val levels = sorted.indices.associate { i ->
                    sorted[i] to if (weights[i] > 0) (sums[i] / weights[i]).roundToInt()
                        else resample(source.levels, listOf(sorted[i])).byFrequency.getValue(sorted[i])
                }
                Levels(levels)
            }
        }
        val bounded = planBands(target, low, high, projected)
        return bounded.copy(limited = bounded.limited || source.limited || centers != target)
    }

    fun adjust(saved: Levels, frequency: Int, mb: Int): Levels {
        require(frequency in centers)
        return plan(saved).levels.with(frequency, mb.coerceIn(MIN, MAX))
    }

    fun preview(levels: Levels): EqualizerState {
        val plan = plan(levels)
        return EqualizerState(low = MIN, high = MAX, readback = plan.levels, limited = plan.limited)
    }
}
