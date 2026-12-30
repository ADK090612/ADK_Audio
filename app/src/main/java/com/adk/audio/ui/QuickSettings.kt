package com.adk.audio.ui

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as str
import com.adk.audio.R
import com.adk.audio.platform.*

@Composable
fun QuickSettings(s: Screen) {
    val context = LocalContext.current
    Glass {
        Title(str(R.string.quick))
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = context.getSystemService(StatusBarManager::class.java)
            listOf(R.string.tile_master to MasterTile::class.java,
                R.string.tile_profile to ProfileTile::class.java).forEach { (label, type) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val title = str(label)
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Pill(str(R.string.tile_add), glyph = Glyph.PLUS) {
                        runCatching {
                            checkNotNull(manager).requestAddTileService(ComponentName(context, type), title,
                                Icon.createWithResource(context, if (type == MasterTile::class.java) R.drawable.ic_status else R.drawable.ic_profile), context.mainExecutor) { result ->
                                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                                    s.vm.runtime.errors.tryEmit(R.string.pinned)
                                if (result >= 1000) s.vm.runtime.errors.tryEmit(R.string.unavailable)
                            }
                        }.onFailure { s.vm.runtime.errors.tryEmit(R.string.unavailable) }
                    }
                }
            }
        }
        Pill(str(R.string.widget), glyph = Glyph.PLUS) {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported ||
                !manager.requestPinAppWidget(ComponentName(context, AudioWidget::class.java), null, null))
                s.vm.runtime.errors.tryEmit(R.string.manual_widget)
        }
    }
}
