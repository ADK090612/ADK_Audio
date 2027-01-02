package com.adk.audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.adk.audio.R
import com.adk.audio.data.*
import kotlin.math.*

@Composable
internal fun SpeakerEditor(s: Screen) {
    val p = s.profile
    val room = p.room
    val setup = room.speakers
    val channels = s.eq.verifiedChannels
    val layout = setup.layout
    val roles = layout.roles
    var menu by remember { mutableStateOf(false) }
    var selected by rememberSaveable(p.id,layout) { mutableIntStateOf(0) }
    val role = roles.getOrElse(selected) { roles.first() }
    val placement = setup.at(role)
    val names = str(R.string.speaker_roles).split(',')
    fun update(block: (SpeakerSetup) -> SpeakerSetup) {
        s.vm.edit(p.id) { it.copy(room = it.room.copy(speakers = block(it.room.speakers))) }
    }
    fun move(change: (Placement) -> Placement) {
        update { live ->
            if (live.layout != layout) live else live.copy(placements =
                live.placements + (role to change(live.at(role))))
        }
    }
    Glass {
        Title(str(R.string.speaker_layout)) {
            Box {
                Pill((if (setup.enabled) layout.label else str(R.string.single_source)) + "  ▾") { menu = true }
                DropdownMenu(menu,{ menu = false }) {
                    DropdownMenuItem(text = { Text(str(R.string.single_source)) },
                        trailingIcon = { if (!setup.enabled) Mark(Glyph.CHECK) }, onClick = {
                            menu = false
                            update { it.copy(enabled = false) }
                        })
                    Layout.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label + "  ·  " + str(R.string.channel_count,option.size)) },
                            trailingIcon = { if (setup.enabled && layout == option) Mark(Glyph.CHECK) }, onClick = {
                                menu = false
                                update { it.copy(layout = option,enabled = true) }
                            })
                    }
                }
            }
        }
        if (channels > 0) PairLine(str(R.string.engine_channels),str(R.string.channel_count,channels))
        if (!setup.enabled) {
            val suggested = Layout.suggested(channels)
            val label = str(R.string.speaker_layout)
            Pill(if (suggested == null) label + "  ▾" else suggested.label + " · " + label, Modifier.fillMaxWidth()) {
                if (suggested == null) menu = true // Let the listener choose among equal-size layouts.
                else update { it.copy(layout = suggested, enabled = true) }
            }
            return@Glass
        }
        key(layout) {
            SpeakerMap(room,role,{ selected = roles.indexOf(it) },null) { who,angle,cm ->
                update { live ->
                    if (live.layout != layout) live else live.copy(placements = live.placements +
                        (who to live.at(who).copy(azimuth = angle,cm = cm)),enabled = true)
                }
            }
        }
        roles.chunked(4).forEach { row ->
            Choices(row.map { it.name },row.indexOf(role)) { selected = roles.indexOf(row[it]) }
        }
        HorizontalDivider()
        Title(role.name + " · " + names[role.ordinal])
        val actual = placement.metres(room)
        if (abs(actual - placement.cm / 100.0) > .005)
            PairLine(str(R.string.room_distance),str(R.string.meters,actual))
        key(role,layout,s.routes.selectionIdentity) {
            LevelSlider(str(R.string.angle),placement.azimuth.toFloat(),-180f..180f,1f,
                label = { str(R.string.degrees,it.roundToInt()) }) { angle ->
                move { it.copy(azimuth = angle.roundToInt()) }
            }
            LevelSlider(str(R.string.speaker_height),placement.elevation.toFloat(),-30f..90f,1f,
                label = { str(R.string.degrees,it.roundToInt()) }) { elevation ->
                move { it.copy(elevation = elevation.roundToInt()) }
            }
            LevelSlider(str(R.string.distance),placement.cm.toFloat(),50f..600f,1f,displayUnit = 100f,
                label = { str(R.string.meters,it/100) }) { cm -> move { it.copy(cm = cm.roundToInt()) } }
            LevelSlider(str(R.string.speaker_level),placement.trim/10f,-24f..6f,.1f,
                label = { str(R.string.db,it) }) { db -> move { it.copy(trim = (db*10).roundToInt()) } }
        }
        if (s.eq.spatialVerified && s.eq.speakerAttenuationMb > 0)
            PairLine(str(R.string.speaker_pad),str(R.string.db,-s.eq.speakerAttenuationMb / 100f))
        TextButton(shape = MaterialTheme.shapes.medium, onClick = { update { it.copy(placements = it.placements - role) } },
            enabled = role in setup.placements) { Text(str(R.string.speaker_reset)) }
    }
}

