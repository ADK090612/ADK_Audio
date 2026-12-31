package com.adk.audio.platform

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.adk.audio.MainActivity
import com.adk.audio.R
import com.adk.audio.data.Language
import com.adk.audio.data.Profile
import com.adk.audio.localized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RegistrationLedger(
    val seen: Set<String> = emptySet(),
    val pending: Set<String> = emptySet(),
    val models: Map<String, String> = emptyMap()
) {
    fun connect(keys: Set<String>, registered: Set<String> = emptySet()): RegistrationLedger {
        val fresh = keys - seen - registered - models.keys
        return copy(seen = seen + keys, pending = (pending + fresh) - registered - models.keys)
    }
    fun dismiss(key: String) = copy(pending = pending - key)
    fun register(key: String, model: String) = copy(seen = seen + key,
        pending = pending - key, models = models + (key to model))
    fun persisted() = copy(seen = seen.filterNot(::temporaryRegistration).toSet(),
        pending = pending.filterNot(::temporaryRegistration).toSet(),
        models = models.filterKeys { !temporaryRegistration(it) })
}

private fun temporaryRegistration(key: String) = key.startsWith("temp:")

internal fun Routes.registrationDevices(): Map<String, Output> = connected.filter { output ->
    output.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC)
}.associateBy { output ->
    unique(output)?.takeUnless { it.startsWith("port:") } ?: "temp:${output.type}/${output.id}"
}

internal data class RegistrationState(
    val connected: Map<String, Output> = emptyMap(),
    val ledger: RegistrationLedger = RegistrationLedger(),
    val requested: String? = null
) {
    val next: String? get() = requested?.takeIf { it in connected && it in ledger.pending }
        ?: connected.keys.firstOrNull { it in ledger.pending }
}

// This install-local ledger stores model labels separately from EQ and profiles.
// Temporary/ambiguous ports never become persistent device bindings.
internal class DeviceRegistrations(private val context: Context) {
    private val prefs = context.getSharedPreferences("device_registration_v1", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val posted = mutableSetOf<String>()
    private val mutable = MutableStateFlow(RegistrationState(ledger = RegistrationLedger(
        prefs.getStringSet("seen", emptySet()).orEmpty().toSet(),
        prefs.getStringSet("pending", emptySet()).orEmpty().toSet(),
        prefs.all.mapNotNull { (key, value) ->
            (value as? String)?.takeIf { key.startsWith("model:") }
                ?.let { key.removePrefix("model:") to it }
        }.toMap()
    )))
    val state = mutable.asStateFlow()
    val permissionAsked get() = prefs.getBoolean("permission_asked", false)
    var language = Language.SYSTEM

    fun askedPermission() { prefs.edit().putBoolean("permission_asked", true).apply() }

    fun observe(routes: Routes, profiles: List<Profile>) {
        if (routes.failed) return
        val connected = routes.registrationDevices()
        val old = mutable.value.ledger
        val retained = old.copy(
            seen = old.seen.filter { !temporaryRegistration(it) || it in connected }.toSet(),
            pending = old.pending.filter { !temporaryRegistration(it) || it in connected }.toSet(),
            models = old.models.filterKeys { !temporaryRegistration(it) || it in connected })
        val registered = profiles.filter { it.earphoneId != null }.mapNotNull { it.deviceKey }.toSet()
        update(mutable.value.copy(connected = connected, ledger = retained.connect(connected.keys, registered)))
    }

    fun open(key: String?) {
        mutable.value = mutable.value.copy(requested = key)
    }

    fun dismiss(key: String) = update(mutable.value.copy(ledger = mutable.value.ledger.dismiss(key), requested = null))

    fun register(key: String, model: String) {
        if (key !in mutable.value.connected) return
        val label = model.filterNot(Char::isISOControl).trim().take(96)
        if (label.isEmpty()) return
        update(mutable.value.copy(ledger = mutable.value.ledger.register(key, label), requested = null))
    }

    fun unregister(key: String) = update(mutable.value.copy(
        ledger = mutable.value.ledger.copy(models = mutable.value.ledger.models - key)))

    private fun update(next: RegistrationState) {
        if (next.ledger != mutable.value.ledger) {
            val saved = next.ledger.persisted()
            val editor = prefs.edit().putStringSet("seen", saved.seen).putStringSet("pending", saved.pending)
            prefs.all.keys.filter { it.startsWith("model:") }.forEach { editor.remove(it) }
            saved.models.forEach { (key, model) -> editor.putString("model:$key", model) }
            editor.apply()
        }
        mutable.value = next
        refreshNotifications()
    }

    fun refreshNotifications() {
        val current = mutable.value
        val pending = current.connected.keys.intersect(current.ledger.pending)
        (posted - pending).forEach { manager.cancel(it, NOTIFICATION) }
        posted.retainAll(pending)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val ctx = context.localized(language)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            ctx.getString(R.string.device_notification_channel), NotificationManager.IMPORTANCE_DEFAULT))
        (pending - posted).forEach { key ->
            val output = current.connected.getValue(key)
            val open = PendingIntent.getActivity(context, key.hashCode(), Intent(context, MainActivity::class.java)
                .setAction("com.adk.audio.REGISTER_DEVICE.$key").putExtra(EXTRA_DEVICE, key)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val name = output.name.ifBlank { ctx.getString(R.string.connected) }
            val notification = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_status)
                .setContentTitle(ctx.getString(R.string.new_device_title))
                .setContentText(ctx.getString(R.string.new_device_body, name))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build()
            runCatching { manager.notify(key, NOTIFICATION, notification) }.onSuccess { posted.add(key) }
        }
    }

    companion object {
        const val EXTRA_DEVICE = "com.adk.audio.DEVICE_REGISTRATION"
        private const val CHANNEL = "device_registration"
        private const val NOTIFICATION = 108
    }
}
