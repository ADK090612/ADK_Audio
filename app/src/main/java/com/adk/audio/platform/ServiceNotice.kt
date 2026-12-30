package com.adk.audio.platform

import com.adk.audio.data.Settings
import java.util.Locale

/** EQ edits, playback changes and profiles must never repost the service notice. */
internal data class ServiceNotice(val keepRunning: Boolean, val localeTag: String)

internal fun serviceNotice(settings: Settings, systemLanguages: String): ServiceNotice {
    val locales = systemLanguages.split(',').filter { it.isNotBlank() }.map(Locale::forLanguageTag)
    return ServiceNotice(settings.keepRunning, settings.language.resolve(locales).toLanguageTag())
}
