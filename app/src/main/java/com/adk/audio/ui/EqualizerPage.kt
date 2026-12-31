package com.adk.audio.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.adk.audio.platform.EffectPhase
import com.adk.audio.platform.GraphicBands
import androidx.compose.ui.unit.*
import com.adk.audio.R
import com.adk.audio.data.Levels
import com.adk.audio.platform.gainFor
import com.adk.audio.platform.earphoneKey
import com.adk.audio.platform.bandLevel
import com.adk.audio.ui.theme.LocalNight
import kotlin.math.*

internal fun bandColor(db: Float): Color = Color.hsv((120f - db * 8f).coerceIn(0f,240f), 1f, 1f)

@Composable
internal fun ToneButtons(s: Screen, apply: (Levels) -> Unit) {
    val bands = s.graph.readback.byFrequency
    val names = listOf(R.string.flat, R.string.warm, R.string.voice, R.string.clear)
    val presets = remember(bands.keys, s.graph.low, s.graph.high) {
        names.indices.map { kind ->
            Levels(bands.keys.associateWith { mhz ->
                val db = when (kind) {
                    1 -> if (mhz < 160000) 4 else if (mhz < 360000) 2 else 0
                    2 -> if (mhz in 500000..4000000) 3 else -1
                    3 -> if (mhz > 6000000) 3 else if (mhz > 2000000) 2 else 0
                    else -> 0
                }
                (db*100).coerceIn(s.graph.low, s.graph.high)
            })
        }
    }
    Choices(names.map { str(it) }, presets.indexOfFirst { it.byFrequency == bands }) { index ->
        apply(presets[index])
    }
}

