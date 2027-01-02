package com.adk.audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import com.adk.audio.data.RoomAcoustics
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import com.adk.audio.R
import com.adk.audio.data.Absorption
import com.adk.audio.data.Finish
import com.adk.audio.data.RoomSpec
import com.adk.audio.data.RoomSource
import kotlin.math.min
import kotlin.math.roundToInt

/** Same octave scale for the room and the selected venue. No running animation. */
@Composable
internal fun DecayBands(times: List<Double>) {
    val colors = MaterialTheme.colorScheme
    val peak = times.maxOrNull()?.coerceAtLeast(.1) ?: .1
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth / LocalDensity.current.fontScale >= 318.dp && peak < 10) 6 else 3
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            times.indices.toList().chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { i ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(str(R.string.decay, times[i]), style = MaterialTheme.typography.labelSmall,
                                color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.width(12.dp).height(36.dp)
                                .background(colors.onSurface.copy(.09f), CircleShape),
                                contentAlignment = Alignment.BottomCenter) {
                                Box(Modifier.fillMaxWidth().fillMaxHeight((times[i] / peak).toFloat())
                                    .background(colors.primary, CircleShape))
                            }
                            Text(frequency(RoomAcoustics.frequencies[i] * 1000),
                                style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RoomEditor(s: Screen) {
    val p = s.profile
    val room = p.room
    var face by rememberSaveable { mutableIntStateOf(0) }
    var reflection by rememberSaveable { mutableStateOf(false) }
    val labels = str(R.string.room_faces).split(',')
    val materials = str(R.string.room_materials).split(',')
    val absorption = room.faces[face]
    val material = Finish.entries.indexOfFirst { it.absorption == absorption }
    val colors = MaterialTheme.colorScheme
    fun edit(change: (RoomSpec) -> RoomSpec) {
        s.vm.edit(p.id) { it.copy(room = change(it.room)) }
    }
    fun surface(index: Int, change: (Absorption) -> Absorption) {
        edit { r -> r.copy(faces = r.faces.mapIndexed { i, a -> if (i == index) change(a) else a }) }
    }
    Glass {
        Title(str(R.string.room_size), Glyph.LAYERS) {
            Text(str(R.string.room_volume, room.volume), color = colors.primary,
                style = MaterialTheme.typography.titleSmall)
        }
        val source = RoomSource.from(p)
        val prediction = remember(room, source) { room.predict(source) }
        RoomDiagram(room, face, source, prediction.distanceMetres, Modifier.fillMaxWidth().height(112.dp)
            .background(colors.onSurface.copy(.055f), MaterialTheme.shapes.medium).padding(10.dp))
        Title(str(R.string.room_rt))
        DecayBands(prediction.seconds)
        if (prediction.plan.earlyMb > -9000)
            PairLine(str(R.string.early_estimate), str(R.string.delay_ms, prediction.plan.delayMs))
        if (prediction.distanceMetres + .005 < source.cm / 100.0)
            PairLine(str(R.string.room_distance), str(R.string.meters, prediction.distanceMetres))
        Dimension(str(R.string.room_x), room.width, 400) { v -> edit { it.copy(width = v) } }
        Dimension(str(R.string.room_y), room.length, 600) { v -> edit { it.copy(length = v) } }
        Dimension(str(R.string.room_z), room.height, 180) { v -> edit { it.copy(height = v) } }
    }
    Glass {
        Title(str(R.string.room_finish)) {
            var open by remember { mutableStateOf(false) }
            Box {
                Pill(materials.getOrNull(material) ?: str(R.string.room_custom), glyph = Glyph.LAYERS) { open = true }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    Finish.entries.forEachIndexed { i, finish ->
                        DropdownMenuItem(text = { Text(materials[i]) }, trailingIcon = {
                            if (i == material) Mark(Glyph.CHECK, 18.dp, colors.primary)
                        }, onClick = {
                            open = false
                            surface(face) { finish.absorption }
                        })
                    }
                }
            }
        }
        labels.chunked(3).forEachIndexed { row, group ->
            val start = row * 3
            Choices(group, (face - start).takeIf { it in group.indices } ?: -1) { face = start + it }
        }
        Choices(listOf(str(R.string.room_absorb), str(R.string.room_reflect)), if (reflection) 1 else 0) {
            reflection = it == 1
        }
        key(face, reflection, material) {
            RoomAcoustics.frequencies.forEachIndexed { i, hz ->
                val value = if (reflection) 100 - absorption[i] else absorption[i]
                Percent(frequency(hz * 1000), value) { v ->
                    surface(face) { it.with(i, if (reflection) 100 - v else v) }
                }
            }
        }
        if (face < 4) Pill(str(R.string.room_all_walls), Modifier.fillMaxWidth()) {
            edit { r -> r.copy(faces = List(4) { r.faces[face] } + r.faces.drop(4)) }
        }
    }
    Glass {
        LevelSlider(str(R.string.air_temp), room.temperature.toFloat(), 0f..40f, 1f,
            label = { str(R.string.celsius, it.roundToInt()) }) { v -> edit { it.copy(temperature = v.roundToInt()) } }
        LevelSlider(str(R.string.air_rh), room.humidity.toFloat(), 10f..100f, 1f,
            label = { str(R.string.percent, it.roundToInt()) }) { v -> edit { it.copy(humidity = v.roundToInt()) } }
        HorizontalDivider()
        Percent(str(R.string.room_scatter), room.diffusion) { v -> edit { it.copy(diffusion = v) } }
        Percent(str(R.string.room_dense), room.density) { v -> edit { it.copy(density = v) } }
        ConfirmButton(str(R.string.room_reset), str(R.string.room_confirm)) { edit { RoomSpec(speakers = it.speakers) } }
    }
}

@Composable
private fun Dimension(title: String, value: Int, limit: Int, commit: (Int) -> Unit) {
    LevelSlider(title, value.toFloat(), 20f..limit.toFloat(), 1f, displayUnit = 10f,
        label = { str(R.string.meters, it / 10f) }) { commit(it.roundToInt()) }
}

@Composable
private fun Percent(title: String, value: Int, commit: (Int) -> Unit) {
    LevelSlider(title, value.toFloat(), 0f..100f, 1f,
        label = { str(R.string.percent, it.roundToInt()) }) { commit(it.roundToInt()) }
}

/** Axonometric projection of the actual dimensions. Draw the selected surface last. */
@Composable
private fun RoomDiagram(room: RoomSpec, selected: Int, source: RoomSource, distance: Double, modifier: Modifier) {
    val colors = com.adk.audio.ui.theme.LocalDiagramColors.current
    val grid = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) { drawRoomDiagram(room, selected, source, distance, colors, grid) }
}

