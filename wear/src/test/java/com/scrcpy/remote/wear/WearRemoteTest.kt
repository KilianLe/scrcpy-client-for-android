package com.scrcpy.remote.wear

import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class WearRemoteTest {
    private fun messageFor(status: RemoteStatus) =
        RemoteMessage.of(RemoteOutcome.Answered(RemoteReply("0123456789abcdef", status)))

    @Test fun eachSituationHasItsOwnMessage() {
        assertEquals(RemoteMessage.OPENED, messageFor(RemoteStatus.OPENED))
        assertEquals(RemoteMessage.LOCKED, messageFor(RemoteStatus.LOCKED))
        assertEquals(RemoteMessage.NEEDS_TAP, messageFor(RemoteStatus.NEEDS_TAP))
        assertEquals(RemoteMessage.NO_PERMISSION, messageFor(RemoteStatus.NO_PERMISSION))
        assertEquals(RemoteMessage.NOT_FOUND, messageFor(RemoteStatus.NOT_FOUND))
        assertEquals(RemoteMessage.NO_MEDIA, messageFor(RemoteStatus.NO_MEDIA))
        assertEquals(RemoteMessage.NO_MEDIA_ACCESS, messageFor(RemoteStatus.NO_MEDIA_ACCESS))
        assertEquals(RemoteMessage.NO_RESULTS, messageFor(RemoteStatus.NO_RESULTS))
        assertEquals(RemoteMessage.FAILED, messageFor(RemoteStatus.ERROR))
        assertEquals(RemoteMessage.UNREACHABLE, RemoteMessage.of(RemoteOutcome.Unreachable))
        assertEquals(RemoteMessage.NO_ANSWER, RemoteMessage.of(RemoteOutcome.NoAnswer))
    }

    @Test fun onlySuccessClosesByItself() {
        assertEquals(listOf(RemoteMessage.OPENED), RemoteMessage.entries.filter { it.done })
    }

    @Test fun monogramsStandForTheApp() {
        assertEquals("SC", monogram("SNCF Connect"))
        assertEquals("Cl", monogram("Claude"))
        assertEquals("X", monogram("X"))
        assertEquals("🎵N", monogram("🎵 Notes"))
        assertEquals("?", monogram(" "))
    }

    private fun media(playing: Boolean, positionMs: Long, durationMs: Long) = MediaState(
        app = "Deezer", title = "Titre", artist = "Artiste", playing = playing, positionMs = positionMs,
        durationMs = durationMs, volume = 5, maxVolume = 25, actions = setOf(MediaAction.PLAY_PAUSE),
    )

    @Test fun playbackMovesOnOnlyWhilePlayingAndStopsAtTheEnd() {
        assertEquals(12_000L, positionAt(media(true, 10_000, 60_000), 2_000))
        assertEquals(10_000L, positionAt(media(false, 10_000, 60_000), 2_000))
        assertEquals(60_000L, positionAt(media(true, 59_000, 60_000), 5_000))
        assertEquals(64_000L, positionAt(media(true, 59_000, 0), 5_000))
    }

    @Test fun smallTurnsOfTheCrownAddUp() {
        val crown = CrownSteps()
        assertEquals(0, crown.add(30f))
        assertEquals(1, crown.add(30f))
        assertEquals(2, crown.add(90f))
    }

    @Test fun turningTheCrownBackForgetsTheRemainder() {
        val crown = CrownSteps()
        assertEquals(0, crown.add(40f))
        assertEquals(-1, crown.add(-50f))
    }

    @Test fun theTileKeepsTheMicrophoneInTheMiddle() {
        assertEquals(
            listOf(listOf("1", "2"), listOf("3", "mic", "4"), listOf("5", "6")),
            aroundCenter(listOf("1", "2", "3", "4", "5", "6"), "mic"),
        )
        assertEquals(
            listOf(listOf("1", "2"), listOf("3", "mic", null)),
            aroundCenter(listOf("1", "2", "3"), "mic"),
        )
        assertEquals(listOf(listOf(null, "mic", null)), aroundCenter(emptyList(), "mic"))
    }
}
