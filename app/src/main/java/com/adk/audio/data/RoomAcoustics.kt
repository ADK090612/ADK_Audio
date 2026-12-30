package com.adk.audio.data

import kotlin.math.*

/** Air absorption at 101.325 kPa. ISO 9613-1 centre-frequency estimate in dB per metre. */
internal class RoomAir(celsius: Int, relativeHumidity: Int) {
    init { require(celsius in 0..40 && relativeHumidity in 10..100) }
    private val kelvin = celsius + 273.15
    private val ratio = kelvin / 293.15
    private val water = relativeHumidity * 10.0.pow(-6.8346 * (273.16 / kelvin).pow(1.261) + 4.6151)
    private val oxygen = 24.0 + 4.04e4 * water * (0.02 + water) / (0.391 + water)
    private val nitrogen = ratio.pow(-0.5) * (9.0 + 280.0 * water *
        exp(-4.17 * (ratio.pow(-1.0 / 3) - 1.0)))
    val speed = 343.2 * sqrt(ratio)
    fun dbPerMetre(hz: Int): Double {
        val f2 = hz.toDouble() * hz
        val o = .01275 * exp(-2239.1 / kelvin) / (oxygen + f2 / oxygen)
        val n = .1068 * exp(-3352.0 / kelvin) / (nitrogen + f2 / nitrogen)
        return 8.686 * f2 * (1.84e-11 * sqrt(ratio) + ratio.pow(-2.5) * (o + n))
    }
    fun energyLoss(hz: Int) = dbPerMetre(hz) * ln(10.0) / 10.0
}

data class ReverbPlan(
    val decayMs: Int, val hfRatio: Int, val diffusion: Int, val density: Int,
    val roomHfMb: Int, val delayMs: Int, val earlyMb: Int, val trimMb: Int
) {
    // The insert has one room level, no independent dry bus. Scale the wet/dry
    // odds by the distance factor. This keeps 0 and 100 fixed without hard clipping.
    fun sendMb(wet: Int, distanceRatio: Double = 1.0): Int {
        require(wet in 0..100 && distanceRatio.isFinite() && distanceRatio >= 1.0)
        if (wet == 0) return -9000
        val weighted = wet * distanceRatio
        val amplitude = weighted / (100 - wet + weighted)
        return ((2000 * log10(amplitude)).roundToInt() - 600 + trimMb).coerceIn(-9000, -600)
    }
}

data class RoomSource(val angle: Int = 0, val cm: Int = 150) {
    init { require(angle in -180..180 && cm >= 1) }
    // Keep the source at least 10 cm from each wall.
    fun distanceIn(room: RoomSpec): Double {
        val rad = Math.toRadians(angle.toDouble())
        val side = if (angle < 0) room.seat.horizontal else 1 - room.seat.horizontal
        val depth = if (abs(angle) <= 90) room.seat.depth else 1 - room.seat.depth
        val width = if (abs(angle) == 180 || angle == 0) Double.POSITIVE_INFINITY else
            (room.width * .1 * side - .1) / abs(sin(rad))
        val length = if (abs(angle) == 90) Double.POSITIVE_INFINITY else
            (room.length * .1 * depth - .1) / abs(cos(rad))
        return minOf(cm / 100.0, width, length).coerceAtLeast(.01)
    }

    companion object {
        fun from(p: Profile): RoomSource {
            if (!p.spatial || p.amount <= 0) return RoomSource()
            val speakers = p.room.speakers
            if (!speakers.enabled) {
                if (p.room.seat == Seat()) return RoomSource(p.azimuth,p.distanceCm)
                val v = Placement(p.azimuth,0,p.distanceCm,0).vector(p.room)
                // The seat can pass the source. Preserve the full bearing for the image paths.
                val angle = Math.toDegrees(atan2(v[1],v[0])).roundToInt()
                return RoomSource(angle,(hypot(v[0],v[1])*100).roundToInt().coerceAtLeast(1))
            }
            // One system reverb bus. Use the mean direct distance for its single source.
            val mean = speakers.layout.roles.map { speakers.at(it).metres(p.room) }.average()
            return RoomSource(0,(mean * 100).roundToInt().coerceIn(100,300))
        }
    }
}

