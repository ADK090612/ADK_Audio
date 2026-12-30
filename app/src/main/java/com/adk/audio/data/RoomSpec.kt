package com.adk.audio.data

import org.json.JSONArray
import org.json.JSONObject
// Energy loss in percent at 125, 250, 500, 1000, 2000 and 4000 Hz.
data class Absorption(val low: Int, val bass: Int, val mid: Int, val upper: Int, val presence: Int, val high: Int) {
    val values = listOf(low, bass, mid, upper, presence, high)
    init { require(values.all { it in 0..100 }) }
    operator fun get(i: Int) = values[i]
    fun with(i: Int, value: Int) = fromSix(values.toMutableList().apply { set(i, value) })

    companion object {
        fun uniform(value: Int) = fromSix(List(6) { value })
        fun fromSix(a: List<Int>): Absorption {
            require(a.size == 6)
            return Absorption(a[0], a[1], a[2], a[3], a[4], a[5])
        }
        fun legacy(mid: Int, upper: Int, high: Int): Absorption {
            // Recover known material presets. Never modify any of the three stored values.
            return Finish.entries.map { it.absorption }.singleOrNull {
                it.mid == mid && it.upper == upper && it.high == high
            } ?: Absorption(mid, mid, mid, upper, (upper + high + 1) / 2, high)
        }
    }
}

// Hall, Musical Acoustics, Table 15.1, via Georgia State University HyperPhysics.
enum class Finish(val absorption: Absorption) {
    PLASTER(Absorption(20, 15, 10, 5, 4, 5)),
    CONCRETE(Absorption(1, 1, 2, 2, 2, 3)),
    WOOD(Absorption(40, 30, 20, 20, 15, 10)),
    GLASS(Absorption(30, 20, 20, 10, 7, 4)),
    CARPET(Absorption(10, 30, 40, 50, 60, 70)),
    CURTAIN(Absorption(7, 30, 50, 70, 70, 60)),
    TILE(Absorption(20, 40, 70, 80, 60, 40))
}

/** Dimensions in decimeters. Face order is front, back, left, right, floor and ceiling. */
data class RoomSpec(
    val width: Int = 60, val length: Int = 80, val height: Int = 30,
    val faces: List<Absorption> = listOf(Finish.WOOD, Finish.CURTAIN, Finish.PLASTER,
        Finish.PLASTER, Finish.WOOD, Finish.PLASTER).map { it.absorption },
    val diffusion: Int = 90, val density: Int = 95,
    val temperature: Int = 20, val humidity: Int = 50,
    val speakers: SpeakerSetup = SpeakerSetup(), val seat: Seat = Seat()
) {
    init {
        require(width in 20..400 && length in 20..600 && height in 20..180)
        require(temperature in 0..40 && humidity in 10..100)
        require(faces.size == 6 && diffusion in 0..100 && density in 0..100)
    }
    val volume get() = width*length*height/1000.0

    fun predict(source: RoomSource = RoomSource()): RoomPrediction =
        RoomAcoustics.predict(if (speakers == SpeakerSetup()) this else copy(speakers = SpeakerSetup()), source)

    // Keep the old three values in place for earlier readers. The extension holds
    // only the added octaves. The database's JSON column and backup envelope stay compatible.
    fun json() = JSONObject().put("widthDm", width).put("lengthDm", length).put("heightDm", height)
        .put("temperatureC", temperature).put("humidityPct", humidity)
        .put("diffusion", diffusion).put("density", density)
        .put("surfaces", JSONArray().also { array ->
            faces.forEach { array.put(JSONArray().put(it.mid).put(it.upper).put(it.high)) }
        }).put("extraOctaves", JSONArray().also { array ->
            faces.forEach { array.put(JSONArray().put(it.low).put(it.bass).put(it.presence)) }
        }).apply {
            if (speakers != SpeakerSetup()) put("speakers",speakers.json())
            if (seat != Seat()) put("seatX",seat.x).put("seatY",seat.y)
        }

    companion object {
        fun from(obj: JSONObject): RoomSpec {
            val surfaces = obj.getJSONArray("surfaces")
            val extra = if (obj.has("extraOctaves")) obj.getJSONArray("extraOctaves") else null
            require(surfaces.length() == 6 && (extra == null || extra.length() == 6))
            fun number(key: String, default: Int) = if (obj.has(key)) obj.get(key) as Int else default
            return RoomSpec(obj.get("widthDm") as Int, obj.get("lengthDm") as Int, obj.get("heightDm") as Int,
                List(6) { i ->
                    val a = surfaces.getJSONArray(i)
                    val b = extra?.getJSONArray(i)
                    require(a.length() == 3 && (b == null || b.length() == 3))
                    if (b == null) Absorption.legacy(a.get(0) as Int, a.get(1) as Int, a.get(2) as Int)
                    else Absorption(b.get(0) as Int, b.get(1) as Int, a.get(0) as Int,
                        a.get(1) as Int, b.get(2) as Int, a.get(2) as Int)
                }, obj.get("diffusion") as Int, obj.get("density") as Int,
                number("temperatureC", 20), number("humidityPct", 50),
                if (obj.has("speakers")) SpeakerSetup.read(obj.getJSONObject("speakers")) else SpeakerSetup(),
                Seat(number("seatX",50),number("seatY",62)))
        }
    }
}
