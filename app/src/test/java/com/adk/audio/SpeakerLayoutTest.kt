package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import com.adk.audio.ui.blueResponse
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SpeakerLayoutTest {
    private val setup = SpeakerSetup(Layout.S714,true)
    private val source = Profile(name="Room",customRoom=true,spatial=true,room=RoomSpec(speakers=setup))
    private fun stage(s: SpeakerSetup) = checkNotNull(StereoStage.from(source.copy(room=RoomSpec(speakers=s))))

    @Test fun layoutsUseAndroidSpeakerOrderAndBoundedGains() {
        assertEquals(12,Layout.entries.size)
        assertEquals(listOf("FL","FR","LFE"),Layout.S21.roles.map { it.name })
        assertEquals("FL FR C LFE BL BR SL SR TFL TFR TBL TBR",Layout.S714.roles.joinToString(" "))
        for (layout in Layout.entries) {
            val s = stage(setup.copy(layout=layout))
            assertEquals(layout.size,layout.roles.distinct().size)
            assertEquals(layout.size,layout.label.split('.').sumOf { it.toInt() })
            assertTrue(s.supports(layout.size))
            assertTrue(s.supports(2))
            assertFalse(s.supports(1))
            assertFalse(s.supports(13))
            for (count in listOf(layout.size,2)) for (ch in 0 until count)
                for (band in GraphicBands.centers.indices)
                    assertTrue(s.bandMb(ch,band,count) in -3600..0)
        }
    }

    @Test fun smallerLayoutsMapToTheCorrect714BusSlots() {
        for (layout in Layout.entries) {
            val scene = setup.copy(layout=layout)
            val normal = stage(scene)
            assertTrue(normal.supports(12))
            for (role in layout.roles) {
                val edited = stage(scene.copy(placements=mapOf(role to scene.at(role).copy(trim=-40))))
                val expected = when (role) {
                    Speaker.TSL -> setOf(Speaker.TFL,Speaker.TBL)
                    Speaker.TSR -> setOf(Speaker.TFR,Speaker.TBR)
                    Speaker.BL,Speaker.SL -> if (Speaker.BL in layout.roles && Speaker.SL in layout.roles)
                        setOf(role) else setOf(Speaker.BL,Speaker.SL)
                    Speaker.BR,Speaker.SR -> if (Speaker.BR in layout.roles && Speaker.SR in layout.roles)
                        setOf(role) else setOf(Speaker.BR,Speaker.SR)
                    else -> setOf(role)
                }
                for ((ch,out) in Layout.S714.roles.withIndex()) for (band in GraphicBands.centers.indices) {
                    val delta = edited.bandMb(ch,band,12) - normal.bandMb(ch,band,12)
                    assertEquals(if (out in expected) -400 else 0,delta)
                }
            }
        }
        val mapped = EqualizerState(verifiedChannels=12,requestedChannels=6,spatialVerified=true)
        assertFalse(mapped.waitingForLayout)
        assertTrue(mapped.mappedLayout)
        assertFalse(mapped.stereoPreview)
        assertFalse(StereoStage(0,100,100).supports(12))
    }

    @Test fun changingRearCeilingLevelOnlyTouchesOneChannel() {
        val before = stage(setup)
        val role = Speaker.TBR
        val after = stage(setup.copy(placements=mapOf(role to setup.at(role).copy(trim=-35))))
        for (ch in 0..11) for (band in GraphicBands.centers.indices) {
            val delta = after.bandMb(ch,band,12) - before.bandMb(ch,band,12)
            assertEquals(if (ch == 11) -350 else 0,delta)
        }
        assertTrue(after.bandMb(1,4,2) < before.bandMb(1,4,2))
    }

    @Test fun geometryAndRoomBoundariesMatter() {
        val small = RoomSpec(width=20,length=20,height=20)
        val p = Placement(180,0,600,0)
        assertEquals(.66,p.metres(small),.0001)
        assertEquals(.9,p.copy(elevation=90).metres(small),.0001)
        val role = Speaker.FL
        val front = stage(setup)
        val back = stage(setup.copy(placements=mapOf(role to setup.at(role).copy(azimuth=-155))))
        assertTrue(back.bandMb(0,9,12) < front.bandMb(0,9,12))
        val far = stage(setup.copy(placements=mapOf(role to setup.at(role).copy(cm=300))))
        assertTrue(far.bandMb(0,3,12) < front.bandMb(0,3,12))
    }

    @Test fun stereoApproximationGivesTheSubwooferOnlyLowFrequencies() {
        val a = setup.copy(layout=Layout.S21)
        val b = a.copy(placements=mapOf(Speaker.LFE to a.at(Speaker.LFE).copy(trim=-120)))
        val before = stage(a)
        val after = stage(b)
        assertTrue(after.bandMb(0,0,2) < before.bandMb(0,0,2))
        assertEquals(after.bandMb(0,7,2),before.bandMb(0,7,2))
    }

    @Test fun compatibleArchivesAndInvalidGeometry() {
        val manual = setup.copy(placements=mapOf(Speaker.TFL to Placement(-60,53,211,-26)))
        val p = source.copy(room=RoomSpec(speakers=manual))
        val copy = ProfileJson.decode(ProfileJson.encode(listOf(p))).single()
        assertEquals(p.room,copy.room)
        assertEquals(SpeakerSetup(),RoomSpec.from(RoomSpec().json()).speakers)
        val bad = manual.json()
        bad.getJSONObject("placements").getJSONArray("TFL").put(1,91)
        assertTrue(runCatching { SpeakerSetup.read(bad) }.isFailure)
        assertTrue(runCatching { SpeakerSetup.read(JSONObject().put("layout","9.9.9")) }.isFailure)
    }

    @Test fun channelWaitIsNotFailureAndStereoPreviewIsNotDiscrete() {
        val s = EqualizerState(phase=EffectPhase.CONFIRMED,verifiedChannels=12,requestedChannels=2)
        assertTrue(s.waitingForLayout)
        assertFalse(s.needsRecovery())
        val discrete = s.copy(requestedChannels=12,spatialVerified=true)
        assertFalse(discrete.waitingForLayout)
        assertFalse(discrete.stereoPreview)
        assertTrue(discrete.copy(verifiedChannels=2).stereoPreview)
        assertFalse(s.copy(spatialError="PostEQ").waitingForLayout)
        assertNull(StereoStage.from(source.copy(spatial=false)))
        assertEquals(12,StereoStage.from(source.copy(customRoom=false))?.requestedChannels)
    }

    @Test fun positiveSpeakerTrimKeepsRelativeGainAndUsesOnlyNecessaryHeadroom() {
        val near = Placement(0,0,100,0)
        val dry = RoomSpec(faces=List(6) { Absorption.uniform(0) },speakers=SpeakerSetup(Layout.S20,true,
            mapOf(Speaker.FL to near.copy(trim=60),Speaker.FR to near)))
        val mix = checkNotNull(StereoStage.from(source.copy(room=dry)))
        assertEquals(600,mix.headroomMb(2))
        for (i in GraphicBands.centers.indices) {
            assertEquals(0,mix.bandMb(0,i))
            assertEquals(-600,mix.bandMb(1,i))
        }
        assertTrue(runCatching { near.copy(trim=61) }.isFailure)
        assertEquals(dry,RoomSpec.from(dry.json()))
        val far = setup.copy(placements=mapOf(Speaker.FL to near.copy(cm=400,trim=10)))
        assertEquals(0,stage(far).headroomMb(12))
    }

    @Test fun singleSourceTracksTheSeatWithoutSwitchingSpeakerModes() {
        val original = source.copy(room=RoomSpec())
        val moved = original.copy(room=original.room.copy(seat=Seat(75,62)))
        assertTrue(RoomSource.from(moved).angle < RoomSource.from(original).angle)
        assertEquals(2,StereoStage.from(moved)?.requestedChannels)
        assertFalse(moved.room.speakers.enabled)
    }

    @Test fun movingListenerKeepsWorldCoordinatesAndChangesReflectionPaths() {
        val a = RoomSpec(speakers=setup)
        val b = a.copy(seat=Seat(25,48))
        val speaker = setup.at(Speaker.FL)
        assertArrayEquals(speaker.fixedVector(a),speaker.fixedVector(b),1e-9)
        assertNotEquals(speaker.metres(a),speaker.metres(b),.01)
        assertNotEquals(a.predict().paths,b.predict().paths)
        assertEquals(b,RoomSpec.from(b.json()))
        val shifted = checkNotNull(StereoStage.from(source.copy(room=b)))
        assertNotEquals(shifted.bandMb(0,4,12),shifted.bandMb(1,4,12))
        assertTrue(runCatching { Seat(0,0) }.isFailure)
        for (x in listOf(5,95)) for (y in listOf(5,95)) {
            val room = b.copy(seat=Seat(x,y),width=20,length=20)
            assertTrue(room.predict().paths.all { it.delayMs.isFinite() && it.delayMs >= 0 })
            val scene = checkNotNull(StereoStage.from(source.copy(room=room)))
            for (ch in 0..11) assertTrue(scene.bandMb(ch,3,12) <= 0)
        }
    }

    @Test fun reactiveLightDefaultsToOnAndPreservesSilence() {
        assertTrue(Settings().visualize)
        assertFalse(Settings(visualize=false).visualize)
        assertEquals(0f,blueResponse(0f),0f)
        assertEquals(1f,blueResponse(1f),0f)
        assertTrue(blueResponse(.10f) > .13f)
        for (i in 0..99) assertTrue(blueResponse(i/100f) < blueResponse((i+1)/100f))
    }
}
