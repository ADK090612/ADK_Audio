package com.adk.audio

import android.media.*
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.data.*
import com.adk.audio.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceAudioTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioApp
    private fun note(message: String) { Log.i("ADK-check", message) }

    @Test fun iconRendering() {
        val icon = app.packageManager.getApplicationIcon(app.packageName)
        val bitmap = android.graphics.Bitmap.createBitmap(320, 320, android.graphics.Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 320, 320)
        icon.draw(android.graphics.Canvas(bitmap))
        app.openFileOutput("launcher-check.png", 0).use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        val top = bitmap.getPixel(160, 65)
        assertTrue(android.graphics.Color.red(top) > 150 && android.graphics.Color.green(top) > 150)
    }

    @Test fun silentDeviceAndService() = runBlocking {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val runtime = app.runtime
        val saved = withTimeout(5000) { runtime.settings.filterNotNull().first() }
        val store = runtime.repository
        val manager = app.getSystemService(AudioManager::class.java)!!
        val deviceList = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val builtIn = deviceList.first { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val headset = deviceList.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            ?: deviceList.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(192000).build()
        val created = mutableListOf<Profile>()
        val prior = store.all.first()
        try {
            store.change { it.copy(enabled = true, automatic = true, background = true, boot = false) }
            withTimeout(7000) { runtime.service.first { it == ServiceState.RUNNING } }
            assertEquals(96000, track.write(ShortArray(96000), 0, 96000))
            assertEquals(AudioTrack.SUCCESS, track.setLoopPoints(0, 48000, -1))
            track.setVolume(0f)
            track.play()
            runtime.audio.player(track)
            delay(900)
            val initial = runtime.audio.routes.value
            val state = runtime.audio.state.value
            note("connected types / stable key " + initial.connected.map { it.type to (it.key != null) } +
                " route=" + initial.routed.map { it.type } + " evidence=" + initial.evidence)
            note("phase=" + state.phase + " control=" + state.control + " enabled=" + state.enabled +
                " bands=" + state.readback.byFrequency + " range=" + state.low + ".." + state.high +
                " capabilities=" + runtime.audio.support.value + " reason=" + state.error)
            assertEquals(EffectPhase.CONFIRMED, runtime.audio.state.value.phase)
            assertEquals(10, state.readback.byFrequency.size)
            assertTrue(state.verifiedChannels >= 2)
            val center = state.readback.byFrequency.keys.first()
            var restored = 0
            for ((i, device) in listOfNotNull(builtIn, headset, builtIn, headset).withIndex()) {
                val accepted = track.setPreferredDevice(device)
                delay(1200)
                val route = runtime.audio.routes.value
                note("request=" + device.type + " accepted=" + accepted + " route=" +
                    route.routed.map { it.type } + " key=" + (route.key != null) + " actual=" + track.routedDevice?.type)
                if (route.single?.type != device.type || route.key == null) continue
                var test = created.firstOrNull { it.deviceKey == route.key }
                if (test == null) {
                    test = Profile(name = "ADK test $i", deviceKey = route.key, automatic = true)
                    store.profiles.add(listOf(test))
                    created.add(test)
                    withTimeout(3000) { runtime.selected.first { it.id == test.id } }
                    val gain = -100*(i+1)
                    store.profiles.modify(test.id) { it.copy(levels = it.levels.with(center, gain)) }
                }
                val value = store.profiles.find(test.id)!!.levels.byFrequency.getValue(center)
                withTimeout(3000) { runtime.audio.state.first { it.readback.byFrequency[center] == value } }
                assertEquals(test.id, runtime.selected.value.id)
                restored++
                note("restored type=" + device.type + " gain=" + value)
                if (i == 0) {
                    val pattern = Levels(GraphicBands.centers.mapIndexed { n, hz -> hz to (-510 + n*110) }.toMap())
                    val previous = checkNotNull(store.profiles.find(test.id))
                    store.profiles.modify(test.id) { it.copy(levels = pattern, autoGain = true) }
                    val verified = withTimeout(5000) { runtime.audio.state.first { it.readback == pattern } }
                    assertEquals(EffectPhase.CONFIRMED, verified.phase)
                    assertEquals(-6.3f, verified.preampDb!!, .01f)
                    note("independent bands=" + verified.readback.byFrequency + " gain=" + verified.preampDb +
                        " channels=" + verified.verifiedChannels)
                    for (angle in listOf(-45, 0, 45)) {
                        store.profiles.modify(test.id) { it.copy(spatial = true, azimuth = angle, amount = 80) }
                        withTimeout(3000) { runtime.selected.first { it.id == test.id && it.azimuth == angle && it.spatial } }
                        delay(180)
                        val result = runtime.audio.state.value
                        note("spatial angle=" + angle + " verified=" + result.spatialVerified + " error=" + result.spatialError)
                        assertTrue(result.spatialVerified)
                        assertEquals(pattern, result.readback)
                    }
                    store.profiles.modify(test.id) { it.copy(spatial = false) }
                    withTimeout(3000) { runtime.audio.state.first { !it.spatialVerified } }
                    for (venue in Venue.entries) {
                        store.profiles.modify(test.id) {
                            it.copy(venueId = venue.key, hallEnabled = true, wet = 40)
                        }
                        val withHall = withTimeout(4000) {
                            runtime.audio.state.first { it.hall.decayMs == venue.decayMs ||
                                it.hall.status in listOf(HallStatus.FAILED, HallStatus.UNSUPPORTED) }
                        }
                        note("hall=" + venue + " readback=" + withHall.hall)
                        assertEquals(HallStatus.CONFIRMED, withHall.hall.status)
                        assertEquals(venue.hfRatio, withHall.hall.hfRatio)
                        assertEquals(Venue.sendMb(40), withHall.hall.sendMb)
                        assertEquals(pattern, withHall.readback)
                    }
                    val hard = RoomSpec(width = 73, length = 108, height = 32, diffusion = 72, density = 84)
                    val soft = hard.copy(faces = hard.faces.take(4) + listOf(Finish.CARPET.absorption, Finish.TILE.absorption))
                    for (room in listOf(hard, soft)) {
                        val plan = room.predict().plan
                        store.profiles.modify(test.id) { it.copy(customRoom = true, room = room, wet = 40) }
                        val result = withTimeout(4000) {
                            runtime.audio.state.first { it.hall.decayMs == plan.decayMs ||
                                it.hall.status in listOf(HallStatus.FAILED, HallStatus.UNSUPPORTED) }
                        }
                        note("room expected=" + plan + " readback=" + result.hall)
                        assertEquals(HallStatus.CONFIRMED, result.hall.status)
                        assertEquals(plan.hfRatio, result.hall.hfRatio)
                        assertEquals(pattern, result.readback)
                        assertEquals(room, store.profiles.find(test.id)!!.room)
                    }
                    store.profiles.modify(test.id) { previous }
                    withTimeout(5000) { runtime.audio.state.first { it.readback.byFrequency[center] == value && it.hall.status == HallStatus.OFF } }
                }
            }
            assertEquals(if (headset == null) 2 else 4, restored)
            scenario.moveToState(Lifecycle.State.CREATED)
            delay(650)
            assertEquals(ServiceState.RUNNING, runtime.service.value)
            delay(450)
            note("background service=" + runtime.service.value + " phase=" + runtime.audio.state.value.phase)
            assertEquals(EffectPhase.CONFIRMED, runtime.audio.state.value.phase)
            runtime.audio.player(null)
            delay(350)
            assertFalse(runtime.audio.state.value.session?.local == true)
        } finally {
            track.stop()
            track.release()
            runtime.audio.player(null)
            created.forEach { store.profiles.delete(it.id) }
            prior.filter { it.automatic && created.any { p -> p.deviceKey == it.deviceKey } }.forEach {
                store.profiles.modify(it.id) { p -> p.copy(automatic = true) }
            }
            store.change { saved }
            scenario.close()
        }
    }
}
