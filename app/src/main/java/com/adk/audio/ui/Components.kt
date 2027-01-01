package com.adk.audio.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import com.adk.audio.R
import com.adk.audio.ui.theme.*

@Composable
fun windowHeight(): Dp {
    val px = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { px.toDp() }
}

@Composable
fun windowWidth(): Dp {
    val px = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    return with(LocalDensity.current) { px.toDp() }
}

enum class Glyph(val data: String) {
    SPACE("M7 12 A5 5 0 1 1 17 12 A5 5 0 1 1 7 12 M6 6 Q2 12 6 18 M18 6 Q22 12 18 18 M3 4 Q-2 12 3 20 M21 4 Q26 12 21 20"),
    EQ("M5 3 V8 M5 14 V21 M12 3 V13 M12 19 V21 M19 3 V5 M19 11 V21 M2.5 8 H7.5 V13 H2.5 Z M9.5 13 H14.5 V18 H9.5 Z M16.5 5 H21.5 V10 H16.5 Z"),
    LAYERS("M2 8 L12 3 L22 8 L12 13 Z M2 12 L12 17 L22 12 M2 16 L12 21 L22 16"),
    DEVICES("M3 16 V11 A9 9 0 0 1 21 11 V16 M3 14 Q3 12 5 12 H8 V20 H5 Q3 20 3 18 Z M21 14 Q21 12 19 12 H16 V20 H19 Q21 20 21 18 Z"),
    SETTINGS("M10 2 H14 L15 5 L17 6 L20 5 L22 9 L20 11 V13 L22 15 L20 19 L17 18 L15 19 L14 22 H10 L9 19 L7 18 L4 19 L2 15 L4 13 V11 L2 9 L4 5 L7 6 L9 5 Z M8.5 12 A3.5 3.5 0 1 1 15.5 12 A3.5 3.5 0 1 1 8.5 12"),
    SPEAKER("M5 4 Q5 2 7 2 H17 Q19 2 19 4 V20 Q19 22 17 22 H7 Q5 22 5 20 Z M8 15 A4 4 0 1 1 16 15 A4 4 0 1 1 8 15 M11 6 H13"),
    WAVE("M2 10 V14 M6 6 V18 M10 3 V21 M14 8 V16 M18 5 V19 M22 10 V14"),
    STAR("M12 2 L15 8 L22 9 L17 14 L18.2 21 L12 17.6 L5.8 21 L7 14 L2 9 L9 8 Z"),
    UNDO("M9 5 L3 11 L9 17 M4 11 H14 Q21 11 21 19"),
    REDO("M15 5 L21 11 L15 17 M20 11 H10 Q3 11 3 19"),
    NEXT("M9 5 L16 12 L9 19"), BACK("M15 5 L8 12 L15 19"),
    PLUS("M12 4 V20 M4 12 H20"), CHECK("M4 12 L10 18 L20 6"),
    MORE("M4 12h.6 M12 12h.6 M20 12h.6"),
    BT("M5 6 L17 17 L11 22 V2 L17 7 L5 18"),
}

