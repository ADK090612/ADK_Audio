package com.adk.audio.platform

import com.adk.audio.data.Levels

/** Cache only a complete write to the current native channel layout. */
internal class ChannelEqWriter {
    private var channels = 0
    private var prior: Levels? = null
    private var gain: Float? = null
    val ready get() = prior != null
    fun guardFor(db: Float) = minOf(gain ?: db, db)

    // A playback callback can precede a complete reset of the insert. Restore
    // missing attenuation before the much slower per-band verification. Never
    // increase gain here, even if the previously applied profile had a boost.
    fun protectInput(count: Int, read: (Int) -> Float, input: (Int, Float) -> Unit) {
        val guard = gain ?: return
        if (!ready || count != channels || guard >= 0f) return
        for (ch in 0 until count) {
            val actual = read(ch)
            if (!actual.isFinite() || actual > guard + .05f) input(ch, guard)
        }
    }

    /** The public constructor already checked every parameter in its supplied config. */
    fun seed(count: Int, levels: Levels, db: Float) {
        require(count in 1..32 && db.isFinite() && levels.byFrequency.keys == GraphicBands.centers.toSet())
        channels = count
        prior = levels
        gain = db
    }

    fun invalidate() {
        channels = 0
        prior = null
        // Retain the conservative gain after partial writes. Never relax it before EQ.
    }

    fun write(count: Int, levels: Levels, db: Float,
              input: (Int, Float) -> Unit, band: (Int, Int, Int) -> Unit,
              whole: ((Int) -> Unit)? = null) {
        require(count in 1..32 && db.isFinite())
        require(levels.byFrequency.keys == GraphicBands.centers.toSet())
        val full = channels != count || prior == null
        val guard = guardFor(db)
        try {
            if (full || gain == null || db < checkNotNull(gain)) {
                for (ch in 0 until count) input(ch, guard)
                gain = guard
            }
            if (full && whole != null) for (ch in 0 until count) whole(ch)
            else GraphicBands.centers.forEachIndexed { index, frequency ->
                val value = levels.byFrequency.getValue(frequency)
                if (full || prior?.byFrequency?.get(frequency) != value)
                    for (ch in 0 until count) band(ch, index, value)
            }
            if (db > guard) for (ch in 0 until count) input(ch, db)
            channels = count
            prior = levels
            gain = db
        } catch (failure: RuntimeException) {
            invalidate()
            throw failure
        }
    }
}
