package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRemoteProtocolTest {
    private val id = "0123456789abcdef"

    private fun decode(text: String) = WatchRemoteProtocol.decodeRequest(text.toByteArray(Charsets.UTF_8))

    @Test fun everyCommandSurvivesTheTrip() {
        val commands = listOf(
            RemoteCommand.SearchYouTube("recette de crêpes"),
            RemoteCommand.SearchWeb("météo à Lyon & \"demain\" ?"),
            RemoteCommand.SearchDeezer("Édith Piaf 🎵"),
            RemoteCommand.OpenShortcut("app_12ab"),
            RemoteCommand.ListShortcuts,
        )
        for (command in commands) {
            val request = RemoteRequest(id, command)
            assertEquals(request, WatchRemoteProtocol.decodeRequest(WatchRemoteProtocol.encodeRequest(request)))
        }
    }

    @Test fun commandsOutsideTheListAreRefused() {
        assertNull(decode("1\n$id\nOPEN_URL\nhttps://example.com"))
        assertNull(decode("1\n$id\nsearch_web\ncrêpes"))
        assertNull(decode("1\n$id\n"))
        assertNull(decode("1\n$id"))
        assertNull(decode("2\n$id\nLIST_SHORTCUTS"))
        assertNull(decode(""))
    }

    @Test fun badArgumentsAreRefused() {
        assertNull("no text", decode("1\n$id\nSEARCH_WEB"))
        assertNull("blank text", decode("1\n$id\nSEARCH_WEB\n   "))
        assertNull("two lines", decode("1\n$id\nSEARCH_WEB\none\ntwo"))
        assertNull("control character", decode("1\n$id\nSEARCH_WEB\na\u0007b"))
        assertNull("too long", decode("1\n$id\nSEARCH_WEB\n" + "a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH + 1)))
        assertNotNull("longest", decode("1\n$id\nSEARCH_WEB\n" + "a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH)))
        assertNull("package name", decode("1\n$id\nOPEN_SHORTCUT\ncom.example.app"))
        assertNull("path", decode("1\n$id\nOPEN_SHORTCUT\n../x"))
        assertNull("argument on a list", decode("1\n$id\nLIST_SHORTCUTS\nx"))
    }

    @Test fun badEnvelopesAreRefused() {
        assertNull("request id", decode("1\nnot-an-id\nLIST_SHORTCUTS"))
        assertNull("broken UTF-8", WatchRemoteProtocol.decodeRequest(byteArrayOf(0x31, 0x0a, 0xC3.toByte(), 0x28)))
        assertNull("oversized", WatchRemoteProtocol.decodeRequest(ByteArray(5000) { 'a'.code.toByte() }))
    }

    @Test fun aRefusedCommandCanStillBeAnswered() {
        assertEquals(id, WatchRemoteProtocol.requestIdOf("1\n$id\nOPEN_URL\nx".toByteArray()))
        assertNull(WatchRemoteProtocol.requestIdOf("1\nnope\nOPEN_URL\nx".toByteArray()))
    }

    @Test fun dictatedTextIsMadeIntoOneLine() {
        assertEquals("recette de crêpes", WatchRemoteProtocol.cleanQuery("  recette\nde \t crêpes\u0000 "))
        assertNull(WatchRemoteProtocol.cleanQuery(" \n\t "))
        assertEquals("ab", WatchRemoteProtocol.cleanQuery("a\uD83Cb"))
    }

    @Test fun aLongTextIsNotCutThroughAnEmoji() {
        val cut = WatchRemoteProtocol.cleanQuery("a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH - 1) + "🎵")!!
        assertEquals("a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH - 1), cut)
        assertEquals(cut, WatchRemoteProtocol.cleanQuery(cut))
    }

    @Test fun repliesSurviveTheTrip() {
        for (status in RemoteStatus.entries) {
            val reply = RemoteReply(id, status)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        val list = RemoteReply(id, RemoteStatus.SHORTCUTS, StoredShortcuts.defaults.map { it.toRemote() })
        assertEquals(list, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(list)))
    }

    @Test fun badRepliesAreRefused() {
        fun reply(text: String) = WatchRemoteProtocol.decodeReply(text.toByteArray())
        assertNull(reply("1\n$id\nDONE"))
        assertNull(reply("1\n$id\nOPENED\nweb\tWEB\tWeb"))
        assertNull(reply("1\n$id\nSHORTCUTS\nweb\tOTHER\tWeb"))
        assertNull(reply("1\n$id\nSHORTCUTS\nweb\tWEB"))
        assertNull(reply("1\n$id\nSHORTCUTS\n" + (1..7).joinToString("\n") { "a$it\tAPP\tApp" }))
    }

    @Test fun packageNamesStayOnThePhone() {
        val bytes = WatchRemoteProtocol.encodeReply(
            RemoteReply(id, RemoteStatus.SHORTCUTS, StoredShortcuts.defaults.map { it.toRemote() }),
        )
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(StoredShortcuts.defaults.mapNotNull { it.packageName }.none { it in text })
    }

    @Test fun searchTextCannotChangeTheAddress() {
        assertEquals(
            "https://www.youtube.com/results?search_query=recette%20de%20cr%C3%AApes",
            WatchSearchUrls.youTube("recette de crêpes"),
        )
        assertEquals("https://www.google.com/search?q=a%26b%3Dc%23d%2B1", WatchSearchUrls.web("a&b=c#d+1"))
        assertEquals("https://www.deezer.com/search/..%2F..%2Fx%3Fy", WatchSearchUrls.deezer("../../x?y"))
    }
}