class ReflectionPath internal constructor(val delayMs: Double, private val energy: DoubleArray) {
    internal val meanEnergy = energy.average()
    // Only diagnostics need the six-band view. Avoid allocating one wrapper per image on moves.
    val relativeEnergy: List<Double> get() = energy.asList()
    override fun equals(other: Any?) = this === other || other is ReflectionPath &&
        delayMs.compareTo(other.delayMs) == 0 && energy.contentEquals(other.energy)
    override fun hashCode() = 31 * delayMs.hashCode() + energy.contentHashCode()
}
data class RoomPrediction(val seconds: List<Double>, val reflection: List<Double>,
    val plan: ReverbPlan, val paths: List<ReflectionPath>, val secondOrder: List<ReflectionPath>,
    val distanceMetres: Double)

object RoomAcoustics {
    val frequencies = listOf(125, 250, 500, 1000, 2000, 4000)

    // Android exposes one LF time, one HF ratio and one HF gain. This is a projection
    // of the six-band prediction. Measured venues only provide the octave centres.
    fun project(seconds: List<Double>, retained: List<Double>, delayMs: Int,
        diffusion: Int = 1000, density: Int = 1000, customRoom: Boolean = false,
        hfSeconds: Double = seconds.last()): ReverbPlan {
        require(seconds.size == 6 && seconds.all { it.isFinite() && it >= 0 })
        require(hfSeconds.isFinite() && hfSeconds >= 0)
        require(retained.size == 6 && retained.all { it in 0.0..1.0 })
        fun lossMb(energy: Double) = (1000 * log10(energy.coerceIn(1e-9, 1.0))).roundToInt()
        val low = seconds.take(4).average().coerceIn(.1, 20.0)
        val lfEnergy = retained.take(4).average()
        val hfEnergy = retained.takeLast(2).average()
        val level = lossMb(retained.average())
        return ReverbPlan(
            (1000 * low).roundToInt(),
            (1000 * hfSeconds.coerceIn(.1, 20.0) / low).roundToInt().coerceIn(100, 2000),
            diffusion, density, lossMb(hfEnergy / lfEnergy.coerceAtLeast(1e-9)),
            delayMs.coerceIn(0, 300), (-1200 + level).coerceAtLeast(-9000),
            if (customRoom) level else 0
        )
    }

    // Allen & Berkley image method, truncated at two specular bounces.
    // Preserve the face order front/back, left/right, floor/ceiling.
    private fun images(room: RoomSpec, source: RoomSource, direct: Double, air: RoomAir,
        loss: List<Double>): Pair<List<ReflectionPath>, List<ReflectionPath>> {
        val size = doubleArrayOf(room.length / 10.0, room.width / 10.0, room.height / 10.0)
        val listener = doubleArrayOf(size[0] * room.seat.depth, size[1] * room.seat.horizontal, min(1.2, size[2] / 2))
        val rad = Math.toRadians(source.angle.toDouble())
        val delta = doubleArrayOf(-direct * cos(rad), direct * sin(rad), 0.0)
        val mirrors = DoubleArray(6) { face ->
            val axis = face / 2
            val wall = if (face % 2 == 0) 0.0 else size[axis]
            2 * (wall - listener[axis]) - delta[axis]
        }
        fun path(first: Int, second: Int? = null): ReflectionPath {
            var squared = 0.0
            for (axis in 0..2) {
                val component = when {
                    axis != first / 2 -> if (second != null && axis == second / 2) mirrors[second] else delta[axis]
                    second != null && axis == second / 2 ->
                        delta[axis] + (if (first % 2 == 0) 2 else -2) * size[axis]
                    else -> mirrors[first]
                }
                squared += component * component
            }
            val extra = (sqrt(squared) - direct).coerceAtLeast(0.0)
            val spreading = direct * direct / squared
            val energy = DoubleArray(frequencies.size) { band ->
                val firstEnergy = 1 - room.faces[first][band] / 100.0
                val secondEnergy = if (second == null) 1.0 else 1 - room.faces[second][band] / 100.0
                spreading * firstEnergy * secondEnergy * exp(-loss[band] * extra)
            }
            return ReflectionPath(1000 * extra / air.speed, energy)
        }
        val primary = List(6) { path(it) }
        val secondary = buildList(18) {
            for (a in 0..5) {
                // Opposite parallel surfaces have two different orders. Orthogonal
                // mirrors commute, giving only one image per pair of surfaces.
                add(path(a, a xor 1))
                for (b in (a / 2 + 1) * 2..5) add(path(a, b))
            }
        }
        return primary to secondary
    }

