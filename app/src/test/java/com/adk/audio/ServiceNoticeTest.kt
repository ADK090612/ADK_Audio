package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.serviceNotice
import org.junit.Assert.*
import org.junit.Test

class ServiceNoticeTest {
    @Test fun savedLanguageReplacesTheInitialSystemFallback() {
        val pending = serviceNotice(Settings(), "en-US")
        val loaded = serviceNotice(Settings(enabled = true, language = Language.JA), "en-US")
        assertEquals("en-US", pending.localeTag)
        assertEquals("ja", loaded.localeTag)
        assertTrue(loaded.keepRunning)
    }

    @Test fun systemLocaleChangesOnlyAffectSystemLanguage() {
        val system = Settings(enabled = true)
        assertNotEquals(serviceNotice(system, "en-US"), serviceNotice(system, "pt-BR"))
        assertEquals("pt-BR", serviceNotice(system, "it-IT,pt-BR").localeTag)
        val fixed = system.copy(language = Language.KO)
        assertEquals(serviceNotice(fixed, "en-US"), serviceNotice(fixed, "ja-JP"))
    }

    @Test fun eqAndAppearanceChangesNeverRepostTheNoticeButStoppingStillWorks() {
        val prefs = Settings(enabled = true)
        val first = serviceNotice(prefs, "ko-KR")
        assertEquals(first, serviceNotice(prefs.copy(theme = Theme.LIGHT, selectedId = "other",
            automatic = false, visualize = false, boot = false), "ko-KR"))
        assertFalse(serviceNotice(prefs.copy(background = false), "ko-KR").keepRunning)
        assertFalse(serviceNotice(prefs.copy(enabled = false), "ko-KR").keepRunning)
    }
}
