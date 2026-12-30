package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class EditorPolicyTest {
    private val key = EqScope("one", BASE, "out")
    private val initial = EqFrame(baseProfile, null)
    private val saved = initial.capture("Original")

    @Test fun undoRedoSaveAndBranch() {
        val first = EqHistory(key, initial, saved)
        val second = first.observe(key, initial.copy(preampDb = -4f))
        assertTrue(second.dirty)
        assertFalse(checkNotNull(second.move(false)).dirty)
        val again = checkNotNull(second.move(false)?.move(true))
        assertEquals(second, again)
        val third = again.copy(saved = again.current.capture("Copy"))
        assertFalse(third.dirty)
        val back = checkNotNull(third.move(false))
        assertTrue(back.dirty)
        assertEquals("Copy", back.saved?.name)
        assertNull(back.observe(key, initial.copy(autoGain = true)).move(true))
        assertSame(second, second.observe(key, second.current))
    }
    @Test fun boundedEditsNeverRestoreAnotherDeviceOrRoom() {
        var doc = EqHistory(key, initial, saved)
        repeat(90) { doc = doc.observe(key, initial.copy(preampDb = -it/10f)) }
        assertEquals(50,doc.past.size)
        val room = baseProfile.copy(venueId="concert", spatial=true, hallEnabled=true, favorite=true)
        assertEquals(room.copy(preampDb = -8.9f), doc.current.apply(room))
        val switched = doc.observe(key.copy(route = "next"),initial)
        assertNull(switched.move(false))
        assertNull(switched.saved)
        assertNull(doc.observe(key.copy(profileId = "next"),initial).saved)
    }
    @Test fun undoRestoresHarmanCurveAndEdits() {
        val curve = EarphoneTuning("oe-wh-1000xm5/UNSPECIFIED").adjust(GraphicBands.centers.first(), -121)
        val tuned = initial.copy(tuning = curve)
        val doc = EqHistory(key, tuned, tuned.capture("Room"))
        val manual = doc.observe(key, tuned.load(saved))
        assertTrue(manual.dirty)
        assertEquals(tuned, manual.move(false)?.current)
        assertEquals(tuned,initial.load(checkNotNull(doc.saved)))
    }
    @Test fun independentFiltersNeverDisableTheEqualizer() {
        val p = baseProfile.copy(hallEnabled=true,spatial=true,preampDb=-4f)
        var calls = 0
        val resolver = AppEffects { calls++; listOf("a") }
        val target = Session(17,"",uid = 10001)
        assertSame(p,resolver.filter(p,target,Settings()))
        assertEquals(0,calls)
        val prefs = Settings(hallApps=setOf("a"),spatialApps=setOf("b"))
        assertEquals(p.copy(spatial=false),resolver.filter(p,target,prefs))
        assertEquals(p.copy(spatial=false,hallEnabled=false),resolver.filter(p,target,prefs.copy(hallApps=emptySet())))
        assertEquals(1,calls)
        assertEquals(p.copy(hallEnabled=false),resolver.filter(p,Session(22,"b"),prefs))
        assertEquals(p.copy(spatial=false,hallEnabled=false),resolver.filter(p,Session(3,""),prefs))
        assertSame(p,resolver.filter(p,Session(21,"local",true),prefs))
    }
    @Test fun ambiguousUidAndMismatchedOwnerAreNotSelected() {
        val p = baseProfile.copy(hallEnabled=true,spatial=true)
        val prefs = Settings(hallApps=setOf("a"))
        val resolver = AppEffects { listOf("a","other") }
        assertEquals(p.copy(hallEnabled=false),resolver.filter(p,Session(22,"",uid=10002),prefs))
        assertSame(p,resolver.filter(p,Session(22,"a",uid=10002),prefs))
        assertEquals(p.copy(hallEnabled=false),AppEffects { listOf("other") }.filter(p,Session(22,"a",uid=10002),prefs))
    }
}
