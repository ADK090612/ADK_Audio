package com.adk.audio

import android.media.AudioDeviceInfo
import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class LegacyRoutesTest {
    private val phone = Output(1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone", "phone")
    private val buds = Output(2, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Buds", "buds")
    private val usb = Output(3, AudioDeviceInfo.TYPE_USB_DEVICE, "DAC", "usb")
    private val local = LegacyRoute(LegacyRouteKind.LOCAL, "Device")
    private val bluetooth = LegacyRoute(LegacyRouteKind.BLUETOOTH, "Buds")

    @Test fun selectedBluetoothIsMatchedWithoutTreatingConnectivityAsPlayback() {
        val resolver = LegacyRoutes()
        assertNull(resolver.update(listOf(phone, buds), local).single)
        val route = resolver.update(listOf(phone, buds), bluetooth)
        assertEquals(buds, route.single)
        assertEquals(Evidence.EXPECTED, route.evidence)
        assertFalse(route.canSelectOutput)
        assertNull(resolver.update(listOf(phone, buds), bluetooth.copy(name = "Other")).single)
        assertNull(resolver.update(listOf(phone, buds, buds.copy(id = 9)), bluetooth).single)
    }

    @Test fun soleLocalSpeakerCanBeExpectedButUsbAndWiredNeedConfirmation() {
        val resolver = LegacyRoutes()
        assertEquals(phone, resolver.update(listOf(phone), local).single)
        assertNull(resolver.update(listOf(usb), local).single)
        assertNull(resolver.update(listOf(phone, usb), local).single)
        assertNull(resolver.update(listOf(phone), null).single)
        val wired = usb.copy(type = AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        assertNull(resolver.update(listOf(phone, wired), local).single)
    }

    @Test fun explicitOutputEnablesExistingProfileAndTuningRules() {
        val resolver = LegacyRoutes()
        assertTrue(resolver.update(listOf(phone, usb), local).canSelectOutput)
        val route = resolver.choose(usb)
        assertEquals(Evidence.SELECTED, route.evidence)
        assertEquals(usb, route.single)
        val profile = Profile(id = "dac", deviceKey = "usb", automatic = true)
        val tuning = EarphoneTuning("galaxy-buds4-pro/ON")
        val prefs = Settings(earphones = mapOf("usb" to tuning))
        assertEquals(tuning.applyTo(profile), RouteProfiles(listOf(baseProfile, profile), prefs, null).effective(route))
        val reordered = resolver.update(listOf(usb, phone), local)
        assertEquals(usb, reordered.single)
        assertEquals(Evidence.SELECTED, reordered.evidence)
    }

    @Test fun routeChangesAndDisconnectsInvalidateTheExplicitOutput() {
        val resolver = LegacyRoutes()
        val ports = listOf(phone, usb)
        resolver.update(ports, local)
        resolver.choose(usb)
        assertNull(resolver.update(ports, local.copy(name = "Headphones")).single)
        resolver.choose(usb)
        assertEquals(phone, resolver.update(listOf(phone), local).single)
        assertNull(resolver.update(ports, local).single)
        assertNull(resolver.choose(usb.copy(id = 99)).single)
        resolver.choose(usb)
        resolver.clear()
        assertNull(resolver.update(ports, local).single)
    }

    @Test fun remoteRoutesNeverAcceptALocalOutputAndAutomaticEvidenceWins() {
        val resolver = LegacyRoutes()
        resolver.update(listOf(phone, buds), bluetooth)
        assertEquals(buds, resolver.choose(phone).single)
        assertEquals(buds, resolver.choose(null).single)
        val remote = resolver.update(listOf(phone, buds), LegacyRoute(LegacyRouteKind.REMOTE, "TV"))
        assertFalse(remote.canSelectOutput)
        assertNull(resolver.choose(buds).single)
    }

    @Test fun duplicateAliasesCannotActivateAnotherDevicesCorrection() {
        val resolver = LegacyRoutes()
        resolver.update(listOf(phone, usb, usb.copy(id = 8)), local)
        val selected = resolver.choose(usb)
        assertNull(selected.key)
        assertNull(selected.earphoneKey)
        assertNull(resolver.choose(null).single)
    }

    @Test fun communicationAndVirtualPortsCannotBeSelectedAsMediaOutputs() {
        val resolver = LegacyRoutes()
        val sco = buds.copy(type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        val virtual = usb.copy(type = AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
        val route = resolver.update(listOf(phone, sco, virtual), local)
        assertEquals(setOf(phone.id), route.selectableOutputIds)
        assertNull(resolver.choose(sco).single)
        assertNull(resolver.choose(virtual).single)
        resolver.choose(phone)
        assertEquals(phone, resolver.choose(virtual).single)
    }
}
