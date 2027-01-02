package com.adk.audio.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

enum class RenderHint {
    SYSTEM, SBC, AAC, APTX, APTX_HD, LDAC, SSC, LHDC, LC3
}
enum class Theme { SYSTEM, DARK, LIGHT }
enum class Language(val tag: String, val nativeLabel: String) {
    SYSTEM("", ""), KO("ko", "한국어"), EN("en", "English"), JA("ja", "日本語"),
    ES("es", "Español"), FR("fr", "Français"), DE("de", "Deutsch"), PT("pt", "Português"),
    ZH("zh", "中文（简体）");

    fun resolve(preferred: List<java.util.Locale>): java.util.Locale {
        if (this != SYSTEM) return java.util.Locale.forLanguageTag(tag)
        // Preserve the system region for numeric formats, including pt-BR / pt-PT.
        return preferred.firstOrNull { locale -> entries.any { it != SYSTEM && it.tag == locale.language } }
            ?: java.util.Locale.KOREAN
    }

    companion object {
        fun stored(value: String?) = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

data class Settings(
    val enabled: Boolean = false,
    val background: Boolean = true,
    val boot: Boolean = true,
    val automatic: Boolean = true,
    val visualizerAsked: Boolean = false,
    val visualize: Boolean = true,
    val theme: Theme = Theme.SYSTEM,
    val language: Language = Language.SYSTEM,
    val defaultId: String = BASE,
    val selectedId: String = BASE,
    // null follows all apps, an explicit empty set bypasses this effect.
    val hallApps: Set<String>? = null,
    val spatialApps: Set<String>? = null,
    val earphones: Map<String, EarphoneTuning> = emptyMap()
) {
    val keepRunning get() = enabled && background
    val restoreOnBoot get() = keepRunning && boot
}

const val BASE = "base"
const val MAX_PROFILES = 100

// Keys are center frequencies in milliHz, values are millibels, as reported by Equalizer.
data class Levels(val byFrequency: Map<Int, Int> = emptyMap()) {
    fun with(frequency: Int, value: Int) = Levels(byFrequency + (frequency to value))
}

@Entity(tableName = "profiles")
data class Profile(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val deviceName: String = "",
    val deviceType: Int = 0,
    val deviceKey: String? = null,
    val automatic: Boolean = false,
    val favorite: Boolean = false,
    val codec: RenderHint = RenderHint.SYSTEM,
    val spatial: Boolean = false,
    val azimuth: Int = 0,
    val distanceCm: Int = 150,
    val amount: Int = 60,
    val venueId: String = Venue.VIENNA.key,
    val customRoom: Boolean = false,
    val room: RoomSpec = RoomSpec(),
    val hallEnabled: Boolean = false,
    val wet: Int = 35,
    val preampDb: Float = 0f,
    val autoGain: Boolean = false,
    val levels: Levels = Levels(),
    val earphoneId: String? = null
)

val baseProfile = Profile(id = BASE)

fun selectProfile(
    profiles: List<Profile>, settings: Settings, routeKey: String?, manualId: String?
): Profile {
    val fallback = profiles.find { it.id == settings.defaultId } ?: profiles.find { it.id == BASE } ?: baseProfile
    if (!settings.automatic) return profiles.find { it.id == settings.selectedId } ?: fallback
    profiles.find { it.id == manualId }?.let { return it }
    if (routeKey == null) return fallback
    return profiles.singleOrNull { it.automatic && it.deviceKey == routeKey } ?: fallback
}
