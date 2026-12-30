package com.adk.audio.platform

import android.media.AudioDeviceInfo
import android.os.Build

internal enum class LegacyRouteKind { LOCAL, BLUETOOTH, REMOTE }
internal data class LegacyRoute(val kind: LegacyRouteKind, val name: String)

private val selectableMediaTypes = buildSet {
    addAll(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID))
    if (Build.VERSION.SDK_INT >= 30) add(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)
    if (Build.VERSION.SDK_INT >= 31) {
        add(AudioDeviceInfo.TYPE_HDMI_EARC)
        add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }
}

/** API 28–32 has no public attributes-to-port query. Keep explicit choices in
 * memory and invalidate them whenever the system route or connected ports change. */
internal class LegacyRoutes {
    private var ports = emptyList<Output>()
    private var route: LegacyRoute? = null
    private var selected: Output? = null

    fun update(connected: List<Output>, hint: LegacyRoute?): Routes {
        if (ports.toSet() != connected.toSet() || route != hint) selected = null
        ports = connected
        route = hint
        return resolve()
    }

    fun choose(output: Output?): Routes {
        if (output == null) selected = null
        else if (output in ports && output.id in resolve().selectableOutputIds) selected = output
        return resolve()
    }

    fun clear() {
        ports = emptyList()
        route = null
        selected = null
    }

    private fun resolve(): Routes {
        val hint = route
        if (hint?.kind == LegacyRouteKind.REMOTE) return Routes(ports)
        // A named, selected Bluetooth route is evidence beyond mere connectivity.
        val automatic = when (hint?.kind) {
            LegacyRouteKind.BLUETOOTH -> ports.singleOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP &&
                    hint.name.isNotBlank() && it.name == hint.name
            }
            LegacyRouteKind.LOCAL -> ports.singleOrNull()?.takeIf {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    (Build.VERSION.SDK_INT >= 30 && it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)
            }
            else -> null
        }
        if (automatic != null) return mediaRoutes(ports, listOf(automatic), Evidence.EXPECTED)
        val selectable = ports.filter { output ->
            if (hint?.kind == LegacyRouteKind.BLUETOOTH) output.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            else output.type in selectableMediaTypes
        }.map { it.id }.toSet()
        val choice = selected?.takeIf { it.id in selectable }
        return if (choice == null) Routes(ports, selectableOutputIds = selectable)
            else mediaRoutes(ports, listOf(choice), Evidence.SELECTED).copy(selectableOutputIds = selectable)
    }
}
