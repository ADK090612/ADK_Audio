package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** Independent physics/DFT references, rather than cached platform parameter values. */
class AudioNumericsAuditTest {
    @Test fun shadowMagnitudeMatchesTheComplexTransferFunction() {
        fun magnitude(theta: Double, hz: Double): Double {
            val alpha = 1.05 + .95 * cos(Math.toRadians(theta * 180.0 / 150.0))
            val omega = 2 * PI * hz
            val pole = 2 * 343.0 / .0875
            return hypot(1.0, alpha * omega / pole) / hypot(1.0, omega / pole)
        }
        for (angle in -60..60 step 5) for (cm in listOf(100, 150, 300))
            for (strength in listOf(0, 30, 100)) {
                val stage = StereoStage(angle, cm, strength)
                for (f in GraphicBands.centers) {
                    val left = magnitude(90.0 + angle, f / 1000.0)
                    val right = magnitude(90.0 - angle, f / 1000.0)
                    for ((ch, value) in listOf(left, right).withIndex()) {
                        val db = (20 * log10(value / max(left, right)) - 20 * log10(cm / 100.0)) * strength / 100
                        assertEquals((db * 100).roundToInt().coerceIn(-2400, 0), stage.bandMb(ch, GraphicBands.centers.indexOf(f)))
                    }
                }
            }
    }

    @Test fun decayMatchesTheSurfaceAreaFormOfEyring() {
        for (temperature in listOf(0, 20, 40)) for (humidity in listOf(10, 50, 100))
            for (scale in listOf(20, 80, 180)) for (absorption in listOf(0, 20, 99, 100)) {
                val room = RoomSpec(scale, scale + 20, 30, List(6) { Absorption.uniform(absorption) },
                    temperature = temperature, humidity = humidity)
                val air = RoomAir(temperature, humidity)
                val surface = 2 * (room.width * room.length + room.width * room.height + room.length * room.height) / 100.0
                val actual = room.predict()
                RoomAcoustics.frequencies.forEachIndexed { i, hz ->
                    val expected = if (absorption == 100) 0.0 else
                        24 * ln(10.0) * room.volume / (air.speed *
                            (-surface * ln(1 - absorption / 100.0) + 4 * room.volume * air.energyLoss(hz)))
                    assertEquals(expected, actual.seconds[i], max(1e-10, expected * 1e-12))
                }
                assertTrue(actual.paths.all { it.delayMs.isFinite() && it.relativeEnergy.all { e -> e.isFinite() && e in 0.0..1.0 } })
            }
    }

    @Test fun reflectionPathsMatchIndependentCartesianMirroring() {
        val room = RoomSpec(faces = List(6) { Absorption.uniform(10 + it * 13) }, seat = Seat(37, 58))
        val size = doubleArrayOf(room.length / 10.0, room.width / 10.0, room.height / 10.0)
        val listener = doubleArrayOf(size[0] * .58, size[1] * .37, 1.2)
        val air = RoomAir(room.temperature, room.humidity)
        fun mirror(p: DoubleArray, face: Int) = p.copyOf().also {
            val axis = face / 2
            it[axis] = 2 * (if (face % 2 == 0) 0.0 else size[axis]) - it[axis]
        }
        for (angle in listOf(-90, -45, 0, 60, 180)) {
            val source = RoomSource(angle, 140)
            val prediction = room.predict(source)
            val d = prediction.distanceMetres
            val radians = Math.toRadians(angle.toDouble())
            val position = listener.copyOf().also { it[0] -= d * cos(radians); it[1] += d * sin(radians) }
            fun reference(p: DoubleArray, faces: List<Int>): Pair<Double, List<Double>> {
                val length = sqrt(p.indices.sumOf { (p[it] - listener[it]).pow(2) })
                return 1000 * (length - d) / air.speed to RoomAcoustics.frequencies.mapIndexed { band, hz ->
                    (d / length).pow(2) * faces.fold(1.0) { e, face -> e * (1 - room.faces[face][band] / 100.0) } *
                        exp(-air.energyLoss(hz) * (length - d))
                }
            }
            val first = (0..5).map { reference(mirror(position, it), listOf(it)) }
            val images = linkedMapOf<List<Long>, Pair<Double, List<Double>>>()
            for (a in 0..5) for (b in 0..5) if (a != b) {
                val image = mirror(mirror(position, a), b)
                images[image.map { (it * 1e8).roundToLong() }] = reference(image, listOf(a, b))
            }
            assertEquals(18, images.size)
            fun verify(expected: List<Pair<Double, List<Double>>>, actual: List<ReflectionPath>) {
                val order = compareBy<Pair<Double, List<Double>>> { it.first }.thenBy { it.second[3] }
                val a = actual.map { it.delayMs to it.relativeEnergy }.sortedWith(order)
                expected.sortedWith(order).zip(a).forEach { (e, r) ->
                    assertEquals(e.first, r.first, 1e-9)
                    e.second.zip(r.second).forEach { (x, y) -> assertEquals(x, y, 1e-10) }
                }
            }
            verify(first, prediction.paths)
            verify(images.values.toList(), prediction.secondOrder)
        }
    }

