package com.adk.audio.platform

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import com.adk.audio.AudioRuntime
import com.adk.audio.ServiceState
import com.adk.audio.data.*
import com.adk.audio.ui.drawOutputBackdrop
import com.adk.audio.ui.drawRoomDiagram
import com.adk.audio.ui.drawVenueMark
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal fun widgetBitmap(width: Int, height: Int,
    draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()),
        Size(width.toFloat(), height.toFloat()), draw)
    return bitmap
}

internal fun widgetBackdrop(frame: Light) = widgetBitmap(420, 220) {
    drawRect(Color.Black)
    drawOutputBackdrop(frame, true)
}

internal fun widgetRoomIcon(profile: Profile): Bitmap {
    val colors = darkColorScheme(primary = Color(0xff84baff), onSurface = Color.White,
        surface = Color(0xff1c232b))
    return widgetBitmap(96, 96) {
        if (profile.customRoom) {
            val source = RoomSource.from(profile)
            drawRoomDiagram(profile.room, 0, source, profile.room.predict(source).distanceMetres, colors)
        } else drawVenueMark(Venue.find(profile.venueId) ?: Venue.VIENNA, colors)
    }
}

internal fun widgetEqName(profile: Profile, tuning: EarphoneTuning?, presets: List<EqPreset>): String? =
    presets.firstOrNull { preset ->
        EqPreset.capture(preset.name, profile, tuning) == preset
    }?.name ?: tuning?.curve?.name

internal fun widgetSavedEq(history: EqHistory?, profile: Profile, tuning: EarphoneTuning?, route: String): Pair<String, Boolean>? =
    history?.takeIf { it.scope.route == route && it.scope.profileId == profile.id && it.current == EqFrame(profile, tuning) }
        ?.let { doc -> doc.saved?.let { it.name to doc.dirty } }

// RemoteViews cannot host the Compose canvas. Publish small rendered frames at
// most three times a second, only while the user-enabled service is running,
// the screen is on, visualization is enabled and a widget actually exists.
internal class WidgetVisuals(private val context: Context, private val runtime: AudioRuntime) {
    private val widgets = MutableStateFlow(hasWidgets() to 0)
    private val power = context.getSystemService(PowerManager::class.java)
    private val interactive = MutableStateFlow(power.isInteractive)
    @Volatile var lastLight = Light()
        private set
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { interactive.value = power.isInteractive }
    }

    init {
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        runtime.scope.launch {
            combine(runtime.settings.filterNotNull(), runtime.service, widgets, interactive) { prefs, service, widgets, screen ->
                prefs.visualize && prefs.keepRunning && service == ServiceState.RUNNING && widgets.first && screen &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            }.distinctUntilChanged().collectLatest { active ->
                if (active && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    try {
                        watchOutput(350L) { frame ->
                            lastLight = frame
                            AudioWidget.updateBackdrop(context, frame)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: RuntimeException) { /* Leave an accurate, quiet background on unsupported output paths. */ }
                    catch (_: LinkageError) { }
                    finally { lastLight = Light(); AudioWidget.updateBackdrop(context, lastLight) }
                } else {
                    lastLight = Light()
                    AudioWidget.updateBackdrop(context, lastLight)
                }
            }
        }
    }

    private fun hasWidgets() = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, AudioWidget::class.java)).isNotEmpty()

    fun syncWidgets() { widgets.value = hasWidgets() to (widgets.value.second + 1); interactive.value = power.isInteractive }
}
