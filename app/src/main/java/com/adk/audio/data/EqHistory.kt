package com.adk.audio.data

/** History is private to one output and device setting. It never captures the
 * room, speaker trims, device binding, or another player's session. */
internal data class EqScope(val route: String, val profileId: String, val output: String?)

internal data class EqFrame(
    val levels: Levels, val autoGain: Boolean, val preampDb: Float, val tuning: EarphoneTuning?
) {
    constructor(p: Profile, tuning: EarphoneTuning?) : this(p.levels, p.autoGain, p.preampDb, tuning)

    fun apply(p: Profile) = p.copy(levels = levels, autoGain = autoGain, preampDb = preampDb)

    fun capture(name: String) = EqPreset.capture(name, apply(baseProfile), tuning)

    fun load(preset: EqPreset): EqFrame = if (preset.curveId == null)
        EqFrame(preset.levels, preset.autoGain, preset.preampDb, null)
    else copy(tuning = preset.tuning())
}

internal data class EqHistory(
    val scope: EqScope,
    val current: EqFrame,
    val saved: EqPreset? = null,
    val past: List<EqFrame> = emptyList(),
    val future: List<EqFrame> = emptyList()
) {
    val dirty get() = saved != null && current.capture(saved.name) != saved
    fun observe(key: EqScope, frame: EqFrame): EqHistory = when {
        key != scope -> EqHistory(key, frame)
        frame == current -> this
        else -> copy(current = frame, past = past.takeLast(49) + current, future = emptyList())
    }
    fun move(redo: Boolean): EqHistory? = if (redo)
        future.lastOrNull()?.let { copy(current = it, past = past + current, future = future.dropLast(1)) }
    else past.lastOrNull()?.let { copy(current = it, past = past.dropLast(1), future = future + current) }
}
