package com.adk.audio.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

// Listed in Android positional mask order, not in the order of a cinema input file.
enum class Speaker(val angle: Int, val elevation: Int = 0) {
    FL(-30), FR(30), C(0), LFE(17), BL(-145), BR(145), SL(-100), SR(100),
    TFL(-40,45), TFR(40,45), TBL(-140,45), TBR(140,45), TSL(-90,55), TSR(90,55)
}

enum class Layout(val label: String, channels: String) {
    S20("2.0","FL FR"), S21("2.1","FL FR LFE"),
    S30("3.0","FL FR C"), S31("3.1","FL FR C LFE"),
    S40("4.0","FL FR BL BR"), S50("5.0","FL FR C SL SR"),
    S51("5.1","FL FR C LFE SL SR"), S71("7.1","FL FR C LFE BL BR SL SR"),
    S512("5.1.2","FL FR C LFE SL SR TSL TSR"),
    S514("5.1.4","FL FR C LFE SL SR TFL TFR TBL TBR"),
    S712("7.1.2","FL FR C LFE BL BR SL SR TSL TSR"),
    S714("7.1.4","FL FR C LFE BL BR SL SR TFL TFR TBL TBR");

    val roles = channels.split(' ').map(Speaker::valueOf)
    val size get() = roles.size
    fun position(s: Speaker): Placement {
        val surround = (s == Speaker.SL || s == Speaker.SR) && Speaker.BL !in roles
        return Placement(if (surround) s.angle * 11 / 10 else s.angle, s.elevation,
            when { s == Speaker.LFE -> 130; s.elevation > 0 -> 200; else -> 185 }, 0)
    }
    companion object {
        // Channel count alone cannot distinguish e.g. 7.1 from 5.1.2.
        fun suggested(count: Int) = if (count <= 2) S20 else entries.singleOrNull { it.size == count }
    }
}

// Percent of room width and depth from the front left corner.
data class Seat(val x: Int = 50, val y: Int = 62) {
    init { require(x in 5..95 && y in 5..95) }
    val horizontal get() = x / 100.0
    val depth get() = y / 100.0
}

// Angles in degrees, radius in cm, level in tenths of a dB.
data class Placement(val azimuth: Int, val elevation: Int, val cm: Int, val trim: Int) {
    init {
        require(azimuth in -180..180 && elevation in -30..90 && cm in 50..600 && trim in -240..60)
    }
    // Speaker coordinates are anchored to the room, never to the moving listener.
    // Positive axes are front, right and up.
    fun fixedVector(room: RoomSpec): DoubleArray {
        val a = Math.toRadians(azimuth.toDouble())
        val e = Math.toRadians(elevation.toDouble())
        val v = doubleArrayOf(cos(a)*cos(e),sin(a)*cos(e),sin(e))
        val ear = min(1.2,room.height / 20.0)
        val bounds = doubleArrayOf(room.length * (if (v[0] >= 0) .062 else .038),
            room.width / 20.0, if (v[2] >= 0) room.height / 10.0 - ear else ear)
        val distance = min(cm / 100.0, v.indices.minOf { (bounds[it] - .1) / max(1e-9, abs(v[it])) })
        return DoubleArray(3) { v[it] * distance }
    }
    fun vector(room: RoomSpec): DoubleArray = fixedVector(room).apply {
        this[0] += (room.seat.depth - .62) * room.length / 10
        this[1] += (.50 - room.seat.horizontal) * room.width / 10
    }
    fun metres(room: RoomSpec): Double = sqrt(vector(room).sumOf { it * it })
}

data class SpeakerSetup(val layout: Layout = Layout.S20, val enabled: Boolean = false,
    val placements: Map<Speaker, Placement> = emptyMap()) {
    fun at(role: Speaker) = placements[role] ?: layout.position(role)

    fun json() = JSONObject().put("layout",layout.label).put("enabled",enabled)
        .put("placements",JSONObject().also { dest ->
            placements.forEach { (s,p) -> dest.put(s.name,JSONArray().put(p.azimuth)
                .put(p.elevation).put(p.cm).put(p.trim)) }
        })

    companion object {
        fun read(obj: JSONObject): SpeakerSetup {
            val layout = Layout.entries.single { it.label == obj.get("layout") }
            val rows = obj.getJSONObject("placements")
            require(rows.length() <= Speaker.entries.size)
            val values = rows.keys().asSequence().associate { key ->
                val row = rows.getJSONArray(key)
                require(row.length() == 4)
                Speaker.valueOf(key) to Placement(row.get(0) as Int, row.get(1) as Int,
                    row.get(2) as Int, row.get(3) as Int)
            }
            return SpeakerSetup(layout,obj.get("enabled") as Boolean,values)
        }
    }
}
