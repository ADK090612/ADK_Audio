package com.adk.audio.ui

import android.content.Context
import android.view.ContextThemeWrapper
import android.widget.ProgressBar
import android.text.format.Formatter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.AudioApp
import com.adk.audio.BuildConfig
import com.adk.audio.R
import com.adk.audio.platform.AppUpdateState
import com.adk.audio.ui.theme.LocalNight

internal fun deviceProgressBar(context: Context, dark: Boolean): ProgressBar =
    ProgressBar(ContextThemeWrapper(context, if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light),
        null, android.R.attr.progressBarStyleSmall).apply { isIndeterminate = true }

@Composable
internal fun UpdateDownloadProgress(state: AppUpdateState) {
    val context = LocalContext.current
    val progress = state.progress
    Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(.86f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(str(state.message ?: R.string.update_downloading), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium)
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        if (state.message == R.string.update_downloading) {
            val received = Formatter.formatShortFileSize(context, state.downloadedBytes)
            val total = state.totalBytes
            Text(if (progress != null && total != null)
                str(R.string.update_download_progress, (progress * 100).toInt(), received,
                    Formatter.formatShortFileSize(context, total))
            else str(R.string.update_download_received, received),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun ColumnScope.AppUpdatePage() {
    val updates = (LocalContext.current.applicationContext as AudioApp).runtime.updates
    val state by updates.state.collectAsStateWithLifecycle()
    var resultOpen by rememberSaveable { mutableStateOf(false) }
    val night = LocalNight.current
    val loadingLabel = str(state.message ?: R.string.update_checking)
    val status = state.message?.takeIf {
        !state.busy && it in setOf(R.string.update_current, R.string.update_available)
    }
    val statusOpacity = remember { Animatable(0f) }
    LaunchedEffect(status) {
        statusOpacity.snapTo(0f)
        if (status != null) statusOpacity.animateTo(1f, tween(1400))
    }
    val backdropY = LocalUpdateBackdropY.current
    var bodyTop by remember { mutableFloatStateOf(0f) }
    var titleHeight by remember { mutableFloatStateOf(0f) }
    val alignTitle = backdropY.isFinite() && titleHeight > 0f
    Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { bodyTop = it.boundsInRoot().top }) {
        Column(Modifier.align(if (alignTitle) Alignment.TopCenter else Alignment.Center).fillMaxWidth()
            .then(if (alignTitle) Modifier.offset { IntOffset(0, (backdropY - bodyTop - titleHeight / 2f).roundToInt()) } else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(str(R.string.app_name) + " " + BuildConfig.VERSION_NAME,
                modifier = Modifier.onGloballyPositioned { titleHeight = it.size.height.toFloat() },
                style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            Text(str(status ?: R.string.update_current), Modifier.fillMaxWidth()
                .graphicsLayer { alpha = statusOpacity.value }
                .then(if (status == null) Modifier.clearAndSetSemantics { }
                    else Modifier.semantics { liveRegion = LiveRegionMode.Polite }),
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.busy && state.message in setOf(R.string.update_downloading, R.string.update_verifying)) {
                UpdateDownloadProgress(state)
            }
        }
        Button(onClick = { resultOpen = true; updates.check() }, enabled = !state.busy,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                .widthIn(max = 360.dp).fillMaxWidth(.86f).heightIn(min = 54.dp)) {
            if (state.busy) AndroidView(
                factory = { context -> deviceProgressBar(context, night) },
                modifier = Modifier.size(24.dp).semantics { contentDescription = loadingLabel })
            else Text(str(R.string.check_updates), style = MaterialTheme.typography.titleSmall)
        }
    }
    val simpleStatus = state.message in setOf(R.string.update_current, R.string.update_available)
    if (resultOpen && !state.busy && state.message != null && (!simpleStatus || state.asset != null)) {
        val action = when {
            state.ready != null -> R.string.install_update
            state.asset != null -> R.string.download_update
            else -> R.string.back
        }
        AdkDialog(str(state.message!!), { resultOpen = false }, str(action), accept = {
            when {
                state.ready != null -> updates.install()
                state.asset != null -> updates.download()
                else -> resultOpen = false
            }
        }, dismissLabel = if (action == R.string.back) null else str(R.string.cancel)) {}
    }
}
