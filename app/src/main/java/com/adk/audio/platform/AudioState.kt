package com.adk.audio.platform

import com.adk.audio.data.Levels
import com.adk.audio.data.Profile

data class Output(val id: Int, val type: Int, val name: String, val key: String?)
enum class Evidence { UNKNOWN, EXPECTED, PLAYER, SELECTED }
data class Routes(
    val connected: List<Output> = emptyList(),
    val routed: List<Output> = emptyList(),
    val evidence: Evidence = Evidence.UNKNOWN,
    val failed: Boolean = false,
    val selectableOutputIds: Set<Int> = emptySet()
) {
    val canSelectOutput get() = selectableOutputIds.isNotEmpty()
    val single get() = routed.singleOrNull()
    fun unique(device: Output): String? = device.key?.takeIf { key ->
        connected.singleOrNull { it.key == key }?.let { it.type == device.type && it.id == device.id } == true
    }
    val key get() = single?.let { unique(it) }
    val selectionIdentity get() = key ?: routed.map { "${it.type}/${it.id}" }.sorted().joinToString(",")
    val rows get() = connected.sortedByDescending { device -> routed.any { it.id == device.id } }
}

data class Session(val id: Int, val owner: String, val local: Boolean = false, val uid: Int? = null) {
    fun sameEngine(other: Session): Boolean = id == other.id && local == other.local &&
        (uid == null || other.uid == null || uid == other.uid) &&
        (owner.isBlank() || other.owner.isBlank() || owner == other.owner)

    companion object {
        // Only the explicit compatibility setting can select this internal object.
        internal val OutputMix = Session(0, "")
    }
}

// Broadcasts are the normal source. Optional live snapshots override stale announcements.
// A UID exists only in memory until the next snapshot or stop.
class SessionBook {
    private val external = linkedMapOf<Int, Session>()
    private var live: Map<Int, Int>? = null
    private var selected = emptyList<Int>()
    // A public OPEN can precede the first active-playback snapshot.
    private var pending: Session? = null
    fun awaiting(rows: Map<Int, Int>?) = pending?.let { it.id !in rows.orEmpty() } == true
    var local: Session? = null
    val targets: List<Session> get() {
        local?.let { return listOf(it) }
        val rows = live ?: return external.values.toList().takeLast(2).asReversed()
        return selected.mapNotNull { id ->
            rows[id]?.let { Session(id, external[id]?.owner.orEmpty(), uid = it) }
        }.let { confirmed ->
            val next = pending
            if (next != null && next.id !in rows && confirmed.size < 2) confirmed + next else confirmed
        }
    }
    val active get() = targets.firstOrNull()
    val count get() = (live?.let { it.size + if (awaiting(it)) 1 else 0 } ?: external.size) + if (local == null) 0 else 1
    val ambiguous get() = local == null && (live?.let { it.size > selected.size } ?: (external.size > 2))

    fun playback(rows: Map<Int, Int>?) {
        val previous = live
        val announced = pending
        pending = null
        if (rows == null) {
            // Do not resurrect an OPEN from a previous diagnostic snapshot.
            if (previous != null) external.keys.removeAll(previous.keys)
            live = null
            selected = emptyList()
            return
        }
        val valid = rows.filter { (id, uid) -> id > 0 && uid > 0 }
        val anchor = targets.firstOrNull { s ->
            s.id in valid && (s.uid == null || valid[s.id] == s.uid)
        }?.id ?: announced?.id?.takeIf { it in valid }
        external.keys.removeAll { id ->
            id !in valid || (previous?.containsKey(id) == true && previous[id] != valid[id])
        }
        live = valid
        selected = when {
            valid.size <= 1 -> valid.keys.toList()
            anchor == null -> emptyList()
            // A known, already playing session plus one newly started media
            // session is a handoff. Keep the first until playback actually stops.
            valid.size == 2 && previous != null && anchor in previous &&
                (previous.size == 1 || selected.size == 2 || announced?.id in valid) ->
                listOf(anchor, valid.keys.first { it != anchor })
            else -> {
                // With extra players only a unique same-UID successor is identifiable.
                val successor = valid.keys.singleOrNull { it != anchor && valid[it] == valid[anchor] }
                listOfNotNull(anchor, successor)
            }
        }
    }

    fun receive(id: Int, owner: String, opened: Boolean) {
        if (id <= 0 || owner.isBlank() || owner.length > 255 || owner.any { it.isWhitespace() || it.isISOControl() }) return
        if (external[id]?.owner?.let { it != owner } == true) return
        val known = external.remove(id)
        if (opened) {
            if (external.size >= 8) external.remove(external.keys.first())
            external[id] = Session(id, owner)
            if (live != null && id !in live.orEmpty()) pending = external[id]
        } else if (known != null) {
            if (pending?.id == id) pending = null
            live = live?.minus(id)
            selected = selected - id
        }
    }
    fun clear() {
        local = null
        playback(null)
        external.clear()
    }
}

