package com.adk.audio

import com.adk.audio.data.*
import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AcousticUpdateTest {
    @Test fun referencePositionAndShadowPole() {
        for (f in GraphicBands.centers) for (ch in 0..1) {
            assertEquals(0, StereoStage(0,100,100).offsetMb(ch,f))
            assertEquals(-602, StereoStage(0,200,100).offsetMb(ch,f))
        }
        val right = StereoStage(45,100,100)
        assertEquals(-11,right.offsetMb(0,125000))
        assertEquals(-419,right.offsetMb(0,1000000))
        assertEquals(-1756,right.offsetMb(0,8000000))
        assertEquals(0,right.offsetMb(1,8000000))
        val far = StereoStage(60,300,100)
        assertEquals(-2400,far.offsetMb(0,16000000))
        println("45deg: " + GraphicBands.centers.map { right.offsetMb(0,it) })
    }

    @Test fun lowWetStaysLowAndDistanceDoesNotSaturate() {
        val plan = Venue.VIENNA.plan
        assertEquals(-9000,plan.sendMb(0,3.0))
        assertTrue(plan.sendMb(1,3.0) < -3600)
        assertEquals(-600,plan.sendMb(100,3.0))
        for (wet in 1..100) {
            assertEquals(Venue.sendMb(wet),plan.sendMb(wet))
            assertTrue(plan.sendMb(wet,3.0) > plan.sendMb(wet-1,3.0))
            assertTrue(plan.sendMb(wet,3.0) >= plan.sendMb(wet))
        }
        println("wet 1% at 3 m: " + plan.sendMb(1,3.0))
    }

    @Test fun sameSmallRoomGeometryControlsImageAndStage() {
        val room = RoomSpec(width=20,length=20)
        val profile = Profile(room=room,spatial=true,amount=100,customRoom=true,hallEnabled=true,distanceCm=300)
        val predicted = room.predict(RoomSource.from(profile))
        assertEquals(1.14,predicted.distanceMetres,1e-8)
        assertEquals(114,StereoStage.from(profile)!!.cm)
        assertEquals(300,StereoStage.from(profile.copy(hallEnabled=false))!!.cm)
        assertEquals(300,profile.distanceCm)
    }

    @Test fun twoBouncesUseTwoSurfaceLossesAndDirectRelativeDelays() {
        val r = RoomSpec(faces = List(6) { Absorption.uniform(20) })
        val p = r.predict()
        val air = RoomAir(20,50)
        assertEquals(18,p.secondOrder.size)
        val distances = p.secondOrder.map { it.delayMs * .001 * air.speed + 1.5 }
        for (expected in listOf(16.0 - 1.5,16.0 + 1.5,hypot(6.0,hypot(1.5,2.4)))) {
            val i = distances.indexOfFirst { abs(it - expected) < .00001 }
            assertTrue(i >= 0)
            val energy = (1.5 / expected).pow(2) * .8 * .8 * exp(-air.energyLoss(1000) * (expected - 1.5))
            assertEquals(energy,p.secondOrder[i].relativeEnergy[3],1e-10)
        }
        val one = r.copy(faces = List(6) { Absorption.uniform(if (it == 4) 20 else 100) }).predict()
        assertTrue(one.secondOrder.all { path -> path.relativeEnergy.all { it == 0.0 } })
        assertTrue(one.plan.earlyMb < p.plan.earlyMb)
    }

    @Test fun lateImagesAreExcludedAndHfRatioUsesFiveK() {
        val large = RoomSpec(400,600,180,faces=List(6) { Absorption.uniform(if (it == 0) 10 else 100) }).predict()
        assertTrue(large.paths.first().delayMs > 80)
        assertEquals(-9000,large.plan.earlyMb)
        val air = RoomAir(20,50)
        val p = RoomSpec(faces = List(6) { Absorption.uniform(20) }).predict()
        val t5 = 6 * ln(10.0) / (air.speed * (-ln(.8) / 3.2 + air.energyLoss(5000)))
        assertEquals((1000 * t5 / p.seconds.take(4).average()).roundToInt(),p.plan.hfRatio)
        assertTrue(t5 < p.seconds.last())
        println("uniform=" + p.plan + " default=" + RoomSpec().predict().plan)
    }

    @Test fun reuseTailOnlyForSameRoom() {
        val room = RoomSpec()
        val result = room.predict()
        assertSame(result, room.copy().predict())
        val moved = room.predict(RoomSource(30,200))
        assertSame(result.seconds,moved.seconds)
        assertNotEquals(result.paths,moved.paths)
        assertNotEquals(moved.seconds,room.copy(humidity=90).predict().seconds)
    }

    @Test fun dirtyChecksSeparateEqFromRoomAndProfileMetadata() {
        val a = Profile(spatial=true,hallEnabled=true,customRoom=true)
        fun changes(b: Profile) = EffectChanges.between(a,b,StereoStage.from(a),StereoStage.from(b))
        assertEquals(EffectChanges(false,false),changes(a.copy(name="new",favorite=true)))
        assertEquals(EffectChanges(false,true),changes(a.copy(wet=42)))
        assertEquals(EffectChanges(true,false),changes(a.copy(levels=Levels(mapOf(125000 to 220)))))
        assertEquals(EffectChanges(true,true),changes(a.copy(azimuth=30)))
        assertEquals(EffectChanges(false,true),changes(a.copy(room=a.room.copy(humidity=70))))
        assertEquals(EffectChanges(true,true),changes(a.copy(distanceCm=300,room=RoomSpec(20,20))))
    }

    @Test fun packedStereoMatchesRealInputsAndKeepsAntiphase() {
        for (n in listOf(128,1024,2048,4096)) {
            val pair = ShortArray(2*n) {
                val t = 2*PI*(it/2)/48000
                (9000*sin(125*t)+5000*cos(1000*t)+7000*sin(10000*t)).roundToInt().toShort()
            }
            val reference = Spectrum(n,48000).analyzeStereo(pair)
            for (i in 0 until n) pair[2*i+1] = (-pair[2*i]).toShort()
            val actual = Spectrum(n,48000).analyzeStereo(pair)
            assertEquals(reference.level,actual.level,.00001f)
            assertEquals(reference.red,actual.red,.00001f)
            assertEquals(reference.blue,actual.blue,.00001f)
            assertEquals(reference.green,actual.green,.00001f)
            assertEquals(0f,actual.bassX,.00001f)
            assertEquals(0f,actual.midX,.00001f)
            assertEquals(0f,actual.highX,.00001f)
        }
    }

    @Test fun independentChannelsRemainSeparateDespiteDifferentDcOffsets() {
        val x = ShortArray(4096) {
            val t = 2*PI*(it/2)/48000
            (if (it%2==0) 6000+12000*sin(t*100) else -4000+12000*sin(t*9000)).roundToInt().toShort()
        }
        val a = Spectrum(2048,48000).analyzeStereo(x)
        assertEquals(-.105f,a.bassX,.00001f)
        assertEquals(.105f,a.highX,.00001f)
        assertTrue(a.green < .0001f)
        assertEquals(a.red,a.blue,.0001f)
    }

    @Test fun monoOptimisationRetainsTheStereoPanAndFade() {
        val n = 1024
        val pair = ShortArray(n * 2) { (12000 * sin(2*PI*1000*(it/2)/48000)).roundToInt().toShort() }
        val s = Spectrum(n,48000)
        val mono = s.analyzeStereo(pair)
        assertEquals(0f,mono.midX,0f)
        assertTrue(mono.green>0)
        for (i in 0 until n) pair[2*i+1]=0
        assertTrue(s.analyzeStereo(pair).midX < 0f)
        pair.fill(0)
        assertTrue(s.analyzeStereo(pair).level > 0f)
        repeat(100) { s.analyzeStereo(pair) }
        assertEquals(Light(), s.analyzeStereo(pair))
    }
}
