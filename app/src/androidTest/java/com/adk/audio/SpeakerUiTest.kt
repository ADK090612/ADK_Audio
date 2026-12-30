package com.adk.audio

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.platform.*
import com.adk.audio.ui.*
import com.adk.audio.ui.theme.ADKAudioTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SpeakerUiTest {
    @get:Rule val ui = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp

    @Test fun seatAndSpeakerDragsAreIndependent() {
        val room = RoomSpec(speakers=SpeakerSetup(Layout.S714,true))
        val movingSeat = mutableStateOf(true)
        var seat: Seat? = null
        var moved: Speaker? = null
        var distance = 0
        ui.setContent {
            ADKAudioTheme(true) {
                Box(Modifier.width(288.dp).testTag("map")) {
                    SpeakerMap(room,if (movingSeat.value) null else Speaker.FL,{},
                        if (movingSeat.value) ({ seat = it }) else null) { role,_,cm ->
                        moved = role
                        distance = cm
                    }
                }
            }
        }
        val map = ui.onNodeWithTag("map")
        map.performTouchInput {
            swipe(Offset(width*.50f,height*.605f),Offset(width*.65f,height*.76f),300L)
        }
        ui.runOnIdle {
            assertTrue(checkNotNull(seat).x > 60 && checkNotNull(seat).y > 72)
            assertNull(moved)
            movingSeat.value = false
        }
        val stored = seat
        map.performTouchInput {
            swipe(Offset(width*.38f,height*.43f),Offset(width*.21f,height*.30f),300L)
        }
        ui.runOnIdle {
            assertEquals(Speaker.FL,moved)
            assertTrue(distance > 185)
            assertEquals(stored,seat)
        }
    }

    @Test fun editTemporaryRoomWithoutSelectingIt() {
        val vm = AudioViewModel(app)
        val repository = vm.runtime.repository
        val dao = repository.profiles
        val original = runBlocking { repository.all.first() }
        val settings = runBlocking { repository.settings.first() }
        val draft = Profile(name = "USB layout",spatial=true,customRoom=true)
        val context = app.localized(Language.KO)
        fun label(res: Int) = context.getString(res)
        fun tap(text: String,partial: Boolean = false) {
            val matcher = hasText(text,substring=partial) and hasClickAction()
            ui.waitUntil(5000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
            ui.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
            ui.waitForIdle()
        }
        fun edited(condition: (RoomSpec) -> Boolean) {
            ui.waitUntil(5000) { vm.runtime.profiles.value.find { it.id == draft.id }?.room?.let(condition) == true }
            ui.waitForIdle()
        }
        fun set(id: Int,x: Float) {
            ui.onNodeWithContentDescription(label(id)).performSemanticsAction(SemanticsActions.SetProgress) { it(x) }
        }
        runBlocking { dao.insert(listOf(draft)) }
        try {
            ui.setContent {
                val all by vm.runtime.profiles.collectAsState()
                val profile = all.firstOrNull { it.id == draft.id } ?: draft
                val state = EqualizerState()
                val lights = remember { Lights(false,false,mutableStateOf(Light())) {} }
                val screen = Screen(vm,settings,state,Routes(),all,profile,state,lights,{},{})
                CompositionLocalProvider(LocalContext provides context,LocalConfiguration provides context.resources.configuration) {
                    ADKAudioTheme(true) {
                        Surface {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                                SpatialPage(screen,false)
                            }
                        }
                    }
                }
            }
            edited { it == draft.room }
            tap(label(R.string.speakers_tab))
            tap("▾",true)
            tap("7.1.4  ·",true)
            edited { it.speakers.enabled && it.speakers.layout == Layout.S714 }
            tap("TBR")
            set(R.string.speaker_level,6f)
            edited { it.speakers.at(Speaker.TBR).trim == 60 }
            set(R.string.speaker_height,55f)
            edited { it.speakers.at(Speaker.TBR).elevation == 55 }
            tap(label(R.string.room_tab))
            tap(label(R.string.seat_fine),true)
            set(R.string.seat_x,28f)
            edited { it.seat.x == 28 }
            set(R.string.seat_y,77f)
            edited { it.seat.y == 77 }
            tap(label(R.string.speakers_tab))
            tap("TBR")
            ui.onNodeWithText(context.getString(R.string.db,6f)).assertExists()
            val stored = checkNotNull(runBlocking { dao.find(draft.id) })
            assertEquals(Seat(28,77),stored.room.seat)
            assertEquals(Layout.S714,stored.room.speakers.layout)
            assertEquals(60,stored.room.speakers.at(Speaker.TBR).trim)
            assertEquals(55,stored.room.speakers.at(Speaker.TBR).elevation)
            assertEquals(stored.room,ProfileJson.decode(ProfileJson.encode(listOf(stored))).single().room)
            assertNotEquals(draft.id,vm.runtime.selected.value.id)
            Log.i("ADK-usb","UI 7.1.4, TBR +6 dB, elevation, seat and backup verified")
        } finally {
            runBlocking { dao.delete(draft.id) }
            assertEquals(original,runBlocking { repository.all.first() })
            assertEquals(settings,runBlocking { repository.settings.first() })
        }
    }
}
