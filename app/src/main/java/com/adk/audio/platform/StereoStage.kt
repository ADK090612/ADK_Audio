package com.adk.audio.platform

import com.adk.audio.data.RoomSpec
import com.adk.audio.data.Profile
import com.adk.audio.data.RoomSource
import kotlin.math.*

/** Independent post-EQ curves on the existing channels, with optional room speaker placement. */
data class StereoStage(val angle: Int, val cm: Int, val strength: Int, val scene: RoomSpec? = null) {
    val requestedChannels get() = scene?.speakers?.layout?.size ?: 2
    // On Samsung the spatializer can expose its 7.1.4 bus even to a 5.1 player.
    // A single source remains stereo-only. Only an explicit speaker layout has roles.
    fun supports(count: Int) = count == 2 || count == requestedChannels ||
        (scene != null && count == SpeakerField.BUS_CHANNELS)
    private val field by lazy { scene?.let { SpeakerField(it,strength) } }

    companion object {
        fun from(p: Profile): StereoStage? {
            if (!p.spatial || p.amount <= 0) return null
            val source = RoomSource.from(p)
            if (p.room.speakers.enabled)
                return StereoStage(0,source.cm,p.amount.coerceIn(0,100),p.room)
            // Do not extrapolate the free-field level law inside 1 m in a very small room.
            val distance = if (p.hallEnabled && p.wet > 0 && p.customRoom)
                (source.distanceIn(p.room) * 100).roundToInt().coerceAtLeast(100) else source.cm.coerceAtLeast(100)
            // Mirror rear bearings onto the frontal arc. A centred rear source has equal L/R levels.
            val lateral = if (abs(source.angle) <= 90) source.angle else
                if (source.angle > 0) 180 - source.angle else -180 - source.angle
            return StereoStage(lateral.coerceIn(-60, 60), distance, p.amount.coerceIn(0, 100))
        }
    }

    // Brown & Duda (1998), eqs. 3–5. The pole is at 2c/a, so x = omega*a/(2c).
    private fun alpha(degrees: Int) = 1.05 + .95 * cos(PI * degrees / 150.0)
    val distanceRatio by lazy { (cm / 100.0).pow(strength / 100.0) }

    // Compute each L/R difference once, then reuse the quantised pair for write and readback.
    private val offsets by lazy {
        val left = alpha(90 + angle)
        val right = alpha(90 - angle)
        val distance = 2000 * log10(distanceRatio)
        val bands = GraphicBands.centers
        val table = Array(2) { IntArray(bands.size) }
        bands.forEachIndexed { i, frequency ->
            val difference = differenceMb(frequency, left, right)
            table[0][i] = level(min(0.0, difference), distance)
            table[1][i] = level(min(0.0, -difference), distance)
        }
        table
    }

    private fun level(difference: Double, distance: Double) =
        (difference - distance).roundToInt().coerceIn(-2400, 0)

    private fun differenceMb(milliHz: Int, leftAlpha: Double, rightAlpha: Double): Double {
        val x = PI * (milliHz / 1000.0) * .0875 / 343.0
        // The pole cancels in the L/R ratio. Normalise the louder side to unity
        // so the centred position adds no common spectral tilt or positive gain.
        val left = 1.0 + (leftAlpha * x).pow(2)
        val right = 1.0 + (rightAlpha * x).pow(2)
        return 1000 * log10(left / right) * (strength / 100.0)
    }

    internal fun headroomMb(channels: Int) = field?.pad(channels) ?: 0

    internal fun bandMb(channel: Int, index: Int, channels: Int = 2): Int {
        require(supports(channels) && channel in 0 until channels)
        return field?.gain(channel,index,channels) ?: offsets[channel][index]
    }

    fun offsetMb(channel: Int, milliHz: Int): Int {
        require(channel in 0..1 && milliHz > 0)
        val index = GraphicBands.centers.indexOf(milliHz)
        if (index >= 0) return bandMb(channel, index)
        val difference = differenceMb(milliHz, alpha(90 + angle), alpha(90 - angle))
        return level(min(0.0, if (channel == 0) difference else -difference), 2000 * log10(distanceRatio))
    }
}