enum class EffectPhase { OFF, WAITING, UNSUPPORTED, NO_CONTROL, FAILED, DISABLED, MISMATCH, CONFIRMED }
data class Capabilities(val eq: Boolean, val dynamics: Boolean, val bass: Boolean, val count: Int, val reverb: Boolean)
data class EqualizerState(
    val spatialVerified: Boolean = false, val spatialError: String? = null,
    val hall: HallState = HallState(),
    val spatialExcluded: Boolean = false, val hallExcluded: Boolean = false,
    val phase: EffectPhase = EffectPhase.OFF,
    val session: Session? = null, val sessions: Int = 0,
    val ambiguous: Boolean = false, val partial: Boolean = false, val verifiedSessions: Int = 0,
    val control: Boolean = false, val enabled: Boolean = false,
    val low: Int = 0, val high: Int = 0,
    val readback: Levels = Levels(), val error: String? = null,
    val preampDb: Float? = null, val preampError: String? = null,
    val rounded: Boolean = false, val limited: Boolean = false, val verifiedChannels: Int = 0,
    val requestedChannels: Int = 0, val speakerAttenuationMb: Int = 0
) {
    val waitingForLayout get() = !spatialVerified && requestedChannels > 0 && verifiedChannels > 0 && verifiedChannels != 2 &&
        requestedChannels != verifiedChannels && spatialError == null
    val mappedLayout get() = spatialVerified && verifiedChannels > 2 && requestedChannels in 2 until verifiedChannels
    val stereoPreview get() = spatialVerified && verifiedChannels == 2 && requestedChannels > 2
}

// Only for consecutive edits of one profile. Session, control, routing, retry and
// preview recovery events always use the full reconciliation path.
internal data class EffectChanges(val eq: Boolean, val room: Boolean) {
    companion object {
        fun between(old: Profile, next: Profile, before: StereoStage?, after: StereoStage?): EffectChanges {
            val eq = old.levels != next.levels || old.autoGain != next.autoGain ||
                (!next.autoGain && old.preampDb != next.preampDb) || before != after
            val wasOn = old.hallEnabled && old.wet > 0
            val on = next.hallEnabled && next.wet > 0
            val room = wasOn != on || on && (old.wet != next.wet || old.customRoom != next.customRoom ||
                before?.cm != after?.cm || before?.strength != after?.strength ||
                if (next.customRoom) old.room != next.room || before?.angle != after?.angle ||
                    old.distanceCm != next.distanceCm else old.venueId != next.venueId)
            return EffectChanges(eq, room)
        }
    }
}

fun Profile.gainFor(levels: Levels, applied: Levels = levels): Float {
    if (!autoGain) return preampDb.coerceIn(-24f, 6f)
    // A restored curve can match the hardware exactly but peak between the ten UI centers.
    val boost = maxOf(0, levels.byFrequency.values.maxOrNull() ?: 0,
        applied.byFrequency.values.maxOrNull() ?: 0)
    return if (boost == 0) 0f else (-boost / 100f - 1.5f).coerceAtLeast(-24f)
}

fun roundedByHardware(request: Levels, actual: Levels): Boolean =
    request != actual && request.byFrequency.keys == actual.byFrequency.keys &&
        request.byFrequency.all { (frequency, requested) ->
            val read = actual.byFrequency.getValue(frequency)
            read == requested || (read % 100 == 0 && kotlin.math.abs(requested - read) <= 50)
        }

// A successful PreEQ does not imply that a requested PostEQ and room were attached.
internal fun EqualizerState.needsRecovery(): Boolean = when (phase) {
    EffectPhase.FAILED, EffectPhase.MISMATCH -> true
    EffectPhase.CONFIRMED -> preampError != null || hall.status == HallStatus.FAILED ||
        (spatialError == "PostEQ" && verifiedChannels > 0)
    else -> false
}

data class BandPlan(val levels: Levels, val limited: Boolean)
fun planBands(centers: List<Int>, low: Int, high: Int, saved: Levels): BandPlan {
    require(centers.size in 1..128 && centers.distinct().size == centers.size && centers.all { it > 0 })
    require(low < high && low <= 0 && high >= 0)
    val values = centers.associateWith { (saved.byFrequency[it] ?: 0).coerceIn(low, high) }
    return BandPlan(Levels(values), saved.byFrequency.any { (f, v) -> values[f] != v })
}
