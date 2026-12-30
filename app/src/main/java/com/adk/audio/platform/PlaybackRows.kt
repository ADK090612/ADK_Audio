package com.adk.audio.platform

/** Keep only unambiguous, live media sessions from this Android user's playback rows.
 * Never parse event-history messages, notifications, calls, accessibility or navigation audio. */
internal object PlaybackRows {
    private val player = Regex("""^\s*AudioPlaybackConfiguration\s+piid:\d+\s""")
    private val uid = Regex("""\bu/pid:(\d+)/\d+\s""")
    private val id = Regex("""\bsessionId:(\d+)\b""")
    private val usage = Regex("""\busage=USAGE_MEDIA\b""")
    private val state = Regex("""\bstate:started\b""")

    fun active(lines: Sequence<String>, self: Int): Map<Int, Int>? {
        val result = linkedMapOf<Int, Int>()
        val conflicts = mutableSetOf<Int>()
        var parsed = false
        for (line in lines) {
            if (line.startsWith("Permission Denial") || line.contains("DUMP TIMEOUT")) return null
            if (!player.containsMatchIn(line)) continue
            val owner = uid.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val session = id.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if ("state:" !in line || "usage=USAGE_" !in line) continue
            parsed = true
            if (session <= 0 || owner == self || owner / 100000 != self / 100000) continue
            if (owner % 100000 !in 10000..19999) continue
            if (!usage.containsMatchIn(line) || !state.containsMatchIn(line) || "SoundPool" in line) continue
            if (result.put(session, owner)?.let { it != owner } == true) conflicts.add(session)
        }
        conflicts.forEach(result::remove)
        return result.takeIf { parsed }
    }
}
