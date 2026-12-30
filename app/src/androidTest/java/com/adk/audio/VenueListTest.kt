package com.adk.audio

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.Language
import com.adk.audio.data.Venue
import com.adk.audio.ui.VenueList
import com.adk.audio.ui.theme.ADKAudioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VenueListTest {
    @get:Rule val compose = createComposeRule()

    @Test fun marksAndSelectionInBothThemes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ko = context.localized(Language.KO)
        val en = context.localized(Language.EN)
        val selected = mutableStateOf(Venue.VIENNA)
        val dark = mutableStateOf(true)
        val names = listOf(R.string.vienna, R.string.boston, R.string.amsterdam,
            R.string.scala, R.string.met, R.string.wembley)
        compose.setContent {
            val language = if (dark.value) ko else en
            CompositionLocalProvider(LocalContext provides language, LocalConfiguration provides language.resources.configuration) {
                ADKAudioTheme(dark.value) {
                    val colors = MaterialTheme.colorScheme
                    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                        Box(Modifier.testTag("venue-list").width(360.dp)
                            .background(colors.background).padding(16.dp)) {
                            VenueList(selected.value) { selected.value = it }
                        }
                    }
                }
            }
        }
        for (night in listOf(true, false)) {
            compose.runOnIdle { dark.value = night }
            val language = if (night) ko else en
            for (venue in Venue.entries) {
                val item = compose.onNodeWithText(language.getString(names[venue.ordinal]))
                item.assertIsDisplayed().performClick()
                item.assertIsSelected()
                compose.runOnIdle { assertEquals(venue, selected.value) }
            }
            compose.runOnIdle { selected.value = Venue.AMSTERDAM }
            compose.waitForIdle()
            // The Material press ripple also uses the device render clock.
            android.os.SystemClock.sleep(600)
            val bitmap = compose.onNodeWithTag("venue-list").captureToImage().asAndroidBitmap()
            context.openFileOutput(if (night) "venues-ko.png" else "venues-en.png", 0).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
