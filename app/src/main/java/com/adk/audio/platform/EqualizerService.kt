package com.adk.audio.platform

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat

import com.adk.audio.*
import com.adk.audio.data.Settings
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class EqualizerService : Service() {
    private val runtime get() = (application as AudioApp).runtime
    private var observer: Job? = null
    private var started = false
    private var noticeLocale: String? = null

    override fun onCreate() {
        super.onCreate()
        try {
            showNotice(serviceNotice(runtime.settings.value ?: Settings(), runtime.systemLanguages.value).localeTag)
            started = true
            runtime.service.value = ServiceState.RUNNING
        } catch (_: RuntimeException) {
            runtime.service.value = ServiceState.BLOCKED
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) return START_NOT_STICKY
        if (intent?.action == STOP) {
            runtime.change { it.copy(enabled = false) }
            return START_NOT_STICKY
        }
        if (observer == null) observer = runtime.scope.launch {
            combine(runtime.settings.filterNotNull(), runtime.systemLanguages, ::serviceNotice)
                .distinctUntilChanged().collect { notice ->
                if (!notice.keepRunning) stopSelf()
                else if (notice.localeTag != noticeLocale) {
                    runCatching { showNotice(notice.localeTag) }
                        .onFailure { runtime.errors.tryEmit(R.string.unavailable) }
                }
            }
        }
        return START_STICKY
    }

    private fun showNotice(localeTag: String) {
        val notice = notification(Locale.forLanguageTag(localeTag))
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(104, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(104, notice)
        noticeLocale = localeTag
    }

    private fun notification(locale: Locale): Notification {
        val ctx = localized(locale)
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, EqualizerService::class.java)
            .setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.getString(R.string.background))
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).setSilent(true)
            .addAction(0, ctx.getString(R.string.stop_eq), stop).build()
    }

    override fun onDestroy() {
        observer?.cancel()
        if (started) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            runtime.service.value = ServiceState.STOPPED
        }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null
    companion object {
        private const val STOP = "com.adk.audio.STOP"
        internal const val CHANNEL = "eq_control"
        internal fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) }
            )
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val update = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!update && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val runtime = (context.applicationContext as AudioApp).runtime
        runtime.scope.launch {
            try {
                val s = withTimeoutOrNull(7500) { runtime.settings.filterNotNull().first() }
                if (s != null && (if (update) s.keepRunning else s.restoreOnBoot)) runtime.startService()
            } finally { pending.finish() }
        }
    }
}
