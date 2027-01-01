package com.adk.audio.ui

import android.content.Context
import android.view.ContextThemeWrapper
import android.widget.ProgressBar
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.adk.audio.ui.theme.LocalNight

internal fun deviceProgressBar(context: Context, dark: Boolean): ProgressBar =
    ProgressBar(ContextThemeWrapper(context, if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light),
        null, android.R.attr.progressBarStyleSmall).apply { isIndeterminate = true }

@Composable
internal fun ColumnScope.AppUpdatePage() {
    val updates = (LocalContext.current.applicationContext as AudioApp).runtime.updates
    val state by updates.state.collectAsStateWithLifecycle()
    var resultOpen by rememberSaveable { mutableStateOf(false) }
    val night = LocalNight.current
    val loadingLabel = str(R.string.update_checking)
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
            if (!state.busy && state.message in setOf(R.string.update_current, R.string.update_available)) {
                Text(str(state.message!!), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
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
