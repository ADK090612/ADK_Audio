package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class AudioReviewRegressionTest {
    @Test fun automaticGainCoversThePeakOfAnExactLegacyLayout() {
        val device = listOf(60000, 230000, 910000, 3600000, 14000000)
        val saved = Levels(device.associateWith { if (it == 910000) 1500 else -1500 })
        val p = Profile(autoGain = true, levels = saved)
        val graph = GraphicBands.plan(saved).levels
        val applied = GraphicBands.forDevice(saved, device, -1500, 1500).levels
        assertEquals(-16.5f, p.gainFor(graph, applied), .001f)
        assertEquals(-1.5f, p.gainFor(graph, applied) + 15f, .001f)
        assertEquals(2f, p.copy(autoGain = false, preampDb = 2f).gainFor(graph, applied), .001f)
    }

    @Test fun listenerPastACentredSourcePreservesRearGeometryAndSymmetry() {
        val room = RoomSpec(seat = Seat(50, 20))
        val profile = Profile(spatial = true, room = room, distanceCm = 150)
        val source = RoomSource.from(profile)
        assertEquals(180, kotlin.math.abs(source.angle))
        assertEquals(1.86, room.predict(source).distanceMetres, .001)
        val stage = checkNotNull(StereoStage.from(profile))
        for (f in GraphicBands.centers) assertEquals(stage.offsetMb(0, f), stage.offsetMb(1, f))
        val near = profile.copy(room = room.copy(seat = Seat(50, 40)))
        assertEquals(.26, RoomSource.from(near).distanceIn(near.room), .001)
        assertEquals(100, checkNotNull(StereoStage.from(near)).cm)
    }

    @Test fun layoutSuggestionsUseOnlyUnambiguousCounts() {
        for (channels in listOf(3, 4, 8, 10)) assertNull(Layout.suggested(channels))
        assertEquals(Layout.S51, Layout.suggested(6))
        assertEquals(Layout.S714, Layout.suggested(12))
    }

    @Test fun customisedBaseSurvivesBackupWithoutBindingTheOutput() {
        val original = baseProfile.copy(preampDb = -8f, autoGain = false)
        val text = ProfileJson.encode(listOf(original), baseName = "기본 설정")
        val archive = ProfileJson.archive(text)
        assertTrue(archive.profiles.isEmpty())
        val saved = checkNotNull(archive.base)
        assertEquals(original, saved.copy(id = BASE, name = ""))
        assertNull(saved.deviceKey)
        assertFalse(saved.automatic)
        assertEquals("기본 설정", saved.name)
    }

    @Test fun fullLibraryCanBeExportedAndRestoredWithinBoundedInput() {
        val legacy = Levels((1..128).associate { 180000000 + it to -1500 })
        val setup = SpeakerSetup(Layout.S714, true, Speaker.entries.associateWith { Placement(-180, -30, 600, -240) })
        val p = Profile(name = "한".repeat(48), levels = legacy, earphoneId = "custom:" + "한".repeat(48),
            room = RoomSpec(speakers = setup, faces = List(6) { Absorption.uniform(100) }))
        val profiles = List(MAX_PROFILES) { p }
        val presets = List(MAX_PROFILES) { EqPreset.capture("한".repeat(45) + it, p, null) }
        val bytes = ProfileJson.encode(profiles, presets).encodeToByteArray()
        assertTrue(bytes.size > 512 * 1024)
        val result = ProfileJson.archive(ProfileJson.read(bytes.inputStream()))
        assertEquals(MAX_PROFILES, result.profiles.size)
        assertEquals(presets, result.presets)
        assertTrue(result.profiles.all { it.levels == legacy && it.room == p.room })
    }
}