internal fun DrawScope.drawRoomDiagram(room: RoomSpec, selected: Int, source: RoomSource,
    distance: Double, colors: ColorScheme, grid: Color = colors.onSurface) {
        val dx = Offset(.86f, .39f) * room.width.toFloat()
        val dy = Offset(-.69f, .5f) * room.length.toFloat()
        val dz = Offset(0f, -room.height.toFloat())
        val scale = .92f * min(size.width / (dx.x - dy.x), size.height / (dx.y + dy.y - dz.y))
        val origin = center - (dx + dy + dz) * (.5f * scale)
        fun point(x: Float, y: Float, z: Float) = origin + (dx*x + dy*y + dz*z)*scale
        val a = point(0f,0f,0f)
        val b = point(1f,0f,0f)
        val c = point(1f,1f,0f)
        val d = point(0f,1f,0f)
        val up = dz*scale
        val faces = listOf(listOf(a,b,b+up,a+up), listOf(d,c,c+up,d+up),
            listOf(a,d,d+up,a+up), listOf(b,c,c+up,b+up), listOf(a,b,c,d),
            listOf(a+up,b+up,c+up,d+up))
        for (i in listOf(4,0,2,1,3,5).filter { it != selected } + selected) {
            val path = Path().apply {
                faces[i].forEachIndexed { n, v -> if (n == 0) moveTo(v.x,v.y) else lineTo(v.x,v.y) }
                close()
            }
            if (i == selected) {
                drawPath(path, Brush.verticalGradient(listOf(colors.primary.copy(.58f), colors.primary.copy(.16f))))
                drawPath(path, colors.primary, style = Stroke(1.6.dp.toPx()))
            } else {
                drawPath(path, colors.onSurface.copy(.025f))
                drawPath(path, grid.copy(.40f), style = Stroke(.9.dp.toPx()))
            }
        }
        val theta = Math.toRadians(source.angle.toDouble())
        val z = min(12f / room.height, .5f)
        val x = room.seat.horizontal.toFloat()
        val y = room.seat.depth.toFloat()
        val listener = point(x,y,z)
        if (room.speakers.enabled) {
            room.speakers.layout.roles.forEach { role ->
                val v = room.speakers.at(role).vector(room)
                val at = point(x + (10*v[1]/room.width).toFloat(),y - (10*v[0]/room.length).toFloat(),
                    z + (10*v[2]/room.height).toFloat())
                drawLine(colors.onSurface.copy(.35f),listener,at,1.dp.toPx())
                drawCircle(colors.primary,2.5.dp.toPx(),at)
            }
            drawCircle(colors.onSurface,4.dp.toPx(),listener)
            return
        }
        val emitter = point(x + (10 * distance * kotlin.math.sin(theta) / room.width).toFloat(),
            y - (10 * distance * kotlin.math.cos(theta) / room.length).toFloat(), z)
        drawLine(colors.onSurface, listener, emitter, 1.5.dp.toPx())
        drawCircle(colors.onSurface, 3.dp.toPx(), listener)
        drawCircle(colors.surface, 5.dp.toPx(), emitter)
        drawCircle(colors.primary, 3.5.dp.toPx(), emitter)
}
