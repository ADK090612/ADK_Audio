package com.adk.audio

import androidx.datastore.preferences.core.*
import com.adk.audio.data.*
import com.adk.audio.platform.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MixSafetyTest {
    private val output = Output(1, 2, "speaker", "one")
    private val hardware = listOf(60000,230000,910000,3600000,14000000)

    @Test fun removesOnlyLegacyMixFlag() = runBlocking {
        val old = booleanPreferencesKey("mix_compatibility")
        val enabled = booleanPreferencesKey("enabled")
        val s = preferencesOf(old to true, enabled to true)
        assertTrue(RemoveLegacyMix.shouldMigrate(s))
        val next = RemoveLegacyMix.migrate(s)
        assertNull(next[old])
        assertEquals(true, next[enabled])
        assertFalse(RemoveLegacyMix.shouldMigrate(next))
    }

    @Test fun trialRequiresTimelyConfirmationOnSameDevice() {
        val trial = MixTrial()
        assertFalse(trial.mode.selected)
        trial.start(output,100)
        assertTrue(trial.valid(output,15099))
        assertFalse(trial.valid(output,15100))
        trial.accept(output,15100)
        assertEquals(MixMode.OFF,trial.mode)
        trial.start(output,20000)
        trial.accept(output.copy(id=2),20001)
        assertFalse(trial.mode.selected)
        trial.start(output,40000)
        trial.accept(output,40500)
        assertTrue(trial.valid(output,99999))
        assertFalse(trial.valid(null,99999))
        assertFalse(trial.valid(output.copy(id=5),99999))
        trial.stop(true)
        assertFalse(trial.mode.selected)
        assertFalse(MixTrial().mode.selected)
    }

    @Test fun hardwareCopyNeverBoostsOrOverwritesGraphicCurve() {
        val curve = Levels(GraphicBands.centers.mapIndexed { i, f -> f to (i*300 - 1200) }.toMap())
        val p = Profile(levels = curve, preampDb = 6f, spatial = true)
        val result = mixBandPlan(p,hardware,-1500,1500)
        assertEquals(5,result.levels.byFrequency.size)
        assertTrue(result.levels.byFrequency.values.all { it in -1500..0 })
        assertEquals(0,result.levels.byFrequency.values.maxOrNull())
        assertEquals(10,p.levels.byFrequency.size)
        assertEquals(1500,p.levels.byFrequency.values.last())
        assertEquals(curve,GraphicBands.preview(p.levels).readback)
    }

    @Test fun cutOnlyUsesSameProjectionOnCoarseHardware() {
        val p = Profile(levels=Levels(mapOf(125000 to 300)),autoGain=true)
        val plan = mixBandPlan(p,hardware,-1500,1500)
        val normal = GraphicBands.forDevice(p.levels,hardware,-1500,1500)
        assertEquals(normal.levels.byFrequency.mapValues { it.value - 450 },plan.levels.byFrequency)
        assertTrue(plan.levels.byFrequency.values.all { it <= 0 })
        assertTrue(plan.levels.byFrequency.getValue(60000) > -450)
        assertTrue(plan.levels.byFrequency.getValue(230000) > -450)
        assertEquals(setOf(0),mixBandPlan(p,hardware,0,1500).levels.byFrequency.values.toSet())
    }

    @Test fun trimHandledWithoutDynamics() {
        val flat = Profile(preampDb = -8f)
        assertEquals(setOf(-800),mixBandPlan(flat, hardware,-1500,1500).levels.byFrequency.values.toSet())
        val boost = flat.copy(levels = Levels(GraphicBands.centers.associateWith { 500 }), autoGain=true)
        assertEquals(setOf(-150),mixBandPlan(boost,hardware,-1500,1500).levels.byFrequency.values.toSet())
    }
}
