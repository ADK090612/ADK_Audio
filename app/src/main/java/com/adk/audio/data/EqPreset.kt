package com.adk.audio.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.adk.audio.platform.GraphicBands

/** Snapshot of the editable ten bands. No output identity, session or room settings. */
@Entity(tableName = "eq_presets")
data class EqPreset(
    @PrimaryKey val name: String,
    val levels: Levels,
    val autoGain: Boolean,
    val preampDb: Float,
    val curveId: String?
) {
    init {
        require(name.isNotBlank() && name == name.trim() && name.length <= 48 && name.none(Char::isISOControl))
        require(levels.byFrequency.keys == GraphicBands.centers.toSet())
        require(levels.byFrequency.values.all { it in GraphicBands.MIN..GraphicBands.MAX })
        require(preampDb in -24f..6f && (curveId == null || autoGain && EarphoneCatalog.find(curveId) != null))
    }

    internal val curve get() = curveId?.let(EarphoneCatalog::find)

    fun applyManual(p: Profile): Profile {
        check(curveId == null)
        return p.copy(levels = levels, autoGain = autoGain, preampDb = preampDb)
    }

    fun tuning(): EarphoneTuning {
        val baseline = checkNotNull(curve)
        return EarphoneTuning(baseline.id, Levels(levels.byFrequency.filter { (hz, mb) ->
            baseline.correction.byFrequency[hz] != mb
        }))
    }

    /** Transfer the user's deviations from the old model's reference, once. */
    internal fun adapt(label: String, target: EarphoneCurve): Pair<EqPreset, Boolean> {
        val old = curve?.correction?.byFrequency.orEmpty()
        val base = target.correction.byFrequency
        var limited = false
        val mapped = GraphicBands.centers.associateWith { f ->
            val mb = levels.byFrequency.getValue(f) - (old[f] ?: 0) + base.getValue(f)
            val bounded = mb.coerceIn(GraphicBands.MIN, GraphicBands.MAX)
            if (bounded != mb) limited = true
            bounded
        }
        return EqPreset(label, Levels(mapped), true, 0f, target.id) to limited
    }

    companion object {
        fun capture(name: String, profile: Profile, tuning: EarphoneTuning?): EqPreset {
            val p = tuning?.applyTo(profile) ?: profile
            return EqPreset(name.trim(), GraphicBands.plan(p.levels).levels, p.autoGain,
                if (p.autoGain) 0f else p.preampDb, tuning?.curveId)
        }

        fun uniqueName(label: String, taken: Collection<String>): String {
            val first = label.trim().take(48).trimEnd()
            if (taken.none { it.equals(first, true) }) return first
            var n = 2
            while (true) {
                val suffix = " ($n)"
                val next = first.take(48 - suffix.length).trimEnd() + suffix
                if (taken.none { it.equals(next, true) }) return next
                n++
            }
        }
    }
}
