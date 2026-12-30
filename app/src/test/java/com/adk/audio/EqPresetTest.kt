package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class EqPresetTest {
    private val buds = EarphoneCatalog.find("galaxy-buds3-pro/ON")!!
    private val sony = EarphoneCatalog.find("oe-wh-1000xm5/UNSPECIFIED")!!
    private val manual = Profile(levels = Levels(mapOf(1000000 to 130, 16000000 to -50)), preampDb = -4f)
    private val pop = EqPreset.capture("  나만의 EQ  ", manual, null)

    @Test fun manualIsIndependentOfRoomAndDevice() {
        val p = Profile(name = "office", deviceName = "private", deviceKey = "key", spatial = true,
            hallEnabled = true, wet = 55, customRoom = true, room = RoomSpec(width = 35))
        val result = pop.applyManual(p)
        assertEquals("나만의 EQ", pop.name)
        assertEquals(p.copy(levels = GraphicBands.plan(manual.levels).levels, preampDb = -4f),result)
        assertEquals(10,pop.levels.byFrequency.size)
        assertEquals(pop, EqPreset.capture(pop.name, result, null))
        assertEquals(-4f,pop.preampDb,0f)
    }

    @Test fun separateHarmanTargetsAndCalibratedHeadphones() {
        assertEquals(36, EarphoneCatalog.curves.filter { it.source == Source.G }.map { it.model }.distinct().size)
        assertEquals("Harman IE 2019", buds.target)
        assertEquals("Harman OE 2018", sony.target)
        assertEquals(-660, sony.correction.byFrequency[125000])
        val on = EarphoneCatalog.find("oe-life-q30/ON")!!
        val off = EarphoneCatalog.find("oe-life-q30/OFF")!!
        assertNotEquals(on.correction, off.correction)
    }

    @Test fun copyReplacesOnlyOldCorrectionEvenWhenSwitchingTargetTypes() {
        val first = pop.adapt("이어폰", buds).first
        val second = first.adapt("헤드폰", sony).first
        assertEquals(pop.adapt("헤드폰", sony).first, second)
        assertEquals(first, second.adapt("이어폰", buds).first)
        assertEquals(first, first.adapt("이어폰", buds).first)
        assertEquals(250, second.levels.byFrequency[1000000])
        assertEquals(-50, second.levels.byFrequency[16000000])
        assertEquals(130, pop.levels.byFrequency[1000000])
        assertNull(pop.curveId)
        assertTrue(second.autoGain)
        assertTrue(runCatching { second.applyManual(manual) }.isFailure)
        assertEquals(second, EqPreset.capture(second.name, manual, second.tuning()))
    }

    @Test fun editedAutoEqTransfersTheDifferenceWithoutChangingTheOriginal() {
        val tuning = EarphoneTuning(buds.id).adjust(125000, 180)
        val snap = EqPreset.capture("Test",manual,tuning)
        val (copy,limited) = snap.adapt("Copy",sony)
        assertFalse(limited)
        assertEquals(180, snap.levels.byFrequency[125000])
        assertEquals(-410, copy.levels.byFrequency[125000])
        assertEquals(tuning,snap.tuning())
        assertEquals(setOf(125000),copy.tuning().edits.byFrequency.keys)
        val max = pop.copy(levels = pop.levels.with(1000000,1500))
        val (bounded, clipped) = max.adapt("peak", sony)
        assertTrue(clipped)
        assertEquals(1500,bounded.levels.byFrequency[1000000])
        assertTrue(bounded.tuning().applyTo(manual).gainFor(bounded.levels) < -15f)
    }

    @Test fun presetOnlyBackupAndConflictHandling() {
        val name = "Title"
        assertEquals("title (3)",EqPreset.uniqueName("title",listOf(name,"TITLE (2)")))
        val long = "x".repeat(48)
        assertEquals(48,EqPreset.uniqueName(long,listOf(long)).length)
        val items = listOf(pop,pop.adapt("buds",buds).first,pop.adapt("sony",sony).first)
        val json = ProfileJson.encode(listOf(baseProfile),items)
        val result = ProfileJson.archive(json)
        assertTrue(result.profiles.isEmpty())
        assertEquals(items,result.presets)
        assertFalse(json.contains("deviceKey"))
        assertTrue(ProfileJson.archive(ProfileJson.encode(listOf(manual.copy(name = "test")))).presets.isEmpty())
        assertTrue(runCatching { ProfileJson.archive(json.replace(sony.id,"fake")) }.isFailure)
        assertTrue(runCatching { pop.copy(name = " ") }.isFailure)
        assertTrue(runCatching { pop.copy(name = "x".repeat(49)) }.isFailure)
        assertTrue(runCatching { pop.copy(levels = Levels()) }.isFailure)
    }
}