@Composable
internal fun Fader(label: String, description: String, db: Float, low: Float, high: Float,
    modifier: Modifier, height: Dp, active: Boolean, preview: ((Float) -> Unit)? = null,
    shared: SliderMotion? = null, meter: (() -> Float)? = null, set: (Float) -> Unit) {
    val night = LocalNight.current
    val colors = MaterialTheme.colorScheme
    val motion = rememberSliderMotion(db, active, shared)
    val actual by rememberUpdatedState(db)
    val commit by rememberUpdatedState(set)
    var input by remember { mutableStateOf<String?>(null) }
    val display by remember(db, motion) { derivedStateOf { (motion.value(db)*10).roundToInt()/10f } }
    val travel = with(LocalDensity.current) { (height - 32.dp).toPx() }
    val level = str(R.string.db, display)
    val nextPreview = remember(motion) { longArrayOf(0L) }
    val tick = rememberSliderTick(.1f)
    val state = rememberDraggableState { delta ->
        val before = motion.value(db)
        val target = (before - delta*(high-low)/travel).coerceIn(low, high)
        tick(before,target)
        motion.drag = target
        if (preview != null) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now >= nextPreview[0]) {
                nextPreview[0] = now + 45L
                preview((target * 10).roundToInt() / 10f)
            }
        }
    }
    Column(modifier.alpha(if (active) 1f else .62f), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().height(height).graphicsLayer().semantics {
            contentDescription = description
            stateDescription = level
            progressBarRangeInfo = ProgressBarRangeInfo(motion.value(db).coerceIn(low, high), low..high)
            if (active) setProgress { target -> set(target.coerceIn(low,high)); true } else disabled()
        }.pointerInput(active, low, high, travel) {
            if (active) detectTapGestures { point ->
                val before = motion.value(actual)
                val radius = 16.dp.toPx()
                val thumbY = radius + ((high - before) / (high - low)).coerceIn(0f, 1f) * travel
                val direction = when {
                    point.y < thumbY - radius -> 1f
                    point.y > thumbY + radius -> -1f
                    else -> 0f
                }
                val target = ((before + direction) * 10f).roundToInt() / 10f
                val next = target.coerceIn(low, high)
                if (direction != 0f && next != before) {
                    tick(before, next)
                    motion.submit(next, commit)
                }
            }
        }.draggable(state, Orientation.Vertical, enabled = active, onDragStopped = {
            motion.drag?.let { motion.submit((it*10).roundToInt()/10f,set) }
        })) {
            val value = motion.value(db)
            val accent = bandColor(display)
            val x = center.x
            val radius = 16.dp.toPx()
            val y = radius + ((high-value)/(high-low)).coerceIn(0f,1f)*travel
            val bottom = size.height - radius
            val zero = radius + high/(high-low)*travel
            val w = 25.dp.toPx()
            drawLine(colors.onSurface.copy(.12f),Offset(x,radius),Offset(x,bottom),w,StrokeCap.Round)
            if (bottom > y) {
                val glow = Brush.verticalGradient(
                    listOf(accent.copy(if (night) .39f else .32f), accent.copy(.09f)),
                    startY = y, endY = bottom)
                drawLine(glow,Offset(x,y),Offset(x,bottom),w,StrokeCap.Round)
                drawFaderMeter(x, y, bottom, w, accent, meter?.invoke() ?: 0f)
            }
            drawLine(colors.onSurface.copy(.52f),Offset(x-w*.70f,zero),Offset(x+w*.70f,zero),
                1.dp.toPx(),StrokeCap.Round)
            drawCircle(accent,w*.54f,Offset(x,y))
            drawLine(if (accent.luminance() > .18f) Color.Black else Color.White,
                Offset(x-w*.18f,y),Offset(x+w*.18f,y),2.5.dp.toPx(),StrokeCap.Round)
        }
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
            .clickable(interactionSource = null, indication = null, enabled = active) { input = db.toString() }, verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            Text(str(R.string.short_value, display), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
    if (input != null) {
        val number = input?.replace(',', '.')?.toFloatOrNull()?.takeIf { it.isFinite() && it in low..high }
        AdkDialog(description, { input = null }, str(R.string.ready), valid = number != null,
            accept = { number?.let(set); input = null }) {
            OutlinedTextField(input.orEmpty(), { input = it.take(9) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                supportingText = { Text(str(R.string.range, low, high)) })
        }
    }
}

internal fun DrawScope.drawFaderMeter(x: Float, top: Float, bottom: Float, width: Float, accent: Color, soundLevel: Float) {
    val amount = if (soundLevel.isFinite()) soundLevel.coerceIn(0f, 1f) else 0f
    if (amount > 0f && bottom > top) clipRect(top = top) {
        drawLine(accent, Offset(x, bottom), Offset(x, bottom - (bottom - top) * amount), width, StrokeCap.Round)
    }
}

@Composable
private fun DeviceName(s: Screen) {
    val output = s.routes.single
    val label = output?.name?.takeIf { it.isNotBlank() }
        ?: output?.typeName() ?: str(R.string.unknown)
    val font = remember { FontFamily(Font(R.font.pretendard_bold, FontWeight.Bold)) }
    val open = str(R.string.tap_profile)
    val tint = if (LocalNight.current) Color.Transparent else Color.Black.copy(.67f)
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(interactionSource = null, indication = null,
        role = Role.Button, onClickLabel = open) { s.navigate(Page.DEVICES) }, contentAlignment = Alignment.CenterStart) {
        Text(label, modifier = Modifier.clip(MaterialTheme.shapes.medium).background(tint)
            .padding(horizontal = if (LocalNight.current) 0.dp else 14.dp, vertical = 5.dp),
            color = Color.White, style = MaterialTheme.typography.titleLarge, fontFamily = font,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EqStatus(s: Screen) {
    if (!s.settings.enabled) return
    val eq = s.eq
    val issue = when {
        eq.session == null -> str(if (eq.ambiguous) R.string.eq_ambiguous else R.string.eq_saved_only)
        eq.phase != EffectPhase.CONFIRMED -> phaseText(eq.phase)
        eq.partial -> str(R.string.eq_partial)
        eq.waitingForLayout -> str(R.string.eq_multichannel, eq.verifiedChannels, eq.requestedChannels)
        eq.ambiguous -> str(R.string.checked_sessions) + " · " + str(R.string.session_total, eq.verifiedSessions, eq.sessions)
        else -> null
    }
    if (issue != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Caption(issue, Modifier.weight(1f))
            TextButton(onClick = s.vm.runtime.audio::refresh, shape = MaterialTheme.shapes.medium) { Text(str(R.string.refresh)) }
        }
    } else if (eq.verifiedChannels == 0 && eq.readback.byFrequency.isNotEmpty()) {
        Caption(str(R.string.eq_device_bands, eq.readback.byFrequency.size))
    }
}

@Composable
fun EqualizerPage(s: Screen, wide: Boolean, p: com.adk.audio.data.Profile = s.profile) {
    val graph = s.graph
    val gains = graph.readback.byFrequency
    val low = graph.low/100f
    val high = graph.high/100f
    val pre = if (p.autoGain && s.eq.control && s.eq.enabled)
        s.eq.preampDb ?: p.gainFor(graph.readback) else p.gainFor(graph.readback)
    val route = s.routes.selectionIdentity
    val outputKey = s.routes.earphoneKey
    val tuning = outputKey?.let { s.settings.earphones[it] }
    val motions = remember(p.id, route, tuning?.curveId) { GraphicBands.centers.associateWith { SliderMotion() } }
    val short = windowHeight() < 500.dp
    val height = if (short) 138.dp else (windowHeight().value*.29f).coerceIn(188f,320f).dp

    TwoColumns(wide, {
        Glass(pad = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 10.dp)) { DeviceName(s) }
                if (short) EqActions(s)
            }
            key(p.id, route, tuning?.curveId) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // Keep signed values and decimal frequency labels readable at large font scales.
                    val labelWidth = with(LocalDensity.current) { 48.sp.toDp() }
                    val width = maxOf(48.dp, labelWidth, maxWidth / gains.size)
                    val scroll = rememberScrollState()
                    Column {
                        Row(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
                            gains.forEach { (frequency, level) ->
                                val label = if (frequency >= 1000000)
                                    str(R.string.short_k, formatFrequency(frequency / 1e6))
                                else formatFrequency(frequency / 1000.0)
                                Fader(label, com.adk.audio.ui.frequency(frequency), level/100f, low, high,
                                    Modifier.width(width), height, true, shared = motions.getValue(frequency),
                                    meter = { if (s.lights.on && !s.lights.failed) s.lights.frame.value.bandLevel(frequency) else 0f },
                                    preview = { value ->
                                        val session = s.eq.session
                                        if (session != null && session.id > 0 && s.eq.phase == EffectPhase.CONFIRMED) {
                                            s.vm.runtime.audio.previewBand(p.id, session, route, frequency, (value * 100).roundToInt())
                                        }
                                    }) { v ->
                                    val mb = (v * 100).roundToInt()
                                    if (tuning != null) {
                                        s.vm.adjustTuning(outputKey, tuning.curveId, frequency, mb)
                                    } else s.vm.edit(p.id) { current ->
                                        current.copy(levels = GraphicBands.adjust(current.levels, frequency, mb))
                                    }
                                }
                            }
                        }
                        val ink = MaterialTheme.colorScheme.onSurface
                        if (width*gains.size > this@BoxWithConstraints.maxWidth) Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                            val total = scroll.maxValue.toFloat() + size.width
                            val start = size.width * scroll.value / total
                            val h = 10.dp.toPx()
                            drawRoundRect(ink.copy(.10f), Offset(0f,center.y-h/2),Size(size.width,h),CornerRadius(h/2))
                            drawRoundRect(ink.copy(.4f), Offset(start,center.y-h/2),Size(size.width*size.width/total,h),CornerRadius(h/2))
                        }
                    }
                }
            }
            MiniCurve(low, high) {
                gains.map { (frequency, level) ->
                    (motions.getValue(frequency).value(level / 100f) * 100f).roundToInt()
                }
            }
            EqLibrary(s, tuning)
            EqStatus(s)
        }
    }, {
        Glass {
            key(p.id) { LevelSlider(str(R.string.preamp), pre, -24f..6f, .1f, !p.autoGain,
                label = { str(R.string.db, it) }) { v -> s.vm.edit(p.id) { it.copy(preampDb = v) } } }
            if (s.eq.preampError != null) Caption(str(R.string.preamp_unavailable))
            if (tuning == null) Choices(listOf(str(R.string.manual_gain), str(R.string.auto)), if (p.autoGain) 1 else 0) { i ->
                s.vm.edit(p.id) { it.copy(autoGain = i == 1, preampDb = pre) }
            }
            if (tuning == null) ConfirmButton(str(R.string.reset_eq), str(R.string.reset_eq_body)) {
                s.vm.edit(p.id) { it.copy(levels = Levels()) }
            }
        }
    })
}

@Composable
internal fun MiniCurve(low: Float, high: Float, read: () -> List<Int>) {
    val night = LocalNight.current
    val grid = MaterialTheme.colorScheme.onSurface.copy(.14f)
    Canvas(Modifier.fillMaxWidth().height(45.dp)) {
        val values = read()
        fun y(db: Float) = 5.dp.toPx() + ((high-db)/(high-low))*(size.height-10.dp.toPx())
        val step = size.width/max(1,values.size-1)
        drawLine(grid,Offset(0f,y(0f)),Offset(size.width,y(0f)),1.dp.toPx())
        val path = Path()
        val colors = values.map {
            val rgb = bandColor(it/100f)
            if (night) rgb else lerp(rgb, Color.Black, .28f)
        }
        values.forEachIndexed { i,v ->
            val x = step*i
            if (i == 0) path.moveTo(x,y(v/100f))
            else path.lineTo(x,y(v/100f))
            drawCircle(colors[i],3.2.dp.toPx(),Offset(x,y(v/100f)))
        }
        if (colors.size > 1) drawPath(path,Brush.horizontalGradient(colors),
            style=Stroke(2.3.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
    }
}
