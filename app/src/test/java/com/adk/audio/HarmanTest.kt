package com.adk.audio

import android.media.AudioDeviceInfo
import androidx.datastore.preferences.core.*
import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class HarmanTest {
    private val a = Output(1, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "A", "a".repeat(64))
    private val b = Output(2, AudioDeviceInfo.TYPE_BLE_HEADSET, "B", "name:" + "b".repeat(64))
    private val speaker = Output(3, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone", a.key)
    private val manual = Profile(id = "custom", levels = Levels(mapOf(125000 to 220)), preampDb = -2f)
    private val choices = mapOf(a.key!! to EarphoneTuning("galaxy-buds3/ON"),
        b.key!! to EarphoneTuning("wf-1000xm4/OFF"))
    private fun at(vararg outputs: Output) = Routes(outputs.toList(), outputs.toList(), Evidence.EXPECTED)

    @Test fun opraCorrectionsRespectExistingBandLimits() {
        val curves = EarphoneCatalog.curves
        assertEquals(145, curves.size)
        assertEquals(114, curves.map { it.model }.distinct().size)
        assertEquals(4, curves.count { it.anc == Anc.AMBIENT })
        for (curve in curves) {
            assertSame(curve, EarphoneCatalog.find(curve.id))
            assertEquals(GraphicBands.centers, curve.correction.byFrequency.keys.toList())
            val values = curve.correction.byFrequency.values.toList()
            curve.bandMb.forEachIndexed { i, band ->
                val expected = if (i == 8) band.coerceIn(-300, 300) else band.coerceIn(-900, 600)
                assertEquals(expected, values[i])
            }
            assertTrue(curve.credit.startsWith("AutoEQ · Measured by "))
            assertEquals("OPRA EQ", curve.target)
            assertEquals(0, values.last())
        }
    }

    @Test fun routeChangesNeverCarryTheCorrectionToAnotherOutput() {
        val first = at(a).tunedProfile(manual, choices)
        assertEquals(listOf(590,230,-80,-50,-140,-310,50,450,180,0),first.levels.byFrequency.values.toList())
        assertEquals(-7.4f, first.gainFor(first.levels), .001f)
        assertTrue(first.autoGain)
        val other = at(b).tunedProfile(manual,choices)
        assertNotEquals(first.levels, other.levels)
        assertEquals(first,at(a).tunedProfile(manual, choices))
        assertSame(manual,at(a,b).tunedProfile(manual,choices))
        assertSame(manual,at(speaker).tunedProfile(manual,choices))
        assertSame(manual,at(a.copy(key=null)).tunedProfile(manual,choices))
        assertTrue(at(a.copy(key="port:4")).earphoneKey!!.startsWith("temp:"))
        assertNull(Routes(listOf(a,a.copy(id=4)),listOf(a)).earphoneKey)
        assertSame(manual,at(a).tunedProfile(manual,emptyMap()))
        assertEquals(220, manual.levels.byFrequency[125000])
        assertFalse(manual.autoGain)
    }

    @Test fun noiseModesAreExplicitAndIndependent() {
        fun tune(mode: String) = EarphoneTuning("galaxy-buds3/" + mode).applyTo(manual)
        assertNotEquals(tune("ON").levels, tune("OFF").levels)
        assertSame(manual, tune("AMBIENT"))
        assertNull(EarphoneCatalog.find("galaxy-buds4-pro/OFF"))
        assertNull(EarphoneCatalog.suggest("Galaxy Buds4 Pro"))
        assertNull(EarphoneCatalog.suggest("SM-R640"))
        assertEquals("galaxy-buds3",EarphoneCatalog.suggest("Galaxy Buds3"))
        assertEquals("galaxy-buds-live",EarphoneCatalog.suggest("Galaxy Buds Live"))
        assertEquals("galaxy-buds-plus",EarphoneCatalog.suggest("Galaxy Buds+"))
        assertNull(EarphoneCatalog.suggest("Galaxy Buds4"))
        assertNull(EarphoneCatalog.suggest("AirPods Pro"))
        assertEquals("oe-wh-1000xm4", EarphoneCatalog.suggest("WH-1000XM4"))
        assertNull(EarphoneCatalog.suggest("WH-1000XM4 Plus"))
    }

    @Test fun unspecifiedModesNeverReuseRetiredAncData() {
        for (id in EarphoneCatalog.retiredModels.keys) {
            assertNull(EarphoneCatalog.find(id))
            assertSame(manual, EarphoneTuning(id).applyTo(manual))
            assertNull(EarphoneTuning.decode(EarphoneTuning(id).encode(a.key!!)))
        }
        assertNotNull(EarphoneCatalog.find("galaxy-buds3-pro/UNSPECIFIED"))
        assertNotNull(EarphoneCatalog.find("liberty-4-pro/UNSPECIFIED"))
        assertEquals(setOf(Anc.UNSPECIFIED, Anc.ON, Anc.OFF, Anc.AMBIENT),
            EarphoneCatalog.curves.filter { it.model == "galaxy-buds2-pro" }.map { it.anc }.toSet())
    }

    @Test fun settingsMigrationPermanentlyRemovesOnlyRetiredBindings() = runBlocking {
        val key = stringSetPreferencesKey("earphone_tunings_v1")
        val background = booleanPreferencesKey("background")
        val keep = choices.getValue(a.key!!).adjust(125000, 180).encode(a.key!!)
        val retired = EarphoneCatalog.retiredModels.keys.map { EarphoneTuning(it).encode(b.key!!) }
        val before = preferencesOf(key to (retired + keep).toSet(), background to false)
        assertTrue(RemoveRetiredTunings.shouldMigrate(before))
        val after = RemoveRetiredTunings.migrate(before)
        assertEquals(setOf(keep), after[key])
        assertEquals(false, after[background])
        assertFalse(RemoveRetiredTunings.shouldMigrate(after))
        assertEquals(after, RemoveRetiredTunings.migrate(after))
    }

    @Test fun savedBindingsValidateOutputAndKeepPersonalEditsLocal() {
        for ((key, value) in choices) {
            val edited = value.adjust(125000, -100)
            assertEquals(key to edited, EarphoneTuning.decode(edited.encode(key)))
            assertEquals(-100, edited.applyTo(manual).levels.byFrequency[125000])
            assertEquals(value, edited.adjust(125000, value.curve!!.correction.byFrequency.getValue(125000)))
            assertNull(EarphoneTuning.decode(value.encode("not-a-device-key")))
            assertNull(EarphoneTuning.decode(value.encode(key) + "125000=1501"))
            assertNull(EarphoneTuning.decode(value.encode(key) + "5=0"))
        }
    }

    @Test fun registeredModelSurvivesBackupWithoutActivatingAnyOutput() {
        val p = manual.copy(name = "Daily", earphoneId = "aero/AMBIENT", deviceKey = a.key, automatic = true)
        val saved = ProfileJson.encode(listOf(p))
        val restored = ProfileJson.decode(saved).single()
        assertEquals("aero/AMBIENT", restored.earphoneId)
        assertNull(restored.deviceKey)
        assertFalse(restored.automatic)
        assertEquals(manual.levels, restored.levels)
        assertNull(ProfileJson.decode(saved.replace("aero/AMBIENT","invalid")).single().earphoneId)
        val unnamed = at(a.copy(key = null, name = ""))
        val ephemeral = unnamed.earphoneKey!!
        val tuning = EarphoneTuning(restored.earphoneId!!)
        assertNull(EarphoneTuning.decode(tuning.encode(ephemeral)))
        val once = mapOf(ephemeral to tuning)
        assertNotEquals(manual.levels, unnamed.tunedProfile(restored, once).levels)
        assertEquals(manual.levels, at(b).tunedProfile(restored, once).levels)
    }

    @Test fun standardOpenOverlapIsVisibleEvenWithoutDebugSnapshots() {
        val book = SessionBook()
        book.receive(41, "one", true)
        assertFalse(book.ambiguous)
        book.receive(57, "two", true)
        assertFalse(book.ambiguous)
        assertEquals(listOf(57,41), book.targets.map { it.id })
        book.receive(73, "three", true)
        assertTrue(book.ambiguous)
        assertEquals(listOf(73,57), book.targets.map { it.id })
        book.receive(73, "three", false)
        book.receive(57, "two", false)
        assertFalse(book.ambiguous)
        assertEquals(41, book.active?.id)
    }
}
