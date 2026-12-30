package com.adk.audio

import com.adk.audio.data.*

import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AudioRulesTest {
    private val headset = Profile(name = "wired", deviceKey = "one", automatic = true)
    private val library = listOf(baseProfile, headset)
    private val bands = Levels(mapOf(60000 to -300, 220000 to 470))

    @Test fun tenIndependentBandsAndLogEdges() {
        val plan = GraphicBands.preview(Levels())
        assertEquals(10, plan.readback.byFrequency.size)
        assertEquals(10, GraphicBands.edges.size)
        assertTrue(GraphicBands.edges.zipWithNext().all { it.first < it.second })
        assertEquals(44.194f, GraphicBands.edges.first(), .01f)
        for (f in GraphicBands.centers) {
            val edited = GraphicBands.plan(Levels(mapOf(f to 325))).levels.byFrequency
            assertEquals(325, edited[f])
            assertEquals(1, edited.values.count { it != 0 })
        }
        val legacy = GraphicBands.plan(Levels(mapOf(60000 to 800)))
        assertTrue(legacy.limited)
        assertEquals(800, legacy.levels.byFrequency[31250])
        assertEquals(0, legacy.levels.byFrequency[16000000])
    }

    @Test fun bootRequiresAllThreeChoices() {
        for (i in 0..7) {
            val s = Settings(enabled = i and 1 > 0, boot = i and 2 > 0, background = i and 4 > 0)
            assertEquals(i == 7, s.restoreOnBoot)
        }
    }
    @Test fun noSessionZeroOrMismatchedClose() {
        val book = SessionBook()
        book.receive(0, "app", true)
        book.receive(-1, "app", true)
        book.receive(1, " ", true)
        assertNull(book.active)
        book.receive(7, "owner", true)
        book.receive(7, "other", false)
        book.receive(9, "new", true)
        assertEquals(9, book.active?.id)
        book.receive(9, "new", false)
        assertEquals(7, book.active?.id)
        book.local = Session(11, "adk", true)
        assertEquals(11, book.active?.id)
        book.clear()
        assertNull(book.active)
    }
    @Test fun noGuessesWhenAmbiguous() {
        val device = Output(1, 2, "output", "one")
        val pair = listOf(device, device.copy(id = 2))
        assertNull(Routes(pair, pair, Evidence.EXPECTED).key)
        assertNull(Routes(pair, listOf(device), Evidence.PLAYER).key)
        assertNull(Routes(listOf(device)).key)
        assertEquals("one", Routes(listOf(device), listOf(device), Evidence.PLAYER).key)
        val duplicate = library + headset.copy(id = "dup")
        assertEquals(baseProfile, selectProfile(duplicate, Settings(), "one", null))
        assertEquals(baseProfile, selectProfile(library, Settings(), null, null))
        assertEquals(headset, selectProfile(library, Settings(), "one", null))
        assertEquals(baseProfile, selectProfile(library, Settings(), "one", BASE))
        assertEquals(headset, selectProfile(library, Settings(automatic = false, selectedId = headset.id), null, null))
    }
    @Test fun gainRespondsToMaxPositiveBoostOnly() {
        val p = headset.copy(autoGain = true)
        assertEquals(-6.2f, p.gainFor(bands), .0001f)
        assertEquals(0f, p.gainFor(Levels(mapOf(5000 to -100))), .0001f)
        assertEquals(-24f, p.gainFor(Levels(mapOf(1 to 3200))), .001f)
        assertEquals(3f, p.copy(preampDb = 3f, autoGain = false).gainFor(bands), .001f)
    }
    @Test fun millibelRoundingIsExplicitAndBounded() {
        val actual = Levels(mapOf(1 to 900, 2 to -300, 3 to -600))
        assertTrue(roundedByHardware(Levels(mapOf(1 to 870, 2 to -320, 3 to -550)), actual))
        assertFalse(roundedByHardware(actual.with(3, -549), actual))
        assertFalse(roundedByHardware(actual, actual))
        assertFalse(roundedByHardware(Levels(), actual))
    }
    @Test fun exactCentersAndHardwareClamping() {
        val plan = planBands(listOf(60000, 200000), -200, 200, bands)
        assertEquals(mapOf(60000 to -200, 200000 to 0), plan.levels.byFrequency)
        assertTrue(plan.limited)
        assertTrue(runCatching { planBands(listOf(1,1), -1, 1, bands) }.isFailure)
    }
    @Test fun backupRestoresTuningWithoutEnablingRoute() {
        val p = headset.copy(levels = bands, preampDb = -2f, codec = RenderHint.LDAC, autoGain = true)
        val raw = ProfileJson.encode(listOf(baseProfile, p))
        assertFalse(raw.contains("deviceKey"))
        val copy = ProfileJson.decode(raw).single()
        assertNotEquals(p.id, copy.id)
        assertEquals(p.copy(id = copy.id, automatic = false, deviceKey = null), copy)
    }
    @Test fun malformedOrOversizedInputRejected() {
        val valid = ProfileJson.encode(listOf(headset.copy(levels = bands)))
        listOf("{}", "!", valid + "junk", valid.replace("\"version\":1", "\"version\":3"),
            valid.replace("60000","220000"), valid.replace("470","40000"),
            valid.replace("wired", "x".repeat(60)), valid.replace("\"codec\":\"SYSTEM\"","\"codec\":\"bad\"")).forEach {
            assertTrue(it, runCatching { ProfileJson.decode(it) }.isFailure)
        }
        assertTrue(runCatching { ProfileJson.read(ByteArray(ProfileJson.MAX_BYTES+1).inputStream()) }.isFailure)
    }
}
