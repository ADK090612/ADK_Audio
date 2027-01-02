package com.adk.audio

import com.adk.audio.platform.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackRowsTest {
    private fun row(session: Int = 713, uid: Int = 10123, status: String = "started", usage: String = "MEDIA") =
        "  AudioPlaybackConfiguration piid:107 deviceIds:[3] type:android.media.AudioTrack u/pid:$uid/1304 " +
            "state:$status attr:AudioAttributes: usage=USAGE_$usage content=CONTENT_TYPE_MUSIC " +
            "flags=0x0 tags= bundle=null sessionId:$session mutedState:none FormatInfo{sampleRate=44100}"

    @Test fun onlyCurrentUsersLiveMedia() {
        val raw = sequenceOf(row(),row(),row(0),row(575,10101),row(715,110254),row(7,1000),
            row(967,status="paused"),row(969,status="released"),row(801,usage="NOTIFICATION"),
            row(43,usage="VOICE_COMMUNICATION"),"yesterday "+row(67))
        assertEquals(mapOf(713 to 10123), PlaybackRows.active(raw,10101))
        assertNull(PlaybackRows.active(sequenceOf("Permission Denial"),10101))
        assertEquals(emptyMap<Int, Int>(),PlaybackRows.active(sequenceOf(row(status="paused")),10101))
    }

    @Test fun actualPlaybackWinsOverStaleAnnouncement() {
        val book = SessionBook()
        book.receive(311, "player", true)
        book.playback(PlaybackRows.active(sequenceOf(row(713)),10101))
        assertEquals(713,book.active?.id)
        assertEquals(1,book.count)
        book.receive(713,"player",true)
        assertEquals("player",book.active?.owner)
        assertEquals(1,book.count)
        book.receive(311,"player",false)
        assertEquals(713,book.active?.id)
        book.playback(mapOf(23 to 10123, 35 to 10123))
        assertNull(book.active)
        book.playback(null)
        assertNull(book.active)
        book.clear()
        assertNull(book.active)
    }

    @Test fun rejectsAmbiguousTargetsAndFollowsTrackChanges() {
        val book = SessionBook()
        book.playback(PlaybackRows.active(sequenceOf(row(),row(123)),10101))
        assertNull(book.active)
        book.playback(mapOf(55 to 10123))
        assertEquals(55,book.active?.id)
        book.playback(mapOf(56 to 10123))
        assertEquals(56,book.active?.id)
        book.playback(emptyMap())
        assertNull(book.active)
    }

    @Test fun excludeConflictsSoundEffectsAndIncompleteReports() {
        val sound = row(26).replace("AudioTrack", "SoundPool")
        assertEquals(emptyMap<Int, Int>(), PlaybackRows.active(sequenceOf(sound, row(21), row(21,10124)), 10101))
        assertNull(PlaybackRows.active(sequenceOf(row(21), "DUMP TIMEOUT"), 10101))
        assertNull(PlaybackRows.active(sequenceOf(row().substringBefore("state:") + "sessionId:5"), 10101))
    }

    @Test fun samePlayerOverlapKeepsTheOldTrackAndPromotesTheSuccessor() {
        val book = SessionBook()
        book.receive(41, "player", true)
        book.playback(mapOf(41 to 10123))
        book.playback(mapOf(57 to 10123, 41 to 10123))
        assertEquals(listOf(41, 57), book.targets.map { it.id })
        assertEquals(2, book.count)
        assertFalse(book.ambiguous)
        book.playback(mapOf(57 to 10123))
        assertEquals(57, book.active?.id)
        book.receive(41, "player", false)
        assertEquals(57, book.active?.id)
        book.playback(emptyMap())
        assertNull(book.active)
        book.playback(null)
        assertNull(book.active)
        assertEquals(0, book.count)
    }

    @Test fun crossAppHandoffPreparesTheNewPlayerWithoutStealingTheFirst() {
        val book = SessionBook()
        book.playback(mapOf(41 to 10123))
        val both = mapOf(52 to 10234, 41 to 10123)
        repeat(2) {
            book.playback(both)
            assertEquals(listOf(41,52), book.targets.map { it.id })
            assertFalse(book.ambiguous)
        }
        book.playback(mapOf(52 to 10234))
        assertEquals(52, book.active?.id)
        assertEquals(10234, book.active?.uid)
    }

    @Test fun incomingOpenCanPrepareBeforeTheFirstPlaybackReport() {
        val book = SessionBook()
        book.receive(41, "a", true)
        book.playback(mapOf(41 to 10123))
        book.receive(52, "b", true)
        assertEquals(listOf(41,52), book.targets.map { it.id })
        assertTrue(book.awaiting(mapOf(41 to 10123)))
        book.receive(41, "a", false)
        assertEquals(52, book.active?.id)
        book.playback(mapOf(52 to 10234))
        assertEquals("b",book.active?.owner)
        assertEquals(10234, book.active?.uid)
        book.receive(52, "b", false)
        assertTrue(book.targets.isEmpty())
    }

    @Test fun extraTracksAndAmbiguousStartsAreNotGuessed() {
        val book = SessionBook()
        book.playback(mapOf(41 to 10123))
        for (rows in listOf(mapOf(52 to 10234, 41 to 10123, 64 to 10172),
            mapOf(41 to 10123, 57 to 10123, 61 to 10123))) {
            book.playback(rows)
            assertEquals(listOf(41), book.targets.map { it.id })
            assertTrue(book.ambiguous)
        }
        book.playback(mapOf(21 to 10123, 22 to 10124))
        assertTrue(book.targets.isEmpty())
        assertTrue(book.ambiguous)
    }

    @Test fun directHandoffAttachesBeforeReleaseAndRetainsIncomingHandle() {
        var id = 0
        val order = mutableListOf<Int>()
        val handles = SessionEngines({ ++id }, { order.add(-it) })
        val a = Session(11, "a")
        val b = Session(12, "b")
        for (next in listOf(a,b,b)) handles.reconcile(listOf(next)) { _, handle -> order.add(handle) }
        assertEquals(listOf(1,2,-1,2), order)
        handles.reconcile(listOf(b.copy(owner = "c"))) { _, handle -> order.add(handle) }
        assertEquals(listOf(-2,3), order.takeLast(2))
    }

    @Test fun overlapAttachesIncomingBeforeInspectingOldButKeepsPrimary() {
        var id = 0
        val order = mutableListOf<Int>()
        val engines = SessionEngines({ ++id }) { order.add(-it) }
        val a = Session(11, "a")
        val b = Session(12, "b")
        engines.select(listOf(a))
        fun apply(targets: List<Session>) = engines.reconcile(targets) { i, handle ->
            order.add(handle)
            targets[i].id to handle
        }
        assertEquals(listOf(11 to 1, 12 to 2), apply(listOf(a, b)))
        assertEquals(listOf(2, 1), order)
        order.clear()
        assertEquals(listOf(12 to 2), apply(listOf(b)))
        assertEquals(listOf(-1, 2), order)
        order.clear()
        assertEquals(listOf(11 to 3, 12 to 2), apply(listOf(a, b)))
        assertEquals(listOf(3, 2), order)
    }

    @Test fun reuseAndReadFailureNeverReviveStaleOwners() {
        val book = SessionBook()
        book.receive(41, "old", true)
        book.playback(mapOf(41 to 10123))
        book.playback(mapOf(41 to 10124))
        assertEquals("", book.active?.owner)
        book.receive(41, "new", true)
        book.receive(41, "old", false)
        assertEquals("new", book.active?.owner)
        book.playback(null)
        assertNull(book.active)
        book.receive(72, "standard", true)
        book.playback(null)
        assertEquals(72, book.active?.id)
    }

    @Test fun handlesSurvivePromotionButNotUidReuseAndNeverMix() {
        var created = 0
        val released = mutableListOf<Int>()
        val engines = SessionEngines({ ++created }) { released.add(it) }
        val a = Session(41, "a")
        val b = Session(57, "", uid = 10123)
        assertEquals(listOf(1), engines.select(listOf(a)))
        assertEquals(listOf(1, 2), engines.select(listOf(a.copy(uid = 10123), b)))
        assertEquals(listOf(2), engines.select(listOf(b)))
        assertEquals(listOf(1), released)
        assertEquals(listOf(3), engines.select(listOf(b.copy(uid = 10124))))
        assertTrue(runCatching { engines.select(listOf(a, Session.OutputMix)) }.isFailure)
        assertTrue(runCatching { engines.select(listOf(Session(0, ""))) }.isFailure)
        assertEquals(listOf(4), engines.select(listOf(Session.OutputMix)))
        engines.clear()
        assertEquals(listOf(1, 2, 3, 4), released)
    }

    @Test fun s24UsesVendorPanelInsteadOfMix() {
        assertTrue(useSamsungSoundPanel("SM-S921N"))
        assertTrue(useSamsungSoundPanel("SM-S921B"))
        assertFalse(useSamsungSoundPanel("other"))
    }
}
