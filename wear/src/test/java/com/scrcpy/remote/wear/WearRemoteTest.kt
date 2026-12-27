package com.scrcpy.remote.wear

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
}
