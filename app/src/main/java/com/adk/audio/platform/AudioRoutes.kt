package com.adk.audio.platform

import android.content.Context
import android.media.MediaRouter
import android.os.Looper
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import java.security.MessageDigest

private val addressPattern = Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}")
private val bluetoothMedia = buildSet {
    add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
    add(AudioDeviceInfo.TYPE_HEARING_AID)
    if (Build.VERSION.SDK_INT >= 31) {
        add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }
}

private fun digestKey(value: String) = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

// Preserve existing Bluetooth aliases. A port binding identifies the connector, not the attached unit.
internal fun outputAlias(type: Int, name: String, model: String): String? {
    val usable = name.isNotBlank() && name != model
    return when (type) {
        in bluetoothMedia -> if (usable) "name:" + digestKey(name) else null
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY ->
            if (usable) "name:" + digestKey("$type/$name") else null
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC ->
            if (usable) "name:" + digestKey("$type/$name") else "port:$type"
        else -> null
    }
}

// Some phones expose both Classic and LE ports for one Bluetooth display name.
// Keep the original A2DP alias. Disambiguate the LE port only when both are present.
// Multiple devices of the same transport remain ambiguous, as do unnamed ports.
internal fun separateBluetoothPorts(ports: List<Output>): List<Output> {
    return ports.map { port ->
        if (port.type == AudioDeviceInfo.TYPE_BLE_HEADSET && port.key?.startsWith("name:") == true &&
            ports.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.key == port.key }) {
            port.copy(key = "name:" + digestKey("LE/" + port.name))
        } else port
    }
}

private fun AudioDeviceInfo.output(): Output {
    val type = type
    val identity = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "internal"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID ->
            runCatching { address }.getOrNull()?.uppercase()?.takeIf {
                it.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")) &&
                    it !in listOf("02:00:00:00:00:00", "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")
            }
        else -> null
    }
    val label = runCatching { productName.toString().trim().take(80) }.getOrDefault("")
        .takeUnless { addressPattern.containsMatchIn(it) }.orEmpty()
    val key = identity?.let { digestKey("$type/$it") } ?: outputAlias(type, label, Build.MODEL)
    return Output(id, type, label, key)
}

// Only hashed identities are persisted. A nameless jack or headset requires a fresh
// confirmation each connection. An ambiguous alias is never a binding target.
internal val Routes.earphoneKey: String? get() = when (single?.type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> single?.let { output ->
        when {
            connected.none { it.id == output.id && it.type == output.type } -> null
            output.key == null || output.key.startsWith("port:") -> "temp:" + output.type + "/" + output.id
            else -> key
        }
    }
    else -> null
}

internal fun Routes.tunedProfile(raw: com.adk.audio.data.Profile,
    choices: Map<String, com.adk.audio.data.EarphoneTuning>) =
    earphoneKey?.let { choices[it] }?.applyTo(raw) ?: raw

// Use the connected port's identity even when the expected route omits the product name.
internal fun mediaRoutes(connected: List<Output>, routes: List<Output>, evidence: Evidence): Routes {
    val matched = routes.map { selected ->
        connected.singleOrNull { it.type == selected.type && it.id == selected.id }
            ?: connected.singleOrNull { selected.key != null && it.key == selected.key && it.type == selected.type }
            ?: return Routes(connected)
    }
    return Routes(connected, matched, if (matched.isEmpty()) Evidence.UNKNOWN else evidence)
}

