package com.adk.audio.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.*
import android.media.projection.*
import android.os.*
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.adk.audio.AudioApp
import com.adk.audio.R
import com.adk.audio.localized
import com.adk.audio.data.Language
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class CaptureStatus { OFF, STARTING, SILENT, SIGNAL, FAILED }

/** One explicit, foreground-only playback capture grant. No microphone source or video surface. */
@RequiresApi(29)
class StereoCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var projection: MediaProjection? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { stopSelf() }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        try {
            val ctx = localized((application as AudioApp).runtime.settings.value?.language ?: Language.SYSTEM)
            val title = ctx.getString(R.string.stereo_light)
            getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
                NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this,1, Intent(this,javaClass).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(ctx,CHANNEL).setSmallIcon(R.drawable.ic_status)
                .setContentTitle(ctx.getString(R.string.app_name)).setContentText(title)
                .setSilent(true).setOngoing(true).addAction(0,ctx.getString(R.string.stop_light),stop).build()
            startForeground(105, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            if (!inForeground || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                stopSelf()
                return START_NOT_STICKY
            }
            @Suppress("DEPRECATION")
            val grant = requireNotNull(intent?.getParcelableExtra<Intent>(GRANT))
            val token = requireNotNull(getSystemService(MediaProjectionManager::class.java)!!
                .getMediaProjection(Activity.RESULT_OK,grant))
            projection = token
            token.registerCallback(callback,Handler(Looper.getMainLooper()))
            scope.launch {
                try { withContext(Dispatchers.IO) { listen(token) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (isActive) status.value = CaptureStatus.FAILED }
                finally { stopSelf() }
            }
        } catch (_: RuntimeException) {
            status.value = CaptureStatus.FAILED
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // Checked in onStartCommand, before creating the projection.
    private suspend fun listen(token: MediaProjection) {
        val format = AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val config = AudioPlaybackCaptureConfiguration.Builder(token)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME).build()
        val count = 2048
        val samples = ShortArray(2*count)
        val min = AudioRecord.getMinBufferSize(48000, format.channelMask,format.encoding)
        check(min > 0)
        val recorder = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(format).setBufferSizeInBytes(maxOf(min, count*8)).build()
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED && recorder.channelCount == 2)
            val analyzer = Spectrum(count, recorder.sampleRate)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var filled = 0
            while (currentCoroutineContext().isActive && inForeground) {
                val n = recorder.read(samples,filled,samples.size-filled, AudioRecord.READ_BLOCKING)
                check(n > 0)
                filled += n
                if (filled < samples.size) continue
                filled = 0
                currentCoroutineContext().ensureActive()
                if (!inForeground) break
                val light = analyzer.analyzeStereo(samples)
                frames.value = light
                status.value = if (light.level == 0f) CaptureStatus.SILENT else CaptureStatus.SIGNAL
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            samples.fill(0)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        projection?.let { p ->
            runCatching { p.unregisterCallback(callback) }
            runCatching { p.stop() }
        }
        projection = null
        if (status.value != CaptureStatus.FAILED) status.value = CaptureStatus.OFF
        frames.value = Light()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val STOP = "com.adk.audio.stopLight"
        private const val CHANNEL = "adk_stereo"
        private const val GRANT = "grant"
        @Volatile var inForeground = false
        val status = MutableStateFlow(CaptureStatus.OFF)
        val frames = MutableStateFlow(Light())

        fun start(ctx: Context, data: Intent) {
            if (!inForeground) return
            status.value = CaptureStatus.STARTING
            runCatching { ctx.startForegroundService(Intent(ctx,StereoCaptureService::class.java).putExtra(GRANT,data)) }
                .onFailure { status.value = CaptureStatus.FAILED }
        }
        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx,StereoCaptureService::class.java))
        }
    }
}