    @Test fun mirroredSpeakerScenesPreserveEnergyAndSwapEars() {
        fun mirror(role: Speaker) = when (role) {
            Speaker.FL -> Speaker.FR; Speaker.FR -> Speaker.FL
            Speaker.BL -> Speaker.BR; Speaker.BR -> Speaker.BL
            Speaker.SL -> Speaker.SR; Speaker.SR -> Speaker.SL
            Speaker.TFL -> Speaker.TFR; Speaker.TFR -> Speaker.TFL
            Speaker.TBL -> Speaker.TBR; Speaker.TBR -> Speaker.TBL
            Speaker.TSL -> Speaker.TSR; Speaker.TSR -> Speaker.TSL
            else -> role
        }
        for (layout in Layout.entries) {
            val setup = SpeakerSetup(layout, true)
            val room = RoomSpec(speakers = setup, seat = Seat(25, 48))
            val reflected = room.copy(seat = Seat(75, 48), speakers = setup.copy(placements =
                layout.roles.associateWith { setup.at(mirror(it)).let { p -> p.copy(azimuth = -p.azimuth) } }))
            val left = StereoStage(0, 150, 70, room)
            val right = StereoStage(0, 150, 70, reflected)
            for (i in GraphicBands.centers.indices) {
                layout.roles.forEachIndexed { ch, role ->
                    val value = left.bandMb(ch, i, layout.size)
                    assertTrue(value in -4800..0)
                    assertEquals(value, right.bandMb(layout.roles.indexOf(mirror(role)), i, layout.size))
                }
                if (layout.size != 2) {
                    assertEquals(left.bandMb(0, i, 2), right.bandMb(1, i, 2))
                    assertEquals(left.bandMb(1, i, 2), right.bandMb(0, i, 2))
                }
            }
        }
    }

    @Test fun packedFftColorsAndPanMatchAnIndependentDft() {
        val n = 256
        val rate = 48000
        val samples = ShortArray(n * 2) { i ->
            ((if (i % 2 == 0) 16000 * sin(2 * PI * (i / 2) / n)
            else 8000 * sin(2 * PI * 32 * (i / 2) / n))).roundToInt().toShort()
        }
        fun dft(ch: Int): Pair<DoubleArray, Double> {
            val input = DoubleArray(n) { samples[2 * it + ch] / 256.0 }
            val dc = input.average()
            val power = input.sumOf { (it - dc).pow(2) }
            val energy = DoubleArray(3)
            for (k in 1 until n / 2) {
                var real = 0.0; var imag = 0.0
                for (i in 0 until n) {
                    val windowed = (input[i] - dc) * (.5 - .5 * cos(2 * PI * i / n))
                    real += windowed * cos(2 * PI * k * i / n)
                    imag -= windowed * sin(2 * PI * k * i / n)
                }
                val hz = k * rate.toDouble() / n
                if (hz in 20.0..20000.0) energy[if (hz < 250) 0 else if (hz < 4000) 1 else 2] += real * real + imag * imag
            }
            return energy to power
        }
        val (l, lp) = dft(0); val (r, rp) = dft(1)
        val level = ln1p(sqrt((lp + rp) / (2 * n))) / ln(129.0)
        val norm = l.sum() + r.sum()
        val actual = Spectrum(n, rate).analyzeStereo(samples)
        for ((i, color) in listOf(actual.red, actual.green, actual.blue).withIndex()) {
            val value = sqrt((l[i] + r[i]) / norm) * level * .17
            assertEquals(if (value < .004) 0.0 else value, color.toDouble(), 2e-6)
        }
        assertEquals(level * .17, actual.level.toDouble(), 2e-6)
        assertEquals(-.105f, actual.bassX, 1e-5f)
        assertEquals(.105f, actual.highX, 1e-5f)
    }
}
