package com.adk.audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Integer crossings in display units. Leaving a mark does not repeat its tick. */
internal class SliderTicks(private val stepsPerUnit: Int) {
    private var last = -1000L
    init { require(stepsPerUnit > 0) }

    fun crossed(from: Int, to: Int, now: Long): Boolean {
        if (from == to || now - last < 36L) return false
        val sign = if (to > from) 1 else -1
        if (Math.floorDiv(from * sign, stepsPerUnit) == Math.floorDiv(to * sign, stepsPerUnit)) return false
        last = now
        return true
    }
}

@Composable
internal fun rememberSliderTick(step: Float, displayUnit: Float = 1f): (Float, Float) -> Unit {
    val view = LocalView.current
    return remember(view, step, displayUnit) {
        val ticks = SliderTicks((displayUnit / step).roundToInt().coerceAtLeast(1))
        val haptic = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK
            else HapticFeedbackConstants.CLOCK_TICK
        val tick: (Float, Float) -> Unit = { before, after ->
            if (ticks.crossed((before / step).roundToInt(), (after / step).roundToInt(), SystemClock.uptimeMillis())) {
                view.performHapticFeedback(haptic)
            }
        }
        tick
    }
}

@Stable
internal class SliderMotion {
    var drag by mutableStateOf<Float?>(null)
    var pending by mutableStateOf<Float?>(null)
    fun value(actual: Float) = drag ?: pending ?: actual
    fun submit(target: Float, commit: (Float) -> Unit) {
        pending = target
        drag = null
        commit(target)
    }
}

@Composable
internal fun rememberSliderMotion(actual: Float, enabled: Boolean, shared: SliderMotion? = null): SliderMotion {
    val motion = shared ?: remember(enabled) { SliderMotion() }
    val pending = motion.pending
    if (pending != null) LaunchedEffect(actual, pending) {
        // Hold the last finger position through the asynchronous database and effect round trip.
        if (abs(actual - pending) > .005f) delay(900)
        motion.pending = null
    }
    return motion
}

/** Large touch area, continuous local preview, one repository update on release. */
@Composable
fun LevelSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
    enabled: Boolean = true, displayUnit: Float = 1f, label: @Composable (Float) -> String, commit: (Float) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pad = with(LocalDensity.current) { 14.dp.toPx() }
    var width by remember { mutableIntStateOf(0) }
    val motion = rememberSliderMotion(value, enabled)
    val span = range.endInclusive - range.start
    val travel = (width - 2*pad).coerceAtLeast(1f)
    fun quantize(n: Float) = ((n / step).roundToInt() * step).coerceIn(range)
    val live = motion.value(value)
    val display = label(quantize(live))
    val updated by rememberUpdatedState(commit)
    val tick = rememberSliderTick(step, displayUnit)
    val state = rememberDraggableState { delta ->
        val before = motion.value(value)
        val next = (before + delta / travel * span).coerceIn(range)
        tick(before, next)
        motion.drag = next
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(display, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            color = if (enabled) colors.primary else colors.onSurfaceVariant)
    }
    Canvas(Modifier.fillMaxWidth().height(48.dp).onSizeChanged { width = it.width }.semantics {
        contentDescription = title
        stateDescription = display
        progressBarRangeInfo = ProgressBarRangeInfo(live.coerceIn(range),range)
        if (enabled) setProgress { updated(quantize(it)); true } else disabled()
    }.pointerInput(enabled, travel, range) {
        if (enabled) detectTapGestures { motion.submit(quantize(range.start + (it.x-pad)/travel*span), updated) }
    }.draggable(state, Orientation.Horizontal, enabled = enabled, onDragStopped = {
        motion.drag?.let { motion.submit(quantize(it), updated) }
    })) {
        val x = pad + travel*((live-range.start)/span).coerceIn(0f,1f)
        val h = 24.dp.toPx()
        drawLine(colors.onSurface.copy(.13f), Offset(pad,center.y),Offset(size.width-pad,center.y),h,StrokeCap.Round)
        val fill = if (enabled) colors.primary else colors.onSurfaceVariant.copy(.54f)
        drawLine(fill,Offset(pad,center.y),Offset(x,center.y),h,StrokeCap.Round)
        drawCircle(fill,h/2,Offset(x,center.y))
        if (range.start < 0f) {
            val zero = pad - travel*range.start/span
            drawCircle(if (x >= zero) colors.onPrimary.copy(.55f) else colors.onSurfaceVariant,2.dp.toPx(),Offset(zero,center.y))
        }
        drawLine(if (enabled) colors.onPrimary else colors.surface,Offset(x,center.y-h*.19f),
            Offset(x,center.y+h*.19f),2.5.dp.toPx(),StrokeCap.Round)
    }
}
