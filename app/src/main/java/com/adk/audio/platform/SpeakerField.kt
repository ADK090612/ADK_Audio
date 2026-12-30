package com.adk.audio.platform

import com.adk.audio.data.*
import kotlin.math.*

/**
 * Static energy estimate at the listener. The effect has no routing matrix, so the
 * direct mode keeps every channel in its original slot. Stereo preview averages
 * speaker energies for each ear, without synthesizing extra output channels.
 */
internal class SpeakerField(room: RoomSpec, strength: Int) {
    companion object {
        val BUS_CHANNELS = Layout.S714.size
    }
    private val roles = room.speakers.layout.roles

    // Android positional 7.1.4 ordering. A surround pair can feed side and back
    // slots, and a single overhead pair can feed both front and rear overheads.
    // This routes static gains only. The OS owns the PCM channel conversion.
    private val busSlots by lazy {
        IntArray(BUS_CHANNELS) { index ->
            val role = Layout.S714.roles[index]
            val exact = roles.indexOf(role)
            if (exact >= 0) exact else when (role) {
                Speaker.BL -> roles.indexOf(Speaker.SL)
                Speaker.BR -> roles.indexOf(Speaker.SR)
                Speaker.SL -> roles.indexOf(Speaker.BL)
                Speaker.SR -> roles.indexOf(Speaker.BR)
                Speaker.TFL, Speaker.TBL -> roles.indexOf(Speaker.TSL)
                Speaker.TFR, Speaker.TBR -> roles.indexOf(Speaker.TSR)
                else -> -1
            }
        }
    }
    private val bands = GraphicBands.centers
    private val direct = Array(roles.size) { IntArray(bands.size) }
    private val stereo = Array(2) { IntArray(bands.size) }
    private val left = DoubleArray(roles.size)
    private val amount = strength / 100.0

    private val directPad: Int
    private var previewPad = 0

    // Use the remaining distance/room attenuation before adding any common cut.
    // Apply one identical offset to all channels to preserve their relative levels.
    private fun normalize(table: Array<IntArray>): Int {
        val pad = table.maxOf { it.maxOrNull() ?: 0 }.coerceAtLeast(0)
        for (row in table) for (i in row.indices) row[i] = (row[i]-pad).coerceAtLeast(-4800)
        return pad
    }

    init {
        val air = RoomAir(room.temperature,room.humidity)
        val ear = min(1.2,room.height / 20.0)
        val faces = doubleArrayOf(room.length*.1*room.seat.depth, -room.length*.1*(1-room.seat.depth),
            -room.width*.1*room.seat.horizontal, room.width*.1*(1-room.seat.horizontal), -ear, room.height*.1-ear)
        val airLoss = bands.map { air.dbPerMetre(it / 1000) }
        val octave = bands.map { log2(it / 125000.0).roundToInt().coerceIn(0,5) }
        for ((index, role) in roles.withIndex()) {
            val p = room.speakers.at(role)
            val v = p.vector(room)
            val r2 = v.sumOf { it * it }
            val r = sqrt(r2).coerceAtLeast(.01)
            val lateral = v[1] / r
            left[index] = if (role == Speaker.LFE) .5 else .5 - .46 * lateral
            val reflection = DoubleArray(6) { face ->
                val wall = faces[face]
                val axis = v[face/2]
                r2 / (r2 + 4 * wall * (wall - axis)).coerceAtLeast(.0001)
            }
            // Weigh first-order reflected energy by material, normalized to a
            // lossless room at the same position. No phase or delay synthesis.
            val total = 1 + reflection.sum()
            val falloff = 20 * log10(r.coerceAtLeast(1.0))
            val shadow = (1 - v[0] / r).coerceIn(0.0,2.0)
            for (band in bands.indices) {
                var reflected = 1.0
                for (f in faces.indices)
                    reflected += reflection[f] * (1 - room.faces[f][octave[band]] / 100.0)
                val surfaceLoss = -10 * log10((reflected / total).coerceIn(1e-6,1.0))
                val hz = bands[band] / 1000.0
                val tilt = if (role == Speaker.LFE) 0.0 else 1.5 * shadow * hz / (hz + 2000)
                val db = p.trim / 10.0 - amount * (falloff + airLoss[band] * max(0.0,r-1) + surfaceLoss + tilt)
                direct[index][band] = (100 * db).roundToInt()
            }
        }
        directPad = normalize(direct)
    }

    private val preview by lazy {
        for (ear in 0..1) for (band in bands.indices) {
            var sum = 0.0
            var norm = 0.0
            for ((i, role) in roles.withIndex()) {
                if (role == Speaker.LFE && bands[band] > 125000) continue
                val weight = if (ear == 0) left[i] else 1 - left[i]
                sum += weight * 10.0.pow(direct[i][band] / 1000.0)
                norm += .5
            }
            stereo[ear][band] = (1000 * log10(sum / norm)).roundToInt() + directPad
        }
        previewPad = normalize(stereo)
        stereo
    }
    fun pad(channels: Int): Int {
        if (channels == roles.size || channels == BUS_CHANNELS) return directPad
        preview
        return previewPad
    }
    fun gain(ch: Int, band: Int, channels: Int): Int = when (channels) {
        roles.size -> direct[ch][band]
        2 -> preview[ch][band]
        BUS_CHANNELS -> {
            val slot = busSlots[ch]
            // An unassigned slot keeps its original sound except for common headroom.
            if (slot < 0) -directPad else direct[slot][band]
        }
        else -> error("Unsupported channel count")
    }
}