@Composable
fun Mark(glyph: Glyph, size: Dp = 22.dp, tint: Color = LocalContentColor.current, filled: Boolean = false) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.data).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = if (filled) Fill else Stroke(
                if (glyph == Glyph.MORE) 3.3f else 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Glass(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, pad: Dp = 19.dp,
    content: @Composable ColumnScope.() -> Unit) {
    val dark = LocalNight.current
    val shape = MaterialTheme.shapes.large
    val fill = Brush.verticalGradient(listOf(Color.White.copy(if (dark) .20f else .82f),
        Color.White.copy(if (dark) .15f else .68f)), endY = with(LocalDensity.current) { 30.dp.toPx() })
    Column(modifier.fillMaxWidth().shadow(if (dark) 0.dp else 5.dp, shape, clip = false,
        ambientColor = Ink.copy(.14f), spotColor = Ink.copy(.11f))
        .clip(shape).then(if (dark) Modifier.background(Color.Black.copy(.56f)) else Modifier)
        .background(fill).then(if (onClick == null) Modifier else Modifier.clickable(interactionSource = null, indication = null, onClick = onClick))
        .padding(pad), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun Caption(text: String, modifier: Modifier = Modifier, highlight: Boolean = false) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color =
        if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Title(text: String, glyph: Glyph? = null, end: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (glyph != null) Mark(glyph, tint = MaterialTheme.colorScheme.primary)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        end?.invoke()
    }
}

@Composable
fun PairLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Caption(label, Modifier.weight(1f))
        Text(value, Modifier.weight(1.35f), style = MaterialTheme.typography.labelLarge,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
fun Pill(label: String, modifier: Modifier = Modifier, glyph: Glyph? = null, accent: Boolean = false,
    enabled: Boolean = true, danger: Boolean = false, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .97f else 1f, tween(160), label = "press")
    val background = when {
        accent -> colors.primary
        LocalNight.current -> Color.White.copy(.14f)
        else -> Color(0xff263447).copy(.07f)
    }
    val ink = if (danger) colors.error else if (accent) colors.onPrimary else colors.onSurface
    Row(modifier.heightIn(min = 48.dp).scale(scale).alpha(if (enabled) 1f else .48f).clip(MaterialTheme.shapes.medium)
        .background(background).clickable(source, null, enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 15.dp, vertical = 10.dp),
        Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (glyph != null) Mark(glyph, 18.dp, ink)
        Text(label, color = ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun IconAction(icon: Glyph, label: String, checked: Boolean = false, action: () -> Unit) {
    IconButton(onClick = action, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.semantics { contentDescription = label }) {
        Mark(icon, 22.dp, if (checked) MaterialTheme.colorScheme.primary else LocalContentColor.current, checked)
    }
}

@Composable
fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, large: Boolean = false,
    onChange: (Boolean) -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var drag by remember(checked, enabled, rtl) { mutableStateOf<Float?>(null) }
    val commit by rememberUpdatedState(onChange)
    val position = if (checked) 1f else 0f
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (enabled) 1f else .55f)
        .pointerInput(checked, enabled, rtl) {
            if (enabled) detectHorizontalDragGestures(
                onDragCancel = { drag = null },
                onDragEnd = {
                    val value = (drag ?: position) >= .5f
                    drag = null
                    if (value != checked) commit(value)
                }
            ) { change, delta ->
                change.consume()
                val step = delta / 18.dp.toPx() * if (rtl) -1f else 1f
                drag = ((drag ?: position) + step).coerceIn(0f, 1f)
            }
        }
        .toggleable(checked, interactionSource = null, indication = null, enabled = enabled,
                role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall)
        val colors = MaterialTheme.colorScheme
        val progress by animateFloatAsState(drag ?: position, if (drag == null) tween(160) else snap(), label = "switch")
        val track = lerp(colors.onSurface.copy(.30f), colors.primary, progress)
        Box(Modifier.size(46.dp, 28.dp).background(track, CircleShape), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.offset { IntOffset((3.dp + 18.dp * progress).roundToPx(), 0) }.size(22.dp).shadow(1.dp,CircleShape)
                .background(if (progress >= .5f) colors.onPrimary else Color.White, CircleShape))
        }
    }
}

// Draw a single selection under the pointer. Do not navigate or write a
// preference until the drag ends. Child selectables still handle taps/TalkBack.
@Composable
internal fun DragSelection(count: Int, selected: Int, click: (Int) -> Unit,
    content: @Composable (Modifier, Float?) -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val commit by rememberUpdatedState(click)
    var drag by remember(count, selected, rtl) { mutableStateOf<Float?>(null) }
    val gesture = Modifier.pointerInput(count, selected, rtl) {
        detectHorizontalDragGestures(
            onDragCancel = { drag = null },
            onDragEnd = {
                val next = drag?.roundToInt()
                drag = null
                if (next != null && next != selected) commit(next)
            }
        ) { change, _ ->
            change.consume()
            val x = change.position.x / size.width.coerceAtLeast(1)
            drag = ((if (rtl) 1f - x else x) * count - .5f).coerceIn(0f, count - 1f)
        }
    }
    content(gesture, drag)
}

// Measure translated labels at the actual font scale, keeping equal drag targets.
@Composable
internal fun labelHeight(labels: List<String>, width: Dp, style: TextStyle): Dp {
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val pixels = with(density) { width.roundToPx().coerceAtLeast(1) }
    return remember(measure, labels, pixels, style) {
        val bounds = Constraints(maxWidth = pixels)
        with(density) { labels.maxOf { measure.measure(it, style, constraints = bounds).size.height }.toDp() }
    }
}

@Composable
fun Choices(labels: List<String>, selected: Int, role: Role = Role.RadioButton, click: (Int) -> Unit) {
    val dark = LocalNight.current
    val shape = MaterialTheme.shapes.medium
    val optionShape = MaterialTheme.shapes.small
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape)
        .background(if (dark) Color.White.copy(.08f) else Ink.copy(.07f)).padding(4.dp)) {
        val width = maxWidth / labels.size
        val style = MaterialTheme.typography.labelLarge
        val height = maxOf(48.dp, labelHeight(labels, width - 8.dp, style) + 12.dp)
        DragSelection(labels.size, selected, click) { gesture, drag ->
            val left by animateDpAsState(width * (drag ?: selected.coerceAtLeast(0).toFloat()),
                if (drag == null) tween(220) else snap(), label = "choice")
            if (selected >= 0 || drag != null) Box(Modifier.offset { IntOffset(left.roundToPx(), 0) }
                .width(width).height(height).clip(optionShape).background(Color.White.copy(if (dark) .20f else .92f)))
            Row(Modifier.fillMaxWidth().then(gesture).selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f).height(height).clip(optionShape)
                        .selectable(index == selected, interactionSource = null, indication = null, role = role) { click(index) }, Alignment.Center) {
                        Text(label, Modifier.padding(horizontal = 3.dp), style = style, textAlign = TextAlign.Center,
                            color = if (index == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun AdkDialog(title: String, cancel: () -> Unit, confirm: String, valid: Boolean = true,
    accept: () -> Unit, dismissLabel: String? = str(R.string.cancel), body: @Composable ColumnScope.() -> Unit) {
    val languageContext = LocalContext.current
    val configuration = LocalConfiguration.current
    Dialog(onDismissRequest = cancel) {
        CompositionLocalProvider(LocalContext provides languageContext, LocalConfiguration provides configuration) {
            Column(Modifier.widthIn(max = 410.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface.copy(.98f)).verticalScroll(rememberScrollState())
                .padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                body()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (dismissLabel != null) TextButton(onClick = cancel, shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f)) { Text(dismissLabel) }
                    TextButton(onClick = accept, shape = MaterialTheme.shapes.medium,
                        enabled = valid, modifier = Modifier.weight(1f)) { Text(confirm) }
                }
            }
        }
    }
}

@Composable
fun ConfirmButton(text: String, body: String, danger: Boolean = false, action: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Pill(text, danger = danger) { open = true }
    if (open) AdkDialog(text, { open = false }, text, accept = { open = false; action() }) { Caption(body) }
}
