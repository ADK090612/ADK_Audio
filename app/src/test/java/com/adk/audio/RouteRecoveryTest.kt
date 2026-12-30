package com.adk.audio

import android.media.AudioDeviceInfo
import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class RouteRecoveryTest {
    private val speaker = Output(3,AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,"phone","speaker")
    private val headset = Output(8,AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,"test","buds")
    private val connected = listOf(speaker,headset)
    private val phone = Profile(id="phone",deviceKey=speaker.key,automatic=true)
    private val buds = Profile(id="buds",deviceKey=headset.key,automatic=true,spatial=true)
    private val tuning = EarphoneTuning("galaxy-buds3/ON")
    private val settings = Settings(earphones=mapOf("buds" to tuning))
    private val choice = RouteProfiles(listOf(baseProfile,phone,buds),settings,null)
    private fun route(o: Output) = mediaRoutes(connected,listOf(o),Evidence.EXPECTED)

    @Test fun switchWhileBothRemainConnectedResolvesAllAudioAtOnce() {
        assertEquals(phone,choice.effective(route(speaker)))
        val before = choice.copy(manual=ManualChoice(BASE,route(speaker).selectionIdentity))
        assertEquals(baseProfile,before.select(route(speaker)))
        assertEquals(tuning.applyTo(buds),before.effective(route(headset)))
        assertEquals(tuning.applyTo(buds),choice.effective(route(headset.copy(name="",key=null))))
        assertEquals(phone,choice.effective(route(speaker)))
        assertEquals(phone,choice.effective(route(speaker.copy(id=99))))
    }

    @Test fun dualBluetoothPortsAreDistinctButSameTransportDuplicatesStillNeedConfirmation() {
        val a = headset.copy(key="name:legacy")
        val b = a.copy(type=26,id=26)
        val named = separateBluetoothPorts(listOf(a,b))
        val classic = mediaRoutes(named,listOf(a),Evidence.EXPECTED)
        val le = mediaRoutes(named,listOf(b),Evidence.EXPECTED)
        assertEquals(a.key,classic.key)
        assertNotNull(le.key)
        assertNotEquals(classic.key,le.key)
        assertFalse(le.key!!.contains(a.name))
        val collision = separateBluetoothPorts(listOf(a,b,b.copy(id=27)))
        assertNull(mediaRoutes(collision,listOf(b),Evidence.EXPECTED).key)
    }

    @Test fun transientlyMissingOrDuplicateOutputsNeverKeepOldEq() {
        val lost = mediaRoutes(listOf(speaker),listOf(headset),Evidence.EXPECTED)
        assertNull(lost.single)
        assertEquals(baseProfile,choice.effective(lost))
        val duplicate = mediaRoutes(connected + headset.copy(id=80),listOf(headset),Evidence.EXPECTED)
        assertEquals(baseProfile,choice.effective(duplicate))
        assertEquals(baseProfile,choice.effective(mediaRoutes(connected,connected,Evidence.EXPECTED)))
    }

    @Test fun roomAndPostFailuresAreRetriedIndependentlyOfEqualizerSuccess() {
        val success = EqualizerState(phase=EffectPhase.CONFIRMED,verifiedChannels=2)
        assertTrue(success.copy(hall=HallState(HallStatus.FAILED)).needsRecovery())
        assertTrue(success.copy(spatialError="PostEQ").needsRecovery())
        assertTrue(success.copy(preampError="InputGain").needsRecovery())
        assertFalse(success.copy(verifiedChannels=12,requestedChannels=2).needsRecovery())
        assertFalse(success.copy(hall=HallState(HallStatus.UNSUPPORTED)).needsRecovery())
        assertFalse(success.copy(phase=EffectPhase.NO_CONTROL).needsRecovery())
        assertFalse(success.needsRecovery())
    }

    @Test fun disabledDeviceSelectionPreservesManuallySelectedSettings() {
        val manual = choice.copy(prefs = settings.copy(automatic=false, selectedId="phone"))
        assertEquals(phone,manual.select(route(headset)))
        assertEquals(phone,manual.select(route(speaker)))
    }
}
