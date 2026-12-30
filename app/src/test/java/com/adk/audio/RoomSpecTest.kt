package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.Light
import com.adk.audio.platform.Spectrum
import kotlin.math.ln
import org.junit.Assert.*
import org.junit.Test

class RoomSpecTest {
    @Test fun eyringAndAirLoss() {
        val room = RoomSpec(faces = List(6) { Absorption.uniform(20) })
        assertEquals(144.0, room.volume, 0.0001)
        val result = room.predict()
        assertEquals(6, result.seconds.size)
        val boundary = -180 * ln(.80)
        // The published 20 °C, 50% RH 4 kHz power coefficient is ~0.00684/m.
        val factor = 24 * ln(10.0) / 343.2
        assertEquals(factor * 144 / (boundary + 4 * .00684 * 144), result.seconds[5], .001)
        assertTrue(result.seconds.zipWithNext().all { it.first > it.second })
        assertTrue(result.reflection.all { kotlin.math.abs(it - .8) < 1e-9 })
        val scaled = room.copy(width = 120, length = 160, height = 60).predict()
        assertTrue(scaled.seconds.indices.all { scaled.seconds[it] > result.seconds[it] })
        assertTrue(scaled.seconds.last() < 2 * result.seconds.last())
    }

    @Test fun absorbentSurfaceAreaAndFinishMatter() {
        val r = RoomSpec(faces = List(6) { Finish.CONCRETE.absorption })
        fun treated(index: Int) = r.copy(faces = r.faces.toMutableList().apply {
            set(index, Finish.CARPET.absorption)
        }).predict().seconds
        for (i in 0..5) {
            assertTrue(treated(4)[i] < treated(2)[i])
            assertTrue(treated(2)[i] < treated(0)[i])
            assertTrue(treated(0)[i] < r.predict().seconds[i])
            assertEquals(treated(4)[i], treated(5)[i], .0001)
        }
    }

    @Test fun extremeRoomAndMixBounds() {
        val r = RoomSpec(width = 400, length = 600, height = 180, density = 0, diffusion = 100)
        val reflective = r.copy(faces = List(6) { Absorption.uniform(0) }).predict()
        assertEquals(20000, reflective.plan.decayMs)
        assertTrue(reflective.plan.hfRatio in 100..2000)
        assertEquals(0, reflective.plan.density)
        val dry = r.copy(faces = List(6) { Absorption.uniform(100) }).predict()
        assertTrue(dry.seconds.all { it == 0.0 })
        assertEquals(100, dry.plan.decayMs)
        assertEquals(-9000, dry.plan.sendMb(100))
        assertTrue(runCatching { r.copy(width = 19) }.isFailure)
        assertTrue(runCatching { r.copy(faces = emptyList()) }.isFailure)
        assertTrue(runCatching { Absorption.uniform(101) }.isFailure)
    }

    @Test fun airLossUsesHumidityAndFrequency() {
        val air = RoomAir(20, 50)
        val expected = listOf(.63, 1.08, 2.28, 6.84)
        for ((i, hz) in listOf(500, 1000, 2000, 4000).withIndex()) {
            assertEquals(expected[i], air.energyLoss(hz) * 1000, .02)
        }
        assertTrue(RoomAir(20, 40).energyLoss(4000) > air.energyLoss(4000))
        assertTrue(RoomAir(30, 50).speed > air.speed)
        assertTrue(runCatching { RoomSpec(humidity = 0) }.isFailure)
        assertTrue(runCatching { RoomSpec(temperature = 41) }.isFailure)
    }

    @Test fun eachOctaveControlsItsOwnReflectionAndAffectsTheProjection() {
        val base = RoomSpec(faces = List(6) { Absorption.uniform(20) })
        val initial = base.predict()
        for (band in 0..5) {
            val changed = base.copy(faces = List(6) { Absorption.uniform(20).with(band, 75) }).predict()
            assertEquals(.25, changed.reflection[band], 1e-8)
            for (i in 0..5) if (band == i) assertTrue(changed.seconds[i] < initial.seconds[i])
                else assertEquals(initial.seconds[i], changed.seconds[i], 1e-10)
            assertNotEquals(initial.plan, changed.plan)
            if (band >= 4) assertTrue(changed.plan.roomHfMb < initial.plan.roomHfMb)
        }
    }

