package com.adk.audio.platform

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.os.Build
import android.service.quicksettings.*
import android.widget.RemoteViews
import android.view.View
import com.adk.audio.*
import com.adk.audio.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class Action(val title: Int) {
    MASTER(R.string.tile_master), PROFILE(R.string.tile_profile)
}

private suspend fun AudioRuntime.act(action: Action) {
    val prefs = settings.filterNotNull().first()
    val list = profiles.first { it.isNotEmpty() }
    val current = selected.value
    when (action) {
        Action.MASTER -> {
            repository.change { it.copy(enabled = !it.enabled) }
            val next = settings.filterNotNull().first { it.enabled != prefs.enabled }
            if (next.keepRunning) startService()
        }
        Action.PROFILE -> {
            val favorites = list.filter { it.favorite }
            val items = if (favorites.size > 1) favorites else list
            val index = (items.indexOfFirst { it.id == current.id } + 1) % items.size
            val next = items[index]
            choose(next.id)
            selected.first { it.id == next.id }
        }
    }
}

abstract class ControlTile(private val action: Action) : TileService() {
    private val control get() = (application as AudioApp).runtime
    private var job: Job? = null
    override fun onStartListening() {
        super.onStartListening()
        job?.cancel()
        job = control.scope.launch {
            combine(control.settings.filterNotNull(), control.selected, control.profiles, control.systemLanguages) { prefs, p, list, _ ->
                Triple(prefs, p, list.size)
            }.collect { (prefs, profile, count) ->
                val tile = qsTile ?: return@collect
                val ctx = localized(prefs.language)
                tile.label = ctx.getString(action.title)
                val on = when (action) {
                    Action.MASTER -> prefs.enabled
                    Action.PROFILE -> profile.id != BASE
                }
                tile.state = when {
                    action == Action.PROFILE && count < 2 -> Tile.STATE_UNAVAILABLE
                    on -> Tile.STATE_ACTIVE
                    else -> Tile.STATE_INACTIVE
                }
                if (Build.VERSION.SDK_INT >= 29) tile.subtitle = when (action) {
                    Action.MASTER -> ctx.getString(if (on) R.string.on else R.string.off)
                    Action.PROFILE -> profile.name.ifBlank { ctx.getString(R.string.base) }
                }
                tile.updateTile()
            }
        }
    }
    override fun onStopListening() { job?.cancel(); super.onStopListening() }
    override fun onDestroy() { job?.cancel(); super.onDestroy() }
    override fun onClick() {
        super.onClick()
        val task = Runnable { control.scope.launch { runCatching { withTimeout(5500) { control.act(action) } } } }
        if (isLocked) unlockAndRun(task) else task.run()
    }
}
class MasterTile : ControlTile(Action.MASTER)
class ProfileTile : ControlTile(Action.PROFILE)

class AudioWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        (context.applicationContext as AudioApp).runtime.widgetVisuals.syncWidgets()
    }
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        (context.applicationContext as AudioApp).runtime.widgetVisuals.syncWidgets()
    }
    override fun onDisabled(context: Context) {
        (context.applicationContext as AudioApp).runtime.widgetVisuals.syncWidgets()
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle) {
        onReceive(context, Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
    }
    override fun onReceive(context: Context, intent: Intent) {
        val action = Action.entries.firstOrNull { intent.action == context.packageName + "." + it.name }
        if (action == null && intent.action != AppWidgetManager.ACTION_APPWIDGET_UPDATE) {
            super.onReceive(context, intent)
            return
        }
        val pending = goAsync()
        val rt = (context.applicationContext as AudioApp).runtime
        rt.widgetVisuals.syncWidgets()
        rt.scope.launch {
            try {
                withTimeoutOrNull(7500) {
                    if (action != null) rt.act(action)
                    val prefs = rt.settings.filterNotNull().first()
                    rt.profiles.first { it.isNotEmpty() }
                    refresh(context, prefs, rt.selected.value)
                }
            } catch (_: Exception) { rt.errors.tryEmit(R.string.save_error) }
            finally { pending.finish() }
        }
    }

    companion object {
        @Volatile private var cachedViews: RemoteViews? = null
        fun refresh(context: Context, prefs: Settings, profile: Profile) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, AudioWidget::class.java))
            if (ids.isEmpty()) return
            val runtime = (context.applicationContext as AudioApp).runtime
            val routes = runtime.audio.routes.value
            val tuning = routes.earphoneKey?.let { prefs.earphones[it] }
            val ctx = context.localized(prefs.language)
            val views = RemoteViews(context.packageName, R.layout.adk_widget)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            fun button(id: Int, action: Action) {
                val intent = Intent(context, AudioWidget::class.java).setAction(context.packageName + "." + action.name)
                views.setOnClickPendingIntent(id, PendingIntent.getBroadcast(context, action.ordinal, intent, flags))
            }
            views.setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags))
            views.setTextViewText(R.id.widget_toggle, ctx.getString(if (prefs.enabled) R.string.on else R.string.off))
            val accent = if (Build.VERSION.SDK_INT >= 31) ctx.getColor(android.R.color.system_accent1_200)
                else 0xff83ffd6.toInt()
            views.setTextColor(R.id.widget_toggle, if (prefs.enabled) accent else 0xffedf1f7.toInt())
            val device = routes.routed.map { it.name.ifBlank { ctx.getString(R.string.unknown) } }
                .distinct().joinToString(" + ").ifBlank { ctx.getString(R.string.widget_no_device) }
            views.setTextViewText(R.id.widget_device, ctx.getString(R.string.widget_device, device))
            val named = widgetSavedEq(runtime.widgetEq.value, profile, tuning, routes.selectionIdentity)
            val eq = named?.let { if (it.second) ctx.getString(R.string.widget_edited_eq, it.first) else it.first }
                ?: widgetEqName(profile, tuning, runtime.widgetPresets.value)
                ?: (ctx.getString(R.string.manual_gain) + " EQ")
            views.setTextViewText(R.id.widget_next, ctx.getString(R.string.widget_eq, eq))
            views.setContentDescription(R.id.widget_next, ctx.getString(R.string.next_profile))
            val roomOn = prefs.enabled && profile.hallEnabled && profile.wet > 0
            val venue = Venue.find(profile.venueId) ?: Venue.VIENNA
            val venueNames = listOf(R.string.vienna, R.string.boston, R.string.amsterdam, R.string.scala,
                R.string.met, R.string.wembley)
            val room = when {
                !roomOn -> ctx.getString(R.string.off)
                profile.customRoom -> ctx.getString(R.string.widget_custom_room,
                    profile.room.width / 10f, profile.room.length / 10f, profile.room.height / 10f)
                else -> ctx.getString(venueNames[venue.ordinal])
            }
            views.setTextViewText(R.id.widget_room, ctx.getString(R.string.widget_room, room))
            views.setViewVisibility(R.id.widget_room_icon, if (roomOn) View.VISIBLE else View.GONE)
            if (roomOn) views.setImageViewBitmap(R.id.widget_room_icon, widgetRoomIcon(profile))
            val setup = profile.room.speakers
            val speakers = if (profile.spatial && setup.enabled)
                setup.layout.label + " · " + ctx.getString(R.string.channel_count, setup.layout.size)
                else ctx.getString(R.string.single_source)
            views.setTextViewText(R.id.widget_speakers, ctx.getString(R.string.widget_speakers, speakers))
            views.setImageViewBitmap(R.id.widget_background, widgetBackdrop(runtime.widgetVisuals.lastLight))
            button(R.id.widget_toggle, Action.MASTER)
            button(R.id.widget_next, Action.PROFILE)
            cachedViews = views
            manager.updateAppWidget(ids, views)
        }

        internal fun updateBackdrop(context: Context, frame: Light) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, AudioWidget::class.java))
            if (ids.isEmpty()) return
            // Start with the last complete snapshot each time. Repeated partial
            // merges can retain old bitmap-cache entries inside a widget host.
            val views = cachedViews?.clone() ?: return
            views.setImageViewBitmap(R.id.widget_background, widgetBackdrop(frame))
            manager.updateAppWidget(ids, views)
        }
    }
}
