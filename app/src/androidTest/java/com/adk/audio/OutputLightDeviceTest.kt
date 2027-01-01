package com.adk.audio

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.adk.audio.platform.Light
import com.adk.audio.platform.watchOutput
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Read the existing output only; never start playback or change its volume/route. */
class OutputLightDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun capturePublishesSilenceOnceAndReopensAfterCancellation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        ui.setContent { }
        ui.waitForIdle()
        val manager = context.getSystemService(AudioManager::class.java)!!
        val frames = Channel<Light>(Channel.UNLIMITED)
        var callbacks = 0
        var darkOnly = true
        var musicObserved = manager.isMusicActive
        val capture = launch {
            watchOutput { frame ->
                callbacks++
                darkOnly = darkOnly && frame == Light()
                musicObserved = musicObserved || manager.isMusicActive
                assertTrue(frame.bandLevels.all { it.isFinite() && it in 0f..1f })
                frames.trySend(frame)
            }
        }
        try {
            withTimeout(5000) { frames.receive() }
            delay(1100)
        } finally { capture.cancelAndJoin() }
        if (!musicObserved && darkOnly) assertEquals(1, callbacks)
        val stoppedAt = callbacks
        delay(250)
        assertEquals(stoppedAt, callbacks)
        Log.i("ADK-output-check", "callbacks=$callbacks darkOnly=$darkOnly musicObserved=$musicObserved cancelled=true")
        // A fresh capture must produce a frame after the first has released its native resources.
        while (frames.tryReceive().isSuccess) { }
        val reopened = launch { watchOutput { frames.trySend(it) } }
        try {
            withTimeout(5000) { frames.receive() }
        } finally { reopened.cancelAndJoin(); frames.close() }
        Unit
    }
}
