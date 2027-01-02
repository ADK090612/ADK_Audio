package com.adk.audio.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import com.adk.audio.data.RoomSource
import com.adk.audio.platform.EffectPhase
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.adk.audio.R
import com.adk.audio.data.Venue
import com.adk.audio.platform.HallStatus
import kotlin.math.*

@Composable
internal fun stageLabel(s: Screen): String = when {
    !s.profile.spatial || s.profile.amount == 0 || !s.settings.enabled -> str(R.string.off)
    s.eq.spatialExcluded -> str(R.string.effect_excluded)
    s.eq.session?.id == 0 -> str(R.string.hall_unavailable)
    s.eq.phase != EffectPhase.CONFIRMED -> phaseText(s.eq.phase)
    s.eq.partial -> str(R.string.eq_partial)
    s.eq.stereoPreview -> str(R.string.speaker_preview)
    s.eq.mappedLayout -> str(R.string.speaker_mapped,s.profile.room.speakers.layout.label,s.eq.verifiedChannels)
    s.eq.spatialVerified -> str(R.string.confirmed)
    s.eq.waitingForLayout -> str(R.string.layout_wait, s.eq.verifiedChannels, s.eq.requestedChannels)
    s.eq.spatialError != null -> str(R.string.hall_unavailable)
    else -> str(R.string.waiting_short)
}

@Composable
private fun StagePanel(s: Screen) {
    val p = s.profile
    Glass {
        Toggle(str(R.string.stage), p.spatial, large = true) { enabled ->
            s.vm.edit(p.id) { it.copy(spatial = enabled, amount = if (enabled && it.amount == 0) 60 else it.amount) }
            if (enabled && !s.settings.enabled) s.enable(true)
        }
        EffectApps(s, spatial = true)
        if (p.spatial && s.settings.enabled)
            Caption(stageLabel(s), highlight = s.eq.spatialVerified && !s.eq.partial)
        if (p.spatial && !s.settings.enabled)
            Pill(str(R.string.master_on), Modifier.fillMaxWidth()) { s.enable(true) }
        LevelSlider(str(R.string.stage_strength),p.amount.toFloat(),0f..100f,1f,
            label = { str(R.string.percent,it.roundToInt()) }) { v ->
            s.vm.edit(p.id) { it.copy(amount = v.roundToInt(), spatial = it.spatial && v > 0) }
        }
    }
}

@Composable
private fun SingleSource(s: Screen) {
    val p = s.profile
    if (!p.room.speakers.enabled) {
        Glass {
            Title(str(R.string.single_source))
            key(p.id, s.routes.selectionIdentity) {
                StagePad(RoomSource(p.azimuth, p.distanceCm), p.spatial, p.amount) { position ->
                    s.vm.edit(p.id) { it.copy(azimuth = position.angle, distanceCm = position.cm) }
                }
            }
            LevelSlider(str(R.string.angle),p.azimuth.toFloat(),-60f..60f,1f,
                label = { str(R.string.degrees,it.roundToInt()) }) { v ->
                s.vm.edit(p.id) { it.copy(azimuth = v.roundToInt()) }
            }
            LevelSlider(str(R.string.distance),p.distanceCm.toFloat(),100f..300f,1f, displayUnit = 100f,
                label = { str(R.string.meters,it/100) }) { v ->
                s.vm.edit(p.id) { it.copy(distanceCm = v.roundToInt()) }
            }
        }
    }
}

