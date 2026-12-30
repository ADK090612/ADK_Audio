package com.adk.audio.data

import com.adk.audio.platform.GraphicBands
import java.util.Locale

internal enum class Anc { UNSPECIFIED, ON, OFF, AMBIENT }
internal data class EarphoneCurve(val model: String, val brand: String, val label: String,
    val anc: Anc, val credit: String, val bandMb: List<Int>) {
    val id = "$model/${anc.name}"
    val name = "$brand $label"
    val target get() = "OPRA EQ"
    init { require(bandMb.size == 9) }

    // Use broad octave means. Above 8 kHz neither fit nor coupler peaks are reliable.
    val correction by lazy {
        val bands = GraphicBands.centers
        Levels(bands.indices.associate { i ->
            bands[i] to when (i) {
                9 -> 0
                8 -> bandMb[i].coerceIn(-300, 300)
                else -> bandMb[i].coerceIn(-900, 600)
            }
        })
    }
}

internal object EarphoneCatalog {
    val curves = opraEarphones.sortedWith(compareBy({ it.brand }, { it.label }, { it.anc.ordinal }))
    private val index = curves.associateBy { it.id }.also { check(it.size == curves.size) }
    fun find(id: String) = index[id]

    // These conditions have no commercially reusable replacement in the pinned
    // dataset. Keep saved absolute bands as manual EQ; never substitute a mode.
    val retiredModels = mapOf(
        "galaxy-buds3-pro/ON" to "Samsung Galaxy Buds3 Pro",
        "galaxy-buds3-pro/OFF" to "Samsung Galaxy Buds3 Pro",
        "galaxy-buds4-pro/ON" to "Samsung Galaxy Buds4 Pro",
        "liberty-4-pro/ON" to "Soundcore Liberty 4 Pro"
    )

    private fun normalize(text: String) = text.lowercase(Locale.ROOT).replace("+", "plus")
        .filter { it.isLetterOrDigit() }

    // Output aliases are suggestions only. Never silently choose a generation or an ANC mode.
    fun suggest(name: String): String? {
        val n = normalize(name.removePrefix("LE_"))
        if (n.isBlank()) return null
        return curves.filter { normalize(it.name) == n || normalize(it.label) == n }
            .map { it.model }.distinct().singleOrNull()
    }
}

// Per-output, per-user state. Portable manual profiles never contain a device correction.
data class EarphoneTuning(val curveId: String, val edits: Levels = Levels()) {
    internal val curve get() = EarphoneCatalog.find(curveId)
    fun applyTo(profile: Profile): Profile {
        val base = curve?.correction ?: return profile
        return profile.copy(levels = if (edits.byFrequency.isEmpty()) base
            else Levels(base.byFrequency + edits.byFrequency), autoGain = true, preampDb = 0f)
    }

    fun adjust(frequency: Int, mb: Int): EarphoneTuning {
        require(frequency in GraphicBands.centers && mb in GraphicBands.MIN..GraphicBands.MAX)
        return copy(edits = if (curve?.correction?.byFrequency?.get(frequency) == mb)
            Levels(edits.byFrequency - frequency) else edits.with(frequency, mb))
    }

    internal fun encode(key: String) = listOf(key, curveId, edits.byFrequency.entries.joinToString(",") {
        "${it.key}=${it.value}"
    }).joinToString("|")

    companion object {
        private val keyPattern = Regex("(?:name:)?[0-9a-f]{64}")
        internal fun decode(row: String): Pair<String, EarphoneTuning>? = runCatching {
            require(row.length < 400)
            val parts = row.split('|')
            require(parts.size == 3 && keyPattern.matches(parts[0]) && EarphoneCatalog.find(parts[1]) != null)
            var tuning = EarphoneTuning(parts[1])
            if (parts[2].isNotEmpty()) for (part in parts[2].split(',')) {
                val pair = part.split('=')
                require(pair.size == 2)
                tuning = tuning.adjust(pair[0].toInt(), pair[1].toInt())
            }
            parts[0] to tuning
        }.getOrNull()
    }
}
