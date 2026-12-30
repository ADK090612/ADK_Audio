package com.adk.audio.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import com.adk.audio.AudioViewModel
import com.adk.audio.ui.theme.LocalNight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.adk.audio.R
import android.os.Build
import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.compose.ui.res.stringResource as str
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.platform.StereoCaptureService
import com.adk.audio.platform.CaptureStatus
import com.adk.audio.platform.Light
import com.adk.audio.platform.watchOutput
import kotlinx.coroutines.CancellationException


class Lights(val on: Boolean, val failed: Boolean, val frame: State<Light>, val toggle: (Boolean) -> Unit)

@Composable
fun rememberLights(vm: AudioViewModel, settings: com.adk.audio.data.Settings, visible: Boolean, route: String?): Lights {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = visible && lifecycle == Lifecycle.State.RESUMED
    val permission = Manifest.permission.RECORD_AUDIO
    var granted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        granted = allowed
        busy = false
        vm.change { it.copy(visualizerAsked = true, visualize = allowed) }
    }
    // First use only. A denied request or an explicit off choice survives a restart.
    // The separate stereo capture flow always requires its own user action.
    LaunchedEffect(resumed, settings.visualize) {
        if (!resumed) return@LaunchedEffect
        granted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (settings.visualize && !granted && !settings.visualizerAsked && !busy) {
            busy = true
            vm.change { it.copy(visualizerAsked = true) }
            request.launch(permission)
        }
    }
    LaunchedEffect(settings.visualize) {
        if (!settings.visualize && Build.VERSION.SDK_INT >= 29) StereoCaptureService.stop(context)
    }
    val active = granted && settings.visualize
    val frame = remember { mutableStateOf(Light()) }
    var failed by remember { mutableStateOf(false) }
    val status = if (Build.VERSION.SDK_INT >= 29)
        StereoCaptureService.status.collectAsStateWithLifecycle().value else CaptureStatus.OFF
    val stereo = status != CaptureStatus.OFF && status != CaptureStatus.FAILED
    LaunchedEffect(active, resumed, route, stereo) {
        failed = false
        frame.value = Light()
        if (active && resumed) {
            try {
                if (stereo && Build.VERSION.SDK_INT >= 29)
                    StereoCaptureService.frames.collect { frame.value = it }
                else watchOutput { frame.value = it }
            }
            catch (e: CancellationException) { throw e }
            catch (_: RuntimeException) { failed = true }
            catch (_: LinkageError) { failed = true }
        }
    }
    fun permissionSettings() {
        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package",context.packageName,null))) }
            .onFailure { vm.runtime.errors.tryEmit(R.string.unavailable) }
    }
    return Lights(active,failed,frame) { on ->
        if (!on && Build.VERSION.SDK_INT >= 29) StereoCaptureService.stop(context)
        when {
            busy -> Unit
            !on || granted -> vm.change { it.copy(visualize = on) }
            settings.visualizerAsked -> permissionSettings()
            else -> {
                busy = true
                vm.change { it.copy(visualizerAsked = true) }
                request.launch(permission)
            }
        }
    }
}

// Lift weak high-frequency light without changing spectral measurements or audio gain.
internal fun blueResponse(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    return x + .42f * x * (1f - x)
}

@Composable
fun OutputBackdrop(frame: State<Light>) {
    val night = LocalNight.current
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val a = frame.value
        if (a.level == 0f) return@Canvas
        val blue = blueResponse(a.blue)
        val peak = maxOf(.001f, a.red, a.green, blue)
        fun glow(x: Float,y: Float,tint: Color,power: Float, brightness: Float = 1f) {
            if (power < .008f) return
            val center = Offset(x*size.width,y*size.height)
            val radius = size.minDimension*(.14f + power*.66f + a.level*.46f)
            fun local(strength: Float, pan: Float) =
                strength/peak*(1f - kotlin.math.abs(x - (.5f+.4f*pan))*3f).coerceIn(0f,1f)
            val mix = Color(local(a.red,a.bassX),local(a.green,a.midX),local(blue,a.highX))
            val color = lerp(tint,mix,.32f)
            val opacity = (.76f*power).coerceAtMost(if (night) .36f else .20f) * brightness
            drawCircle(Brush.radialGradient(listOf(color.copy(opacity),
                color.copy(.44f*opacity),color.copy(0f)),center,radius),
                radius,center,blendMode = if (night) BlendMode.Screen else BlendMode.SrcOver)
        }
        fun position(pan: Float) = .5f + .40f*pan.coerceIn(-1f,1f)
        val landscape = size.width > size.height
        glow(position(a.bassX), if (landscape) .74f else .76f,Color(0xffff264c),a.red)
        glow(position(a.midX), .50f,Color(0xff00ec87),a.green)
        glow(position(a.highX),.23f,Color(0xff338fff),blue,1.20f)
    }
}


@Composable
fun StereoOption(s: Screen) {
    if (Build.VERSION.SDK_INT < 29 || !s.lights.on) return
    val ctx = LocalContext.current
    val status by StereoCaptureService.status.collectAsStateWithLifecycle()
    val active = status !in listOf(CaptureStatus.OFF,CaptureStatus.FAILED)
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null && s.settings.visualize)
            StereoCaptureService.start(ctx, data)
    }
    Toggle(str(R.string.stereo_light),active,enabled = status != CaptureStatus.STARTING) { on ->
        if (on) {
            runCatching { grant.launch(ctx.getSystemService(MediaProjectionManager::class.java)!!.createScreenCaptureIntent()) }
                .onFailure { s.vm.runtime.errors.tryEmit(R.string.visual_unavailable) }
        } else StereoCaptureService.stop(ctx)
    }
    when (status) {
        CaptureStatus.SILENT -> Caption(str(R.string.no_stereo))
        CaptureStatus.FAILED -> Caption(str(R.string.visual_unavailable))
        else -> Unit
    }
}