    @Test fun legacyPresetsAndHandEditsKeepTheirOriginalThreeBands() {
        val room = RoomSpec()
        val data = room.json().apply { remove("extraOctaves"); remove("temperatureC"); remove("humidityPct") }
        assertEquals(room, RoomSpec.from(data))
        data.getJSONArray("surfaces").put(2, org.json.JSONArray("[37,19,39]"))
        assertEquals(listOf(37, 37, 37, 19, 29, 39), RoomSpec.from(data).faces[2].values)
        val malformed = room.json().put("extraOctaves", org.json.JSONArray("[]"))
        assertTrue(runCatching { RoomSpec.from(malformed) }.isFailure)
        for (finish in Finish.entries) {
            val a = finish.absorption
            assertEquals(a, Absorption.legacy(a.mid, a.upper, a.high))
        }
    }

    @Test fun firstOrderPathsAccountForWallsAndSourcePosition() {
        val room = RoomSpec(faces = List(6) { Absorption.uniform(20) })
        val result = room.predict()
        val (front, back, left, right, floor) = result.paths
        val speed = RoomAir(20, 50).speed
        val floorPath = kotlin.math.hypot(1.5, 2.4)
        assertEquals((floorPath - 1.5) * 1000 / speed, floor.delayMs, .00001)
        assertEquals(4, result.plan.delayMs)
        assertEquals(6, result.paths.size)
        assertEquals(6, floor.relativeEnergy.size)
        assertEquals(left, right)
        assertNotEquals(front, back)
        assertTrue(floor.relativeEnergy.all { it > 0 && it < .8 })
        val rightSource = room.predict(RoomSource(45, 150))
        assertTrue(rightSource.paths[3].delayMs < rightSource.paths[2].delayMs)
        assertEquals(result.seconds, rightSource.seconds)
        val withoutFloor = room.copy(faces = room.faces.toMutableList().apply { set(4, Absorption.uniform(100)) }).predict()
        assertTrue(withoutFloor.paths[4].relativeEnergy.all { it == 0.0 })
        assertTrue(withoutFloor.plan.delayMs > result.plan.delayMs)
        assertTrue(withoutFloor.plan.earlyMb < result.plan.earlyMb)
    }

    @Test fun shoeboxAndAtmosphereExtremesRemainFinite() {
        for (temp in listOf(0, 20, 40)) for (rh in listOf(10, 50, 100)) {
            for (size in listOf(20, 180)) for (absorption in listOf(0, 20, 99, 100)) {
                val room = RoomSpec(size, size, size, List(6) { Absorption.uniform(absorption) },
                    temperature = temp, humidity = rh)
                val result = room.predict(RoomSource(-60, 300))
                assertTrue(result.seconds.all { it.isFinite() && it >= 0.0 })
                assertTrue(result.paths.all { it.delayMs >= 0 && it.relativeEnergy.all { e -> e in 0.0..1.0 } })
                with(result.plan) {
                    assertTrue(decayMs in 100..20000 && hfRatio in 100..2000)
                    assertTrue(roomHfMb in -9000..0 && earlyMb in -9000..0 && delayMs in 0..300)
                    assertTrue(sendMb(100) in -9000..-600)
                }
            }
        }
    }

    @Test fun portableRoom() {
        val p = Profile(name = "Studio", customRoom = true, hallEnabled = true,
            room = RoomSpec(height = 43, diffusion = 81, density = 66, temperature = 24, humidity = 47,
                faces = List(6) { Absorption(19, 11, 35, 75, 37, 38) }))
        val encoded = ProfileJson.encode(listOf(p))
        assertEquals(p,ProfileJson.decode(encoded).single().copy(id = p.id))
        val legacy = org.json.JSONObject(encoded)
        legacy.getJSONArray("profiles").getJSONObject(0).apply { remove("room"); remove("customRoom") }
        val decoded = ProfileJson.decode(legacy.toString()).single()
        assertFalse(decoded.customRoom)
        assertEquals(RoomSpec(),decoded.room)
        assertTrue(runCatching { ProfileJson.decode(encoded.replace("43","19")) }.isFailure)
    }

    @Test fun lightGraduallyAppearsAndFades() {
        val spectrum = Spectrum(1024,48000)
        val signal = ByteArray(1024) { if (it % 48 < 24) 65 else 191.toByte() }
        val silent = ByteArray(1024) { 128.toByte() }
        val first = spectrum.analyze(signal)
        repeat(45) { spectrum.analyze(signal) }
        val bright = spectrum.analyze(signal)
        assertEquals(.17f, first.level / bright.level, .002f)
        repeat(12) { spectrum.analyze(silent) }
        assertEquals(.39f, spectrum.analyze(silent).level / bright.level, .015f)
        repeat(80) { spectrum.analyze(silent) }
        assertEquals(Light(),spectrum.analyze(silent))
    }
}