    // A music-oriented early window relative to the direct arrival. No measured C80.
    private const val EARLY_MS = 80.0

    // One bounded entry shared by the editor and the effect chains. A cache miss
    // builds immutable values off-lock, so the UI never waits for the audio handler.
    private data class Prepared(val room: RoomSpec, val air: RoomAir, val loss: List<Double>,
        val times: List<Double>, val reflection: List<Double>, val tail: ReverbPlan)
    private class Cached(val model: Prepared, val source: RoomSource, val prediction: RoomPrediction)
    @Volatile private var last: Cached? = null

    private fun prepare(room: RoomSpec): Prepared {
        val air = RoomAir(room.temperature, room.humidity)
        val front = room.width * room.height / 100.0
        val side = room.length * room.height / 100.0
        val floor = room.width * room.length / 100.0
        val area = doubleArrayOf(front, front, side, side, floor, floor)
        val surface = area.sum()
        val path = 4 * room.volume / surface
        val mean = frequencies.indices.map { index ->
            area.indices.sumOf { i -> area[i] * room.faces[i][index] } / (100 * surface)
        }
        val airLoss = frequencies.map(air::energyLoss)
        fun decay(absorption: Double, loss: Double): Double {
            if (absorption >= 1.0) return 0.0
            return 6 * ln(10.0) / (air.speed * (-ln1p(-absorption) / path + loss))
        }
        val times = mean.mapIndexed { i, a -> decay(a, airLoss[i]) }
        // Android defines decayHFRatio at 5 kHz. Approximate surface absorption
        // by the 4 kHz octave, but evaluate the air loss at the specified frequency.
        val hfSeconds = decay(mean.last(), air.energyLoss(5000))
        val reflection = mean.map { 1.0 - it }
        val retained = reflection.mapIndexed { i, r -> r * exp(-airLoss[i] * path) }
        val tail = project(times, retained, 0, room.diffusion * 10,
            room.density * 10, customRoom = true, hfSeconds = hfSeconds)
        return Prepared(room, air, airLoss, times, reflection, tail)
    }

    fun predict(room: RoomSpec, source: RoomSource): RoomPrediction {
        val cached = last?.takeIf { it.model.room == room }
        if (cached != null && cached.source == source) return cached.prediction
        val model = cached?.model ?: prepare(room)
        val direct = source.distanceIn(room)
        val (paths, secondary) = images(room, source, direct, model.air, model.loss)
        var first = Double.POSITIVE_INFINITY
        var energy = 0.0
        fun collect(reflections: List<ReflectionPath>) {
            for (path in reflections) {
                if (path.delayMs > EARLY_MS) continue
                val power = path.meanEnergy
                if (power <= 0) continue
                first = min(first, path.delayMs)
                energy += power
            }
        }
        collect(paths)
        collect(secondary)
        // Reduce the paths to one early reflection. Bound energy smoothly relative
        // to direct + early energy, retaining sensitivity in small reflective rooms.
        val fraction = energy / (1 + energy)
        val earlyMb = -1200 + (1000 * log10(fraction.coerceAtLeast(1e-9))).roundToInt()
        val plan = model.tail.copy(delayMs = if (first.isFinite()) first.roundToInt() else 0,
            earlyMb = earlyMb.coerceAtLeast(-9000))
        val result = RoomPrediction(model.times, model.reflection, plan, paths, secondary, direct)
        last = Cached(model, source, result)
        return result
    }
}
