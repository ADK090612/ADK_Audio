package com.adk.audio

import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/** Does not switch audio outputs, request permissions, play a tone or edit user profiles. */
class UsbRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp
    private fun note(text: String) { Log.i("ADK-usb", text) }

    @Test fun saveCopyRenameDelete() {
        val runtime = app.runtime
        val dao = runtime.repository.profiles
        val token = "USB-" + UUID.randomUUID().toString().take(10)
        val copied = "$token-copy"
        val renamed = "$token-renamed"
        val saved = runBlocking { dao.savedEq() }
        assumeFalse(saved.size > MAX_PROFILES - 2)
        val locale = app.localized(runBlocking { runtime.settings.filterNotNull().first() }.language)
        fun text(id: Int) = locale.getString(id)
        fun tap(label: String, partial: Boolean = false) {
            compose.waitForIdle()
            val button = hasText(label, substring = partial) and hasClickAction()
            val matcher = if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) button
                else button and hasAnyAncestor(isDialog())
            compose.waitUntil(8000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
            compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        fun input(content: String) {
            compose.waitUntil(5000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
            val field = compose.onNode(hasSetTextAction())
            field.performTextReplacement(content)
            compose.waitForIdle()
        }
        fun find(name: String) = runBlocking { dao.savedEq().find { it.name == name } }
        try {
            note("UI save")
            tap(text(R.string.save_as))
            input(token)
            tap(text(R.string.save))
            compose.waitUntil(5000) { find(token) != null }
            compose.waitUntil(5000) { compose.onAllNodesWithText(token).fetchSemanticsNodes().size == 1 }
            tap(text(R.string.eq_mine), true)
            compose.onNodeWithText(text(R.string.harman_auto)).assertExists()
            tap(text(R.string.harman_auto))
            compose.onNode(hasSetTextAction()).assertExists()
            tap(text(R.string.cancel))
            compose.onNodeWithText(text(R.string.eq_factory)).assertExists()
            compose.onNodeWithText(text(R.string.flat)).assertExists()
            tap(token)
            note("UI adapt")
            tap(text(R.string.eq_adapt))
            input("WH1000XM5")
            tap("Sony WH-1000XM5")
            tap(text(R.string.eq_next))
            input(copied)
            tap(text(R.string.save))
            compose.waitUntil(5000) { find(copied) != null }
            val target = checkNotNull(EarphoneCatalog.find("oe-wh-1000xm5/UNSPECIFIED"))
            assertEquals(checkNotNull(find(token)).adapt(copied, target).first, find(copied))
            note("UI rename")
            tap(copied)
            tap(text(R.string.rename))
            input(renamed)
            tap(text(R.string.save))
            compose.waitUntil(5000) { find(renamed) != null }
            for (name in listOf(renamed, token)) {
                tap(name)
                tap(text(R.string.delete))
                tap(text(R.string.delete))
                compose.waitUntil(5000) { find(name) == null }
            }
            assertEquals(saved, runBlocking { dao.savedEq() })
            note("UI saved, adapted to OE, renamed and deleted; original library preserved")
        } finally {
            runBlocking {
                for (name in listOf(token,copied,renamed)) if (saved.none { it.name == name }) dao.deleteEq(name)
            }
        }
    }

    @Test fun nameConflictOffersThreeSafePaths() {
        val rt = app.runtime
        val dao = rt.repository.profiles
        val labels = app.localized(runBlocking { rt.settings.filterNotNull().first() }.language)
        val old = runBlocking { dao.savedEq() }
        assumeFalse(old.size > MAX_PROFILES - 2)
        val token = "USB-" + UUID.randomUUID().toString().take(9)
        val entered = token.lowercase()
        val second = entered + " (2)"
        val seed = EqPreset.capture(token, baseProfile.copy(preampDb = -13.7f), null)
        fun item(name: String) = runBlocking { dao.savedEq().find { it.name == name } }
        fun tap(label: String) {
            compose.waitForIdle()
            val button = hasText(label) and hasClickAction() and isEnabled()
            val target = if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) button
                else button and hasAnyAncestor(isDialog())
            compose.waitUntil(5000) { compose.onAllNodes(target).fetchSemanticsNodes().size == 1 }
            compose.onNode(target).performSemanticsAction(SemanticsActions.OnClick)
        }
        fun conflict() {
            tap(labels.getString(R.string.save_as))
            compose.onNode(hasSetTextAction()).performTextReplacement("  " + entered + "  ")
            tap(labels.getString(R.string.save))
            compose.onNodeWithText(labels.getString(R.string.eq_duplicate)).assertExists()
        }
        assumeFalse(old.any { it.name.equals(token, true) || it.name.equals(second, true) })
        try {
            runBlocking { dao.saveEq(seed) }
            conflict()
            tap(labels.getString(R.string.eq_edit_name))
            compose.onNode(hasSetTextAction()).assertTextContains(entered,substring = true)
            assertEquals(seed,item(token))
            tap(labels.getString(R.string.save))
            tap(labels.getString(R.string.eq_save_numbered, second))
            compose.waitUntil(5000) { item(second) != null }
            assertEquals(seed,item(token))
            val savedCopy = checkNotNull(item(second))
            conflict()
            tap(labels.getString(R.string.eq_replace))
            compose.waitUntil(5000) { item(token) == savedCopy.copy(name=token) }
            assertEquals(savedCopy,item(second))
            assertEquals(old.size + 2,runBlocking { dao.savedEq().size })
            note("Duplicate name: edit, numbered copy, confirmed overwrite and case preservation verified")
        } finally {
            runBlocking {
                dao.deleteEq(second)
                dao.deleteEq(token)
                assertEquals(old,dao.savedEq())
            }
        }
    }

    /** Only the test document is saved. No playback or route change. */
    @Test fun undoRedoAndSave() {
        val rt = app.runtime
        val dao = rt.repository.profiles
        val prefs = runBlocking { rt.settings.filterNotNull().first() }
        val labels = app.localized(prefs.language)
        val manager = checkNotNull(app.getSystemService(AudioManager::class.java))
        compose.waitForIdle()
        val before = rt.selected.value
        val original = runBlocking { dao.savedEq() }
        val token = "USB-editor-" + UUID.randomUUID().toString().take(8)
        assumeFalse(manager.isMusicActive || original.size >= MAX_PROFILES || original.any { it.name == token })
        assumeFalse(rt.audio.routes.value.earphoneKey?.let { prefs.earphones[it] } != null)
        assumeFalse(runBlocking { dao.find(before.id) } != before)
        val flat = Levels(GraphicBands.centers.associateWith { 0 })
        assumeFalse(GraphicBands.plan(before.levels).levels == flat)
        fun click(id: Int, icon: Boolean = false) {
            compose.waitForIdle()
            val label = labels.getString(id)
            val target = if (icon) hasContentDescription(label) else hasText(label)
            val dialog = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
            val filter = target and hasClickAction() and isEnabled()
            val match = if (dialog) filter and hasAnyAncestor(isDialog()) else filter
            compose.waitUntil(5000) { compose.onAllNodes(match).fetchSemanticsNodes().size == 1 }
            compose.onNode(match).performSemanticsAction(SemanticsActions.OnClick)
        }
        fun document() = runBlocking { dao.savedEq().find { it.name == token } }
        try {
            click(R.string.save_as)
            compose.onNode(hasSetTextAction()).performTextReplacement(token)
            click(R.string.save)
            compose.waitUntil(5000) { document() != null }
            val first = checkNotNull(document())
            click(R.string.eq_mine)
            click(R.string.flat)
            compose.waitUntil(5000) { rt.selected.value.levels == flat }
            compose.onNodeWithText(labels.getString(R.string.eq_modified)).assertExists()
            assertEquals(first,document())
            click(R.string.undo,true)
            compose.waitUntil(5000) { rt.selected.value == before }
            click(R.string.redo,true)
            compose.waitUntil(5000) { rt.selected.value.levels == flat }
            click(R.string.save)
            compose.waitUntil(5000) { document()?.levels == flat }
            click(R.string.undo,true)
            compose.waitUntil(5000) { rt.selected.value == before }
            assertEquals(flat,document()?.levels)
            note("Save As, preset, undo, redo, Save and undo after saving verified")
        } finally {
            runBlocking {
                dao.deleteEq(token)
                dao.modify(before.id) { if (it.levels == flat) it.copy(levels = before.levels) else it }
                assertEquals(before,dao.find(before.id))
                assertEquals(original,dao.savedEq())
            }
        }
    }

    /** Two real silent Android tracks. The distinct owner identities are simulated. */
    @Test fun overlappingSilentSessions() {
        val manager = checkNotNull(app.getSystemService(AudioManager::class.java))
        assumeFalse(manager.isMusicActive)
        val thread = android.os.HandlerThread("ADK test control").apply { start() }
        val dispatcher = android.os.Handler(thread.looper).asCoroutineDispatcher()
        try {
            runBlocking(dispatcher) {
                class PairOfEffects {
                    val eq = SystemEffects {}
                    val hall = HallEffect {}
                    val policy = AppEffects { if (it == 10011) listOf("first") else listOf("next") }
                }
                var creations = 0
                val chains = SessionEngines({ creations++; PairOfEffects() }, { it.hall.release(); it.eq.release() })
                val tracks = mutableListOf<AudioTrack>()
                fun stream(): Int {
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(96000).build()
                    tracks.add(track)
                    assertEquals(48000, track.write(ShortArray(48000),0,48000))
                    assertEquals(AudioTrack.SUCCESS,track.setLoopPoints(0,24000,-1))
                    assertEquals(AudioTrack.SUCCESS,track.setVolume(0f))
                    track.play()
                    return track.audioSessionId
                }
                val p = Profile(spatial=true, hallEnabled=true, autoGain=true,
                    levels=Levels(mapOf(GraphicBands.centers.first() to 210)))
                val book = SessionBook()
                fun checkActive(rows: Map<Int,Int>, prefs: Settings) {
                    book.playback(rows)
                    val targets = book.targets
                    assertEquals(rows.size,targets.size)
                    chains.reconcile(targets) { index, chain ->
                        val target = targets[index]
                        val scoped = chain.policy.filter(p,target,prefs)
                        val stage = StereoStage.from(scoped)
                        val eq = chain.eq.reconcile(true,book,null,scoped,true,false,target,stage)
                        val hall = chain.hall.reconcile(true,target,null,scoped,true,stage)
                        assertEquals(EffectPhase.CONFIRMED,eq.phase)
                        assertEquals(GraphicBands.plan(p.levels).levels,eq.readback)
                        assertEquals(scoped.spatial,eq.spatialVerified)
                        assertEquals(if (scoped.hallEnabled) HallStatus.CONFIRMED else HallStatus.OFF,hall.status)
                        assertEquals(-3.6f,checkNotNull(eq.preampDb),.01f)
                    }
                }
                try {
                    val first = stream()
                    val prefs = Settings(hallApps=setOf("first"),spatialApps=setOf("next"))
                    checkActive(mapOf(first to 10011),prefs)
                    val next = stream()
                    assertNotEquals(first,next)
                    checkActive(mapOf(first to 10011,next to 10022),prefs)
                    tracks.first().stop()
                    checkActive(mapOf(next to 10022),prefs)
                    checkActive(mapOf(next to 10022),prefs.copy(hallApps=null,spatialApps=emptySet()))
                    assertEquals(2,creations)
                    note("2 silent sessions, 2 inserts, retained on promotion, independent room and spatial verified")
                } finally {
                    chains.clear()
                    tracks.forEach { it.release() }
                }
            }
        } finally { thread.quitSafely() }
    }

    /** Read-only check of an already running player. No playback or volume commands. */
    @Test fun alreadyPlayingMedia() = runBlocking {
        val rt = app.runtime
        val manager = app.getSystemService(AudioManager::class.java)!!
        val settings = withTimeout(5000) { rt.settings.filterNotNull().first() }
        assumeFalse(!settings.enabled || !manager.isMusicActive || !SessionSource.available(app))
        val eq = withTimeout(8500) { rt.audio.state.first {
            it.phase == EffectPhase.CONFIRMED && it.session?.local == false && it.verifiedChannels >= 2 &&
                it.hall.status != HallStatus.FAILED && it.spatialError == null
        } }
        val route = rt.audio.routes.value
        val target = route.tunedProfile(rt.selected.value,settings.earphones)
        assertTrue(checkNotNull(eq.session).id > 0)
        assertTrue(eq.enabled && eq.control)
        assertEquals(GraphicBands.plan(target.levels).levels,eq.readback)
        if (target.spatial && target.amount > 0) {
            if (StereoStage.from(target)?.supports(eq.verifiedChannels) == true) assertTrue(eq.spatialVerified)
            else {
                assertFalse(eq.spatialVerified)
                assertTrue(eq.waitingForLayout)
            }
        }
        if (target.hallEnabled && target.wet > 0) assertEquals(HallStatus.CONFIRMED,eq.hall.status)
        note("External media confirmed: bands=" + eq.readback.byFrequency.size +
            " channels=" + eq.verifiedChannels + " stage=" + eq.spatialVerified +
            " room=" + eq.hall.status + " route=" + route.single?.type +
            " unique=" + (route.key != null) + " ports=" + route.connected.map { it.type })
    }

    // Explicit device-lab opt-in only. Never persist this temporary speaker layout.
    @Test fun checkLive714AndRestore() = runBlocking {
        assumeFalse(InstrumentationRegistry.getArguments().getString("allowTemporary714") != "true")
        val rt = app.runtime
        val settings = withTimeout(5500) { rt.settings.filterNotNull().first() }
        val audio = rt.audio
        assumeFalse(!settings.enabled || !SessionSource.available(app))
        withTimeout(7000) { audio.state.first {
            it.phase == EffectPhase.CONFIRMED && it.verifiedChannels == 12 && it.session?.local == false
        } }
        delay(1900) // allow the S24 to recover its previously owned reverb instance
        val before = audio.state.value
        check(before.verifiedChannels == 12 && before.phase == EffectPhase.CONFIRMED)
        note("Baseline request=" + before.requestedChannels + " spatial=" + before.spatialVerified +
            " room=" + before.hall.status + " error=" + before.spatialError)
        val original = rt.selected.value
        val saved = rt.repository.all.first()
        val eqs = rt.repository.profiles.savedEq()
        val route = audio.routes.value
        val candidate = original.copy(customRoom=true,spatial=true,amount=60,
            room=original.room.copy(speakers=SpeakerSetup(Layout.S714,true)))
        check(before.session?.id != null && original.room.speakers != candidate.room.speakers)
        val manual = ManualChoice(original.id,route.selectionIdentity)
        try {
            audio.configure(true,candidate,settings.earphones)
            val after = withTimeoutOrNull(5000) { audio.state.first {
                it.session == before.session && it.requestedChannels == 12 && it.verifiedChannels == 12 &&
                    it.spatialVerified && !it.stereoPreview && it.spatialError == null
            } } ?: audio.state.value
            note("7.1.4 test channels=" + after.verifiedChannels + " postEQ=" + after.spatialVerified +
                " status=" + after.phase + " stageError=" + after.spatialError + " room=" + after.hall.status)
            assertTrue(after.spatialVerified && after.requestedChannels == 12 && after.verifiedChannels == 12)
            assertEquals(before.session,after.session)
            assertEquals(before.readback,after.readback)
            assertEquals(before.preampDb,after.preampDb)
            assertTrue(after.enabled && after.control)
        } finally {
            audio.configure(settings.enabled,RouteProfiles(saved,settings,manual))
            val restored = withTimeout(6000) { audio.state.onEach { e ->
                note("Restoring request=" + e.requestedChannels + " spatial=" + e.spatialVerified +
                    " room=" + e.hall.status + " status=" + e.phase + " error=" + e.spatialError +
                    " sameEQ=" + (e.readback == before.readback))
            }.first {
                it.requestedChannels == before.requestedChannels && it.spatialVerified == before.spatialVerified &&
                    it.phase == EffectPhase.CONFIRMED && it.readback == before.readback &&
                    it.hall.status == before.hall.status
            } }
            assertEquals(before.preampDb,restored.preampDb)
            assertEquals(saved,rt.repository.all.first())
            assertEquals(eqs,rt.repository.profiles.savedEq())
            assertEquals(before.hall,restored.hall)
            assertEquals(before.speakerAttenuationMb,restored.speakerAttenuationMb)
            note("Restored original stage, preamp, EQ and room. Database unchanged.")
        }
    }

    /** A real output stream containing only zeroes. No audio focus, forced route or volume change. */
    @Test fun silentLayoutsAndRestore() = runBlocking {
        val manager = checkNotNull(app.getSystemService(AudioManager::class.java))
        assumeFalse(manager.isMusicActive || Build.VERSION.SDK_INT < 32)
        val rt = app.runtime
        val audio = rt.audio
        val settings = withTimeout(5000) { rt.settings.filterNotNull().first() }
        val saved = rt.repository.all.first()
        val route = audio.routes.value
        val restore = RouteProfiles(saved,settings,ManualChoice(rt.selected.value.id,route.selectionIdentity))
        val base = Profile(spatial=true,hallEnabled=true,wet=35,amount=65,autoGain=true,
            levels=Levels(mapOf(GraphicBands.centers.first() to 120)))
        val stereo = AudioFormat.CHANNEL_OUT_STEREO
        val center = AudioFormat.CHANNEL_OUT_FRONT_CENTER
        val sub = AudioFormat.CHANNEL_OUT_LOW_FREQUENCY
        val formats = listOf(
            AudioFormat.CHANNEL_OUT_7POINT1POINT4 to Layout.S714,
            AudioFormat.CHANNEL_OUT_5POINT1 to Layout.S51,
            (stereo or sub) to Layout.S21,
            stereo to Layout.S20,
            (stereo or center) to Layout.S30,
            (stereo or center or sub) to Layout.S31,
            AudioFormat.CHANNEL_OUT_QUAD to Layout.S40,
            (AudioFormat.CHANNEL_OUT_5POINT1 and sub.inv()) to Layout.S50,
            AudioFormat.CHANNEL_OUT_7POINT1_SURROUND to Layout.S71,
            AudioFormat.CHANNEL_OUT_5POINT1POINT2 to Layout.S512,
            AudioFormat.CHANNEL_OUT_5POINT1POINT4 to Layout.S514,
            AudioFormat.CHANNEL_OUT_7POINT1POINT2 to Layout.S712)
        for ((mask,layout) in formats) {
            // AudioService can report our previous silent stream for a short time after release.
            withTimeoutOrNull(2200) { while (manager.isMusicActive) delay(80) }
            assumeFalse(manager.isMusicActive)
            check(Integer.bitCount(mask) == layout.size)
            val n = layout.size
            val count = 24000*n
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(count*2).build()
            try {
                assertEquals(count,track.write(ShortArray(count),0,count))
                assertEquals(AudioTrack.SUCCESS,track.setLoopPoints(0,24000,-1))
                assertEquals(AudioTrack.SUCCESS,track.setVolume(0f))
                track.play()
                check(track.channelCount == n)
                audio.player(track)
                audio.configure(true,base)
                val engine = withTimeout(4000) { audio.state.first {
                    it.session?.id == track.audioSessionId && it.phase == EffectPhase.CONFIRMED && it.verifiedChannels > 0
                } }.verifiedChannels
                note("Input " + layout.label + " track=" + track.channelCount + " engine=" + engine)
                // The phone can expose a stereo downmix or the 12-slot spatializer bus.
                check(engine == n || engine == 2 || engine == 12)
                suspend fun apply(p: Profile): EqualizerState {
                    val stage = checkNotNull(StereoStage.from(p))
                    val supports = stage.supports(engine)
                    val plan = if (p.customRoom) p.room.predict(RoomSource.from(p)).plan
                        else checkNotNull(Venue.find(p.venueId)).plan
                    val send = plan.sendMb(p.wet,if (supports) stage.distanceRatio else 1.0)
                    audio.configure(true,p)
                    val state = withTimeoutOrNull(5000) { audio.state.first {
                        it.session?.id == track.audioSessionId && it.phase == EffectPhase.CONFIRMED &&
                            it.requestedChannels == stage.requestedChannels && it.verifiedChannels == engine &&
                            it.spatialVerified == supports && it.spatialError == null && it.hall.status == HallStatus.CONFIRMED &&
                            it.hall.decayMs == plan.decayMs && it.hall.sendMb == send &&
                            it.speakerAttenuationMb == (if (supports) stage.headroomMb(engine) else 0)
                    } } ?: audio.state.value
                    note("Silent " + layout.label + " actual=" + state.verifiedChannels + " requested=" + state.requestedChannels +
                        " eq=" + state.phase + " stage=" + state.spatialVerified + " pad=" + state.speakerAttenuationMb +
                        " err=" + state.spatialError + " hall=" + state.hall.status + " send=" + state.hall.sendMb +
                        " expected=" + send)
                    assertEquals(track.audioSessionId,state.session?.id)
                    assertEquals(EffectPhase.CONFIRMED,state.phase)
                    assertTrue(state.control && state.enabled)
                    assertEquals(engine,state.verifiedChannels)
                    assertEquals(stage.requestedChannels,state.requestedChannels)
                    assertEquals(GraphicBands.plan(p.levels).levels,state.readback)
                    assertEquals(supports,state.spatialVerified)
                    assertEquals(!supports,state.waitingForLayout)
                    assertNull(state.spatialError)
                    assertEquals(HallStatus.CONFIRMED,state.hall.status)
                    assertEquals(send,state.hall.sendMb)
                    assertEquals(plan.decayMs,state.hall.decayMs)
                    return state
                }
                val before = apply(base)
                val setup = SpeakerSetup(layout,true,mapOf(Speaker.FL to Placement(-30,0,100,60)))
                val active = base.copy(customRoom=true,room=RoomSpec(speakers=setup))
                val boosted = apply(active)
                assertTrue(boosted.spatialVerified)
                assertEquals(engine == 2 && n > 2,boosted.stereoPreview)
                assertEquals(engine == 12 && n < 12,boosted.mappedLayout)
                assertFalse(boosted.waitingForLayout)
                assertEquals(checkNotNull(StereoStage.from(active)).headroomMb(engine),boosted.speakerAttenuationMb)
                if (engine == n || engine == 12) assertTrue(boosted.speakerAttenuationMb > 0)
                val moved = apply(active.copy(room=active.room.copy(seat=Seat(80,80))))
                assertTrue(moved.speakerAttenuationMb <= boosted.speakerAttenuationMb)
                if (boosted.speakerAttenuationMb > 0) assertTrue(moved.speakerAttenuationMb < boosted.speakerAttenuationMb)
                if (n == 2) assertTrue(apply(active.copy(room=RoomSpec(speakers=SpeakerSetup(Layout.S714,true)))).stereoPreview)
                val after = apply(base)
                assertEquals(before.hall,after.hall)
                assertEquals(before.preampDb,after.preampDb)
                assertEquals(before.readback,after.readback)
                assertEquals(before.spatialVerified,after.spatialVerified)
                note("Restored " + layout.label + " baseline")
            } finally {
                audio.player(null)
                audio.configure(settings.enabled,restore)
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                track.release()
            }
            withTimeout(3500) { audio.state.first { it.session?.local != true } }
        }
        assertEquals(saved,rt.repository.all.first())
        Unit
    }

    @Test fun silentEqSpatialAndRoom() = runBlocking {
        val manager = app.getSystemService(AudioManager::class.java)!!
        assumeFalse(manager.isMusicActive)
        val rt = app.runtime
        val settings = withTimeout(5000) { rt.settings.filterNotNull().first() }
        val audio = rt.audio
        val notifications = app.getSystemService(NotificationManager::class.java)!!
        val notificationsEnabled = notifications.areNotificationsEnabled()
        val original = rt.repository.all.first()
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(192000).build()
        try {
            assertEquals(96000,track.write(ShortArray(96000),0,96000))
            assertEquals(AudioTrack.SUCCESS, track.setLoopPoints(0,48000,-1))
            assertEquals(AudioTrack.SUCCESS, track.setVolume(0f))
            track.play()
            audio.player(track)
            val auto = EarphoneTuning("galaxy-buds3/ON").applyTo(Profile())
            var last = audio.state.value
            suspend fun checkState(p: Profile, condition: (EqualizerState) -> Boolean) {
                audio.configure(true,p)
                last = withTimeoutOrNull(5500) { audio.state.first {
                    it.session?.id == track.audioSessionId && it.session?.local == true &&
                        it.phase == EffectPhase.CONFIRMED && it.readback == p.levels && condition(it)
                } } ?: audio.state.value
                note("local=" + (last.session?.local == true) + " routeType=" + track.routedDevice?.type +
                    " phase=" + last.phase + " bands=" + last.readback.byFrequency.size +
                    " channels=" + last.verifiedChannels + " gain=" + last.preampDb + " spatial=" +
                    last.spatialVerified + " error=" + last.spatialError + " room=" + last.hall)
                assertEquals(track.audioSessionId, last.session?.id)
                assertEquals(EffectPhase.CONFIRMED,last.phase)
                assertEquals(p.levels,last.readback)
                assertTrue(condition(last))
            }
            checkState(auto) { it.verifiedChannels == 2 && it.preampDb == auto.gainFor(auto.levels) }
            val stage = auto.copy(spatial = true, azimuth = 45, distanceCm = 250, amount = 100)
            checkState(stage) { it.spatialVerified }
            val hard = RoomSpec()
            val soft = hard.copy(faces = List(6) { Finish.CARPET.absorption })
            for (room in listOf(hard,soft)) {
                val p = stage.copy(hallEnabled = true, customRoom = true, wet = 30, room = room)
                val plan = room.predict(RoomSource.from(p)).plan
                val send = plan.sendMb(p.wet, checkNotNull(StereoStage.from(p)).distanceRatio)
                note("Expected decay=" + plan.decayMs + " hfRatio=" + plan.hfRatio +
                    " send=" + send + " first=" + plan.delayMs)
                checkState(p) { it.spatialVerified && it.hall.status == HallStatus.CONFIRMED &&
                    it.hall.decayMs == plan.decayMs && it.hall.hfRatio == plan.hfRatio && it.hall.sendMb == send }
            }
            checkState(EarphoneTuning("oe-wh-1000xm5/UNSPECIFIED").applyTo(auto)) {
                !it.spatialVerified && it.hall.status == HallStatus.OFF
            }
            if (settings.keepRunning) {
                withTimeout(5000) { rt.service.first { it == ServiceState.RUNNING } }
                compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                delay(600)
                assertEquals(ServiceState.RUNNING,rt.service.value)
                assertEquals(EffectPhase.CONFIRMED,audio.state.value.phase)
                val nm = app.getSystemService(NotificationManager::class.java)!!
                note("Background confirmed, notifications enabled=" + nm.areNotificationsEnabled() +
                    " active EQ rows=" + nm.activeNotifications.count { it.id == 104 })
                if (Build.VERSION.SDK_INT >= 33) assertEquals(notificationsEnabled, nm.areNotificationsEnabled())
                compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            }
        } finally {
            audio.configure(settings.enabled,rt.selected.value,settings.earphones)
            audio.player(null)
            track.stop()
            track.release()
        }
        withTimeout(3500) { audio.state.first { it.session?.local != true } }
        assertEquals(original,rt.repository.all.first())
    }
}