@Composable
internal fun SeatEditor(s: Screen) {
    val p = s.profile
    val room = p.room
    fun seat(position: Seat) {
        s.vm.edit(p.id) { live -> live.copy(room = live.room.copy(seat = position)) }
    }
    Glass {
        Title(str(R.string.seat))
        val source = if (room.speakers.enabled) null else Placement(p.azimuth,0,p.distanceCm,0)
        SpeakerMap(room,null,{},::seat,source) { _,_,_ -> }
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            Caption(str(R.string.seat_xy,room.seat.x,room.seat.y),Modifier.weight(1f))
            TextButton(shape = MaterialTheme.shapes.medium, onClick = { seat(Seat()) },enabled = room.seat != Seat()) {
                Text(str(R.string.seat_home))
            }
        }
        var fine by rememberSaveable { mutableStateOf(false) }
        TextButton(shape = MaterialTheme.shapes.medium, onClick = { fine = !fine }) { Text(str(R.string.seat_fine) + if (fine) "  ▴" else "  ▾") }
        if (fine) {
            LevelSlider(str(R.string.seat_x),room.seat.x.toFloat(),5f..95f,1f,
                label = { str(R.string.percent,it.roundToInt()) }) { seat(room.seat.copy(x = it.roundToInt())) }
            LevelSlider(str(R.string.seat_y),room.seat.y.toFloat(),5f..95f,1f,
                label = { str(R.string.percent,it.roundToInt()) }) { seat(room.seat.copy(y = it.roundToInt())) }
        }
    }
}