// Only the handle captures drags. Swiping elsewhere scrolls the page as usual.
@Composable
internal fun StagePad(saved: RoomSource, enabled: Boolean, amount: Int, commit: (RoomSource) -> Unit) {
    val colors = com.adk.audio.ui.theme.LocalDiagramColors.current
    val grid = MaterialTheme.colorScheme.onSurface
    val backdrop = MaterialTheme.colorScheme.onSurface.copy(.055f)
    val latest by rememberUpdatedState(commit)
    var draft by remember(saved) { mutableStateOf<RoomSource?>(null) }
    var pending by remember(saved) { mutableStateOf<RoomSource?>(null) }
    LaunchedEffect(pending) {
        if (pending != null) {
            kotlinx.coroutines.delay(900)
            pending = null
        }
    }
    val position = draft ?: pending ?: saved
    val current by rememberUpdatedState(position)
    fun submit(next: RoomSource) {
        if (next != saved || pending != null) {
            pending = next
            latest(next)
        }
    }
    val submitLatest by rememberUpdatedState(::submit)
    Canvas(Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.medium)
        .background(backdrop).pointerInput(saved) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val origin = Offset(size.width / 2f, size.height * .86f)
                val radius = min(size.width * .49f, size.height * .76f).coerceAtLeast(1f)
                val a = PI * current.angle / 180
                val handle = origin + Offset(sin(a).toFloat(), -cos(a).toFloat()) * (radius * current.cm / 300f)
                fun locate(point: Offset): RoomSource {
                    val dx = point.x - origin.x
                    val dy = (origin.y - point.y).coerceAtLeast(0f)
                    val angle = Math.toDegrees(atan2(dx, dy).toDouble()).roundToInt().coerceIn(-60, 60)
                    val cm = (hypot(dx, dy) * 300 / radius).roundToInt().coerceIn(100, 300)
                    return RoomSource(angle, cm)
                }
                if ((down.position - handle).getDistance() <= 24.dp.toPx()) {
                    try {
                        val finished = drag(down.id) { event ->
                            event.consume()
                            draft = locate(handle + (event.position - down.position))
                        }
                        if (finished) draft?.let { submitLatest(it) }
                    } finally { draft = null }
                } else {
                    val up = waitForUpOrCancellation()
                    if (up != null && up.position.y < origin.y) submitLatest(locate(up.position))
                }
            }
        }) {
        val origin = Offset(center.x,size.height*.86f)
        val r = min(size.width*.49f,size.height*.76f)
        fun at(degrees: Int, k: Float): Offset {
            val a = PI*degrees/180
            return origin + Offset(sin(a).toFloat(),-cos(a).toFloat())*(r*k)
        }
        for (n in 1..3) {
            val radius = r*n/3
            drawArc(grid.copy(.35f),210f,120f,false,
                origin-Offset(radius,radius),Size(2*radius,2*radius),style=Stroke(1.dp.toPx()))
        }
        for (angle in -60..60 step 30) drawLine(grid.copy(.25f),origin,at(angle,1f),1.dp.toPx())
        val point = at(position.angle,position.cm/300f)
        val tint = if (enabled) colors.primary else colors.onSurfaceVariant
        drawLine(tint.copy(.60f),origin,point,2.dp.toPx())
        drawCircle(colors.onSurface,5.dp.toPx(),origin)
        val halo = (16 + amount*.26f).dp.toPx()
        drawCircle(Brush.radialGradient(listOf(tint.copy(.5f),tint.copy(0f)),point,halo),halo,point)
        drawCircle(tint,8.dp.toPx(),point)
        drawCircle(colors.surface,3.dp.toPx(),point)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Caption(str(R.string.degrees, position.angle) + "  ·  " + str(R.string.meters, position.cm / 100f),
            Modifier.weight(1f), highlight = draft != null)
        TextButton(shape = MaterialTheme.shapes.medium, onClick = { submit(RoomSource(0, 100)) }) { Text(str(R.string.front)) }
    }
}

@Composable
fun SpatialPage(s: Screen, wide: Boolean) {
    val p = s.profile
    key(p.id) {
        var section by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
        Choices(listOf(str(R.string.room_tab),str(R.string.speakers_tab)),section) { section = it }
        if (section == 0) {
            TwoColumns(wide,{
                RoomPanel(s)
                SeatEditor(s)
            },{ RoomOptions(s) })
        } else {
            TwoColumns(wide,{
                StagePanel(s)
            },{
                SpeakerEditor(s)
                SingleSource(s)
            })
        }
    }
}

