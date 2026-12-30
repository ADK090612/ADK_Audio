package com.adk.audio.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adk.audio.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class PlayerApp(val id: String, val name: String)

@Composable
internal fun EffectApps(s: Screen, spatial: Boolean) {
    val selected = if (spatial) s.settings.spatialApps else s.settings.hallApps
    var open by remember { mutableStateOf(false) }
    val state = when {
        selected == null -> str(R.string.apps_all)
        selected.isEmpty() -> str(R.string.apps_none)
        else -> str(R.string.apps_count, selected.size)
    }
    Pill(str(R.string.apps_apply) + " · " + state, Modifier.fillMaxWidth(), Glyph.LAYERS) { open = true }
    if (!open) return
    val context = LocalContext.current
    val apps by produceState<List<PlayerApp>?>(null, context, selected) {
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = runCatching { pm.queryIntentActivities(query, 0) }.getOrDefault(emptyList())
                .distinctBy { it.activityInfo.packageName }.mapNotNull { info ->
                    val id = info.activityInfo.packageName
                    if (id == context.packageName) null else PlayerApp(id,
                        runCatching { info.loadLabel(pm).toString() }.getOrDefault(id))
                }
            // Preserve the ability to deselect a removed or hidden player.
            (rows + (selected.orEmpty() - rows.map { it.id }.toSet()).map { PlayerApp(it, it) })
                .sortedWith(compareByDescending<PlayerApp> { it.id in selected.orEmpty() }.thenBy { it.name.lowercase() })
        }
    }
    var all by remember { mutableStateOf(selected == null) }
    var chosen by remember { mutableStateOf(selected.orEmpty()) }
    var query by remember { mutableStateOf("") }
    val matches = remember(apps, query) {
        apps.orEmpty().filter { it.name.contains(query, true) || it.id.contains(query, true) }
    }
    val title = str(if (spatial) R.string.stage else if (s.profile.customRoom) R.string.room_on else R.string.hall)
    AdkDialog(title + " · " + str(R.string.apps_apply), { open = false }, str(R.string.save), accept = {
        val updated = if (all) null else chosen.toSet()
        s.vm.change { if (spatial) it.copy(spatialApps = updated) else it.copy(hallApps = updated) }
        open = false
    }) {
        Toggle(str(R.string.apps_all), all) { all = it }
        Caption(if (all) str(R.string.apps_hint) else if (chosen.isEmpty()) str(R.string.apps_none)
            else str(R.string.apps_count, chosen.size))
        OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(str(R.string.apps_search)) })
        if (apps == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (matches.isEmpty()) Caption(str(R.string.apps_no_match))
        key(query) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(matches, key = { it.id }) { app ->
                    val checked = !all && app.id in chosen
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, interactionSource = null,
                        indication = null, role = Role.Checkbox) { on ->
                            chosen = if (all) setOf(app.id) else if (on) chosen + app.id else chosen - app.id
                            all = false
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (app.name != app.id) Text(app.id, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Checkbox(checked, onCheckedChange = null)
                    }
                }
            }
        }
    }
}