// Overhead view. Layer height contracts the projected horizontal distance.
// Drags stay local until release. The role buttons also reach coincident positions.
@Composable
internal fun SpeakerMap(room: RoomSpec, selected: Speaker?, select: (Speaker) -> Unit, moveSeat: ((Seat) -> Unit)?,
    single: Placement? = null, save: (Speaker,Int,Int) -> Unit) {
    val setup = room.speakers
    val roles = if (single == null) setup.layout.roles else listOf(Speaker.C)
    val colors = com.adk.audio.ui.theme.LocalDiagramColors.current
    val gridColor = MaterialTheme.colorScheme.onSurface
    val backdrop = MaterialTheme.colorScheme.onSurface.copy(.05f)
    val text = rememberTextMeasurer(cacheSize = 16)
    val style = MaterialTheme.typography.labelSmall
    val current by rememberUpdatedState(selected)
    val commit by rememberUpdatedState(save)
    var dragPoint by remember(room) { mutableStateOf<Pair<Speaker,Placement>?>(null) }
    val move by rememberUpdatedState(moveSeat)
    var draft by remember(room) { mutableStateOf<Seat?>(null) }
    val points = remember(room,single) { roles.associateWith { (single ?: setup.at(it)).fixedVector(room) } }
    val w = room.width / 10f
    val h = room.length / 10f
    fun anchor(roomCenter: Offset,scale: Float) = roomCenter + Offset(0f,.12f*h*scale)
    fun listener(at: Seat,roomCenter: Offset,scale: Float) =
        roomCenter + Offset((at.x-50)*w*.01f,(at.y-50)*h*.01f) * scale
    fun point(v: DoubleArray,center: Offset,scale: Float) =
        center + Offset(v[1].toFloat(),-v[0].toFloat()) * scale
    Canvas(Modifier.fillMaxWidth().aspectRatio((w/h).coerceIn(.85f,1.4f))
        .background(backdrop,MaterialTheme.shapes.medium).pointerInput(room) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val middle = Offset(size.width/2f,size.height/2f)
                val pad = 19.dp.toPx()
                val scale = min((size.width-2*pad)/w,(size.height-2*pad)/h).coerceAtLeast(.01f)
                val center = anchor(middle,scale)
                val seat = listener(room.seat,middle,scale)
                if (move != null && (seat-down.position).getDistance() < 24.dp.toPx()) {
                    try {
                        val up = drag(down.id) { event ->
                            event.consume()
                            val offset = seat + (event.position - down.position) - middle
                            draft = Seat((50+100*offset.x/(w*scale)).roundToInt().coerceIn(5,95),
                                (50+100*offset.y/(h*scale)).roundToInt().coerceIn(5,95))
                        }
                        if (up) draft?.let { move?.invoke(it) }
                    } finally { draft = null }
                    return@awaitEachGesture
                }
                if (move != null) return@awaitEachGesture
                fun distance(r: Speaker) = (point(points.getValue(r),center,scale) - down.position).getDistance()
                val target = roles.minBy { distance(it) - (if (current == it) 2.dp.toPx() else 0f) }
                if (distance(target) > 22.dp.toPx()) return@awaitEachGesture
                select(target)
                val before = setup.at(target)
                val start = point(points.getValue(target),center,scale) - center
                try {
                    val up = drag(down.id) { event ->
                        event.consume()
                        val xy = start + (event.position - down.position)
                        val angle = Math.toDegrees(atan2(xy.x.toDouble(),-xy.y.toDouble())).roundToInt()
                        val horizontal = cos(Math.toRadians(before.elevation.toDouble()))
                        val cm = if (horizontal < .1) before.cm else
                            (100 * xy.getDistance() / (scale * horizontal)).roundToInt().coerceIn(50,600)
                        dragPoint = target to before.copy(azimuth = angle,cm = cm)
                    }
                    if (up) dragPoint?.second?.let { commit(target,it.azimuth,it.cm) }
                } finally { dragPoint = null }
            }
        }) {
        val pad = 19.dp.toPx()
        val scale = min((size.width-2*pad)/w,(size.height-2*pad)/h).coerceAtLeast(.01f)
        val origin = anchor(center,scale)
        val seat = listener(draft ?: room.seat,center,scale)
        val x = w*scale/2
        val y = h*scale/2
        val grid = gridColor.copy(.35f)
        for (n in -2..2) {
            drawLine(grid,center + Offset(n*x/2,-y),center + Offset(n*x/2,y),1.dp.toPx())
            drawLine(grid,center + Offset(-x,n*y/2),center + Offset(x,n*y/2),1.dp.toPx())
        }
        drawLine(colors.primary,center + Offset(-x*.3f,-y),center + Offset(x*.3f,-y),3.dp.toPx())
        val live = dragPoint
        fun dot(r: Speaker) = point(if (live?.first == r) live.second.fixedVector(room) else points.getValue(r),origin,scale)
        for (r in roles) drawLine(if (r == selected) colors.primary else grid,seat,dot(r),
            if (r == selected) 2.dp.toPx() else 1.dp.toPx())
        // The overhead layer can project onto the same spot as a front or rear
        // speaker. Keep the selected label and use dots for crowded neighbours.
        val occupied = ArrayList<Pair<Offset,Float>>(roles.size)
        val order = if (selected == null) roles else listOf(selected) + (roles - selected)
        for (r in order) {
            val at = dot(r)
            val raised = (single ?: setup.at(r)).elevation > 0
            val fill = when {
                r == selected -> colors.primary
                raised -> colors.tertiaryContainer
                else -> colors.surfaceContainerHighest
            }
            val ink = when {
                r == selected -> colors.onPrimary
                raised -> colors.onTertiaryContainer
                else -> colors.onSurface
            }
            val label = text.measure(r.name,style)
            val rad = max(14.dp.toPx(),label.size.width/2f + 3.dp.toPx())
            val crowded = occupied.any { (point,radius) -> (point-at).getDistance() < radius + rad + 1.dp.toPx() }
            if (selected == null || crowded || (r != selected && (at-seat).getDistance() < rad + 12.dp.toPx())) {
                val tint = if (raised) colors.tertiary else colors.primary
                if (occupied.none { (point,radius) -> (point-at).getDistance() <= radius + 5.dp.toPx() })
                    drawCircle(tint,if (raised) 4.dp.toPx() else 5.dp.toPx(),at)
                continue
            }
            occupied += at to rad
            drawCircle(fill,rad,at)
            drawCircle(if (raised) colors.tertiary else colors.primary.copy(.6f),rad,at,style=Stroke(1.dp.toPx()))
            drawText(label,ink,at - Offset(label.size.width/2f,label.size.height/2f))
        }
        drawCircle(colors.onSurface.copy(.14f),17.dp.toPx(),seat)
        drawCircle(colors.surface,11.dp.toPx(),seat)
        drawCircle(colors.onSurface,7.dp.toPx(),seat)
        drawLine(colors.onSurface,seat,seat - Offset(0f,14.dp.toPx()),3.dp.toPx())
    }
}