@Composable
private fun RoomPanel(s: Screen) {
    val p = s.profile
    Glass {
        Choices(listOf(str(R.string.room_venue),str(R.string.room_custom)),if (p.customRoom) 1 else 0) { i ->
            if (p.customRoom != (i == 1)) s.vm.edit(p.id) { it.copy(customRoom = i == 1) }
        }
        Toggle(str(if (p.customRoom) R.string.room_on else R.string.hall), p.hallEnabled, large = true) { on ->
            s.vm.edit(p.id) { it.copy(hallEnabled = on, wet = if (on && it.wet == 0) 35 else it.wet) }
            if (on && !s.settings.enabled) s.enable(true)
        }
        EffectApps(s, spatial = false)
        if (p.hallEnabled && !s.settings.enabled)
            Pill(str(R.string.master_on), Modifier.fillMaxWidth()) { s.enable(true) }
        if (p.hallEnabled && s.settings.enabled) {
            val hall = s.eq.hall
            if (s.eq.hallExcluded) Caption(str(R.string.effect_excluded))
            else if (s.eq.partial) Caption(str(R.string.eq_partial))
            else if (hall.status == HallStatus.CONFIRMED && hall.decayMs != null) {
                PairLine(str(R.string.early_read), str(R.string.decay, hall.decayMs / 1000f))
                if (hall.earlyMs == null && (!p.customRoom ||
                        p.room.predict(RoomSource.from(p)).plan.earlyMb > -9000)) Caption(str(R.string.early_unknown))
            } else Caption(hallLabel(hall.status))
        }
        LevelSlider(str(R.string.intensity), p.wet.toFloat(), 0f..100f, 1f,
            label = { str(R.string.percent, it.roundToInt()) }) { v ->
            s.vm.edit(p.id) { it.copy(wet = v.roundToInt(), hallEnabled = it.hallEnabled && v > 0) }
        }
    }
}

@Composable
private fun RoomOptions(s: Screen) {
    val p = s.profile
    if (p.customRoom) RoomEditor(s) else {
        val selected = Venue.find(p.venueId) ?: Venue.VIENNA
        Glass {
            Title(str(venueNames[selected.ordinal]))
            Caption(str(if (selected.arrival != null) R.string.venue_decay else R.string.room_rt))
            DecayBands(selected.seconds)
            selected.arrival?.let {
                PairLine(str(R.string.early_delay), str(R.string.delay_range, it.first, it.last))
            }
        }
        VenueList(selected) { venue -> s.vm.edit(p.id) { it.copy(venueId = venue.key) } }
    }
}

private val venueNames = listOf(R.string.vienna, R.string.boston, R.string.amsterdam, R.string.scala,
    R.string.met, R.string.wembley)

@Composable
internal fun VenueList(selected: Venue, select: (Venue) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val cities = str(R.string.venue_cities).split(',')
    Glass(pad = 10.dp) {
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Venue.entries.forEach { venue ->
                val active = selected == venue
                Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(MaterialTheme.shapes.medium)
                    .background(if (active) colors.primary.copy(.13f) else Color.Transparent)
                    .selectable(active, interactionSource = null, indication = null, role = Role.RadioButton) {
                        if (!active) select(venue)
                    }.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VenueMark(venue, active)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(str(venueNames[venue.ordinal]), style = MaterialTheme.typography.titleSmall,
                            color = if (active) colors.primary else colors.onSurface)
                        Caption(cities[venue.ordinal] + "  ·  " + str(R.string.decay, venue.midMs / 1000f))
                    }
                    if (active) Mark(Glyph.CHECK, 18.dp, colors.primary)
                }
            }
        }
    }
}

@Composable
fun hallLabel(status: HallStatus) = str(when (status) {
    HallStatus.OFF -> R.string.off
    HallStatus.WAITING -> R.string.waiting_short
    HallStatus.CONFIRMED -> R.string.confirmed
    HallStatus.NO_CONTROL -> R.string.effect_busy
    HallStatus.UNSUPPORTED -> R.string.not_supported
    HallStatus.FAILED -> R.string.failure
})
