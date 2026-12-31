package com.adk.audio

import android.media.AudioDeviceInfo
import com.adk.audio.platform.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RegistrationAndUpdateTest {
    @Test fun firstConnectionIsRememberedAndDismissalSurvivesReconnect() {
        val first = RegistrationLedger().connect(setOf("hash-a"))
        assertEquals(setOf("hash-a"), first.pending)
        assertEquals(first, first.connect(setOf("hash-a")))
        val dismissed = first.dismiss("hash-a").persisted()
        assertTrue(dismissed.connect(emptySet()).connect(setOf("hash-a")).pending.isEmpty())
        assertEquals(setOf("hash-b"), dismissed.connect(setOf("hash-a", "hash-b")).pending)
    }

    @Test fun registrationIsPerDeviceAndNeverPersistsTemporaryPorts() {
        val first = RegistrationLedger().connect(setOf("hash-a", "hash-b", "temp:3/5"))
        val registered = first.register("hash-a", "custom:My headset").register("temp:3/5", "custom:Jack")
        val saved = registered.persisted()
        assertEquals(mapOf("hash-a" to "custom:My headset"), saved.models)
        assertEquals(setOf("hash-b"), saved.pending)
        assertFalse("temp:3/5" in saved.seen)
        assertTrue(saved.connect(setOf("hash-a")).pending.none { it == "hash-a" })
    }

    @Test fun pendingPromptsSurviveRestartAndExistingModelsAreNotPrompted() {
        val first = RegistrationLedger().connect(setOf("a", "b"), setOf("b"))
        assertEquals(setOf("a"), first.persisted().pending)
        assertEquals(setOf("a"), first.persisted().connect(setOf("a", "b")).pending)
    }

    @Test fun internalSpeakerIsExcludedAndAmbiguousAliasesStayTemporary() {
        val speaker = Output(1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone", "internal")
        val a = Output(2, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Headset", "alias")
        val b = a.copy(id = 3)
        val devices = Routes(connected = listOf(speaker, a, b)).registrationDevices()
        assertEquals(2, devices.size)
        assertTrue(devices.keys.all { it.startsWith("temp:") })
    }

    @Test fun sourceComparisonIncludesBuildInputsButExcludesDocumentationAndTests() {
        fun entry(path: String, sha: String) = JSONObject().put("path", path).put("sha", sha).put("type", "blob")
        val a = entry("app/src/main/java/Test.kt", "aa")
        val b = entry("app/build.gradle.kts", "bb")
        fun tree(vararg entries: JSONObject) = JSONObject().put("tree", JSONArray(entries.toList()))
        val baseline = sourceTreeHash(tree(a, b))
        assertEquals(baseline, sourceTreeHash(tree(b, a, entry("docs/private.md", "cc"), entry("app/src/test/Test.kt", "dd"))))
        assertNotEquals(baseline, sourceTreeHash(tree(a, entry("app/build.gradle.kts", "changed"))))
        assertNotEquals(baseline, sourceTreeHash(tree(a, b, entry("app/src/main/new.xml", "added"))))
        assertNotEquals(baseline, sourceTreeHash(tree(a)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedGithubTreesCannotBeReportedAsCurrent() {
        sourceTreeHash(JSONObject().put("truncated", true))
    }
}