class AudioRoutes(
    private val context: Context, private val handler: Handler,
    private val playbackChanged: () -> Unit, private val changed: (Routes) -> Unit
) {
    private val manager = context.getSystemService(AudioManager::class.java)!!
    private val main = Handler(Looper.getMainLooper())
    private val router by lazy { context.getSystemService(MediaRouter::class.java) }
    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var track: AudioTrack? = null
    private var observing = false
    private val legacy = LegacyRoutes()
    private var legacyRoute: LegacyRoute? = null
    private fun readLegacyRoute() {
        if (Build.VERSION.SDK_INT >= 33) return
        main.post {
            val hint = runCatching {
                router?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)?.let { route ->
                    val kind = when {
                        route.playbackType == MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE -> LegacyRouteKind.REMOTE
                        route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH -> LegacyRouteKind.BLUETOOTH
                        route === router?.defaultRoute -> LegacyRouteKind.LOCAL
                        else -> return@let null
                    }
                    LegacyRoute(kind, route.name.toString())
                }
            }.getOrNull()
            handler.post {
                if (observing && legacyRoute != hint) {
                    legacyRoute = hint
                    transition()
                }
            }
        }
    }
    // A device can remain connected while the media panel changes its selected output.
    // No active discovery, forced routing or recurring poll. Audio policy may settle after
    // the first callback, so read once immediately and twice more during a short transition.
    private val settle = Runnable { refresh() }
    private val routerEvent = Runnable { transition() }
    private val routerCallback = object : MediaRouter.SimpleCallback() {
        private fun signal() {
            readLegacyRoute()
            handler.removeCallbacks(routerEvent)
            handler.post(routerEvent)
        }
        override fun onRouteSelected(r: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = signal()
        override fun onRouteUnselected(r: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = signal()
        override fun onRouteChanged(r: MediaRouter, info: MediaRouter.RouteInfo) {
            if (r.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO) == info) signal()
        }
    }
    private val routeListener = AudioRouting.OnRoutingChangedListener { transition() }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = transition()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = transition()
    }
    fun transition() {
        if (!observing) return
        handler.removeCallbacks(settle)
        refresh()
        handler.postDelayed(settle, 110L)
        handler.postDelayed(settle, 620L)
    }
    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            if (!observing) return
            playbackChanged()
            handler.removeCallbacks(routerEvent)
            handler.post(routerEvent)
        }
    }
    fun start() {
        if (observing) return
        observing = true
        runCatching { manager.registerAudioDeviceCallback(devices, handler) }
        runCatching { manager.registerAudioPlaybackCallback(playback, handler) }
        main.post { runCatching { router?.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routerCallback, 0) } }
        readLegacyRoute()
        transition()
    }
    fun stop() {
        observing = false
        legacy.clear()
        legacyRoute = null
        handler.removeCallbacks(settle)
        handler.removeCallbacks(routerEvent)
        main.post { runCatching { router?.removeCallback(routerCallback) } }
        watch(null)
        runCatching { manager.unregisterAudioDeviceCallback(devices) }
        runCatching { manager.unregisterAudioPlaybackCallback(playback) }
    }
    fun watch(value: AudioTrack?) {
        if (track !== value) {
            runCatching { track?.removeOnRoutingChangedListener(routeListener) }
            track = value
            runCatching { value?.addOnRoutingChangedListener(routeListener, handler) }
        }
        refresh()
    }
    fun choose(output: Output?) {
        if (!observing || Build.VERSION.SDK_INT >= 33 || track != null) return
        refresh() // Validate against a fresh connection snapshot before accepting a UI choice.
        changed(legacy.choose(output))
    }
    fun refresh() {
        if (!observing) return
        val result = runCatching {
            val all = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.output() }
            val connected = separateBluetoothPorts(all.filterNot { device ->
                device.type == AudioDeviceInfo.TYPE_TELEPHONY || device.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ||
                    (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO && all.any {
                        it.type in bluetoothMedia && it.name == device.name
                    })
            })
            val current = track
            val actual = runCatching {
                when {
                    current == null || current.playState != AudioTrack.PLAYSTATE_PLAYING -> emptyList()
                    Build.VERSION.SDK_INT >= 36 -> current.routedDevices
                    else -> listOfNotNull(current.routedDevice)
                }.map { it.output() }
            }.getOrDefault(emptyList())
            val predicted = if (actual.isEmpty() && Build.VERSION.SDK_INT >= 33) {
                runCatching { manager.getAudioDevicesForAttributes(media).map { it.output() } }.getOrDefault(emptyList())
            } else emptyList()
            when {
                actual.isNotEmpty() -> mediaRoutes(connected, actual, Evidence.PLAYER)
                predicted.isNotEmpty() -> mediaRoutes(connected, predicted, Evidence.EXPECTED)
                Build.VERSION.SDK_INT < 33 -> legacy.update(connected, legacyRoute)
                else -> Routes(connected)
            }
        }
        changed(result.getOrElse { legacy.clear(); Routes(failed = true) })
    }
}
