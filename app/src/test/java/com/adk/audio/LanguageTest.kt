package com.adk.audio

import com.adk.audio.data.*
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class LanguageTest {
    @Test fun defaultsAndExistingSelections() {
        assertEquals(Theme.SYSTEM, Settings().theme)
        assertEquals(Language.SYSTEM, Settings().language)
        assertEquals(Language.SYSTEM, Language.stored(null))
        assertEquals(Language.SYSTEM, Language.stored("invalid"))
        assertEquals(Language.KO, Language.stored("KO"))
        assertEquals(Language.EN, Language.stored("EN"))
        assertEquals(Language.ZH, Language.stored("ZH"))
        assertEquals("zh", Language.SYSTEM.resolve(listOf(java.util.Locale.SIMPLIFIED_CHINESE)).language)
    }

    @Test fun followPreferredSupportedLanguageAndKeepRegion() {
        val pt = Locale.forLanguageTag("pt-BR")
        val prefs = listOf(Locale.ITALY, pt, Locale.KOREA)
        assertEquals(pt, Language.SYSTEM.resolve(prefs))
        assertEquals(Locale.KOREAN, Language.SYSTEM.resolve(emptyList()))
        assertEquals(Locale.UK, Language.SYSTEM.resolve(listOf(Locale.UK)))
        Language.entries.filter { it != Language.SYSTEM }.forEach {
            assertEquals(it.tag, it.resolve(prefs).language)
        }
    }
}
