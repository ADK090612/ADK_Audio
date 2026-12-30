package com.adk.audio

import android.media.AudioDeviceInfo
import com.adk.audio.data.Levels
import com.adk.audio.data.Profile
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class DeviceProjectionTest {
    private val coarse = listOf(60000, 230000, 910000, 3600000, 14000000)
    private fun project(saved: Levels) = GraphicBands.forDevice(saved, coarse, -1500, 1500)

    @Test fun eachOctaveContributesAndEditsRetainTheOriginalCurve() {
        GraphicBands.centers.forEachIndexed { index, frequency ->
            val source = GraphicBands.adjust(Levels(), frequency, 300)
            val projection = project(source)
            assertTrue(projection.limited)
            assertEquals(5, projection.levels.byFrequency.size)
            assertTrue(projection.levels.byFrequency.values.any { it > 0 })
            val edited = GraphicBands.adjust(source, GraphicBands.centers[(index + 1) % 10], -200)
            assertEquals(300, edited.byFrequency[frequency])
            assertEquals(10, edited.byFrequency.size)
            assertEquals(-4.5f, Profile(autoGain = true).gainFor(edited), .001f)
        }
    }

    @Test fun sparseSourceAndDenseSourceHaveTheSameProjection() {
        val sparse = Levels(mapOf(125000 to 300))
        val dense = GraphicBands.plan(sparse).levels
        assertEquals(project(dense), project(sparse))
        val values = project(sparse).levels.byFrequency
        assertEquals(56, values.getValue(60000))
        assertEquals(84, values.getValue(230000))
        assertEquals(0, values.getValue(910000))
        assertEquals(0, values.getValue(14000000))
        assertEquals(dense, GraphicBands.forDevice(dense, GraphicBands.centers, -1500, 1500).levels)
        val legacy = Levels(mapOf(910000 to -120))
        assertEquals(-120, project(legacy).levels.byFrequency[910000])
    }

    @Test fun editingOnCoarseOutputsKeepsTheOtherNineValuesAcrossBackup() {
        val original = Levels(GraphicBands.centers.mapIndexed { i, f -> f to (i * 50 - 200) }.toMap())
        val projected = project(original)
        assertEquals(5, projected.levels.byFrequency.size)
        for (f in GraphicBands.centers) {
            val saved = Profile(name = "test", levels = GraphicBands.adjust(original, f, -450))
            val restored = com.adk.audio.data.ProfileJson.decode(com.adk.audio.data.ProfileJson.encode(listOf(saved))).single()
            assertEquals(original.with(f, -450), GraphicBands.plan(restored.levels).levels)
        }
    }

    @Test fun edgesRoundAndClampWithoutShiftingFlatCurves() {
        val source = Levels(GraphicBands.centers.associateWith { 345 })
        for (centers in listOf(coarse, coarse.reversed(), listOf(50000), listOf(42000, 42500, 43000))) {
            assertTrue(GraphicBands.forDevice(source, centers, -500, 500).levels.byFrequency.values.all { it == 345 })
            assertTrue(GraphicBands.forDevice(source, centers, -100, 100).levels.byFrequency.values.all { it == 100 })
        }
        assertTrue(runCatching { GraphicBands.forDevice(source, listOf(0), -1, 1) }.isFailure)
    }

    @Test fun differentPortsAndAliasesAreConservative() {
        val a = Output(1, 8, "Buds", "name:alias")
        val b = a.copy(id = 2, type = 26)
        assertNull(Routes(listOf(a,b), listOf(b), Evidence.EXPECTED).key)
        assertNull(Routes(listOf(a), listOf(b), Evidence.EXPECTED).key)
        val first = Routes(listOf(a), listOf(a), Evidence.EXPECTED)
        val next = a.copy(id = 7)
        val again = Routes(listOf(next), listOf(next), Evidence.EXPECTED)
        assertEquals(first.selectionIdentity, again.selectionIdentity)
        assertNotEquals(first.selectionIdentity, Routes().selectionIdentity)
        val usb = outputAlias(AudioDeviceInfo.TYPE_USB_HEADSET, "USB DAC", "phone")
        assertTrue(usb?.startsWith("name:") == true)
        assertFalse(usb!!.contains("USB DAC"))
        assertNotEquals(usb, outputAlias(AudioDeviceInfo.TYPE_HDMI, "USB DAC", "phone"))
        assertNull(outputAlias(AudioDeviceInfo.TYPE_USB_DEVICE, "phone", "phone"))
        assertEquals("port:4", outputAlias(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "phone", "phone"))
        assertNull(outputAlias(AudioDeviceInfo.TYPE_TELEPHONY, "phone", "phone"))
    }
}
