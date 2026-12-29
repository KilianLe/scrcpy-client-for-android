package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatsTest {
    private fun line(atMs: Long, sender: String, text: String, picture: Boolean = false) =
        checkNotNull(Chats.lineOf(atMs, sender, text, picture))

    private fun chat(lines: List<ChatLine>) =
        Chat(Chats.idOf("messenger|42"), "Messenger", "Léa", 2, canReply = true, canReact = true, lines = lines)

    private fun trip(reply: RemoteReply) = WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply))

    @Test fun aConversationSurvivesTheTrip() {
        val lines = listOf(
            line(1_000, "Léa", "Regarde\nla vue !", picture = true).copy(reaction = Reaction.HEART),
            line(2_000, "", "Trop beau \uD83D\uDE0D"),
            line(3_000, "Léa", "", picture = true),
        )
        val sent = RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.CHAT, chat = chat(lines))
        assertEquals(sent, trip(sent))
        assertEquals("Regarde la vue !", lines.first().text)
    }

    @Test fun theLongestConversationFitsInOneMessage() {
        val text = "\u20AC".repeat(WatchRemoteProtocol.MAX_MESSAGE_LENGTH)
        val lines = (1..Chats.MAX_LINES).map { line(it * 1_000L, "\u20AC".repeat(100), text) }
        val sent = RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.CHAT, chat = chat(lines))
        assertEquals(sent, trip(sent))
    }

    @Test fun aListOnlyCarriesTheLastMessage() {
        val sent = chat(listOf(line(1_000, "Léa", "Coucou"), line(2_000, "Léa", "x".repeat(300))))
        val empty = chat(emptyList())
        val got = trip(RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.CHATS, chats = listOf(sent, empty)))
        assertEquals(listOf("x".repeat(100)), got?.chats?.single()?.lines?.map { it.text })
    }

    @Test fun damagedConversationsAreRefused() {
        val id = WatchRemoteProtocol.NO_REQUEST
        val header = "0123456789abcdef\tMessenger\tLéa\t1\t1\t1"
        fun decode(vararg rows: String) =
            WatchRemoteProtocol.decodeReply((listOf("1", id, "CHAT") + rows).joinToString("\n").toByteArray())
        assertEquals("Léa", decode(header)?.chat?.title)
        assertNull(decode())
        assertNull(decode("0123456789abcdef\tMessenger\tLéa\t-1\t1\t1"))
        assertNull(decode(header, "0123abcd\t5\tLéa\tCoucou\t0"))
        assertNull(decode(header, "0123abcd\t5\tLéa\tCoucou\t0\tKISS"))
        assertNull(decode(header, "0123abcd\t5\tLéa\tCou  cou\t0\t"))
    }

    @Test fun repeatedMessagesAreKeptOnce() {
        val first = line(1_000, "Léa", "Coucou")
        val second = line(2_000, "Léa", "Regarde")
        assertEquals(listOf(first, second), Chats.merged(listOf(first), listOf(first, second)))
        // The same words said again are another message.
        val again = line(3_000, "Léa", "Coucou")
        assertEquals(3, Chats.merged(listOf(first, second), listOf(second, again)).size)
    }

    @Test fun anAnswerFromTheWatchIsNotDoubledByItsNotification() {
        val mine = line(10_000, "", "J'arrive")
        assertEquals(listOf(mine), Chats.merged(listOf(mine), listOf(line(11_500, "", "J'arrive"))))
        assertEquals(2, Chats.merged(listOf(mine), listOf(line(11_500, "Léa", "J'arrive"))).size)
    }

    @Test fun reactionsAndLatePicturesAreKept() {
        val known = line(1_000, "Léa", "Regarde").copy(reaction = Reaction.WOW)
        val merged = Chats.merged(listOf(known), listOf(line(1_000, "Léa", "Regarde", picture = true)))
        assertEquals(listOf(known.copy(hasPicture = true)), merged)
    }

    @Test fun onlyTheLastMessagesAreKept() {
        val lines = (1..Chats.MAX_LINES + 5).map { line(it.toLong(), "Léa", "message $it") }
        assertEquals("message 6", Chats.merged(emptyList(), lines).first().text)
        assertEquals(Chats.MAX_LINES, Chats.merged(emptyList(), lines).size)
    }

    @Test fun messagesAreFoundOnTheScreen() {
        assertTrue(MessageFinder.shows("Regarde la vue !", "Regarde la vue !"))
        assertTrue(MessageFinder.shows("Léa, Regarde\u00A0la vue !, 10:08", "Regarde la vue !"))
        assertTrue(MessageFinder.shows("L\u2019avion", "l'avion"))
        assertTrue(MessageFinder.shows("ok", "OK"))
        assertFalse(MessageFinder.shows("Léa, ok, 10:08", "ok"))
        assertFalse(MessageFinder.shows("Les gardes", "garde"))
        assertFalse(MessageFinder.shows("Regarde la vue ! " + "et la suite ".repeat(10), "Regarde la vue !"))
        assertFalse(MessageFinder.shows("Regarde", ""))
    }

    @Test fun aReactionNeverGoesToADoubtfulMessage() {
        val first = line(1_000, "Léa", "Oui")
        val other = line(2_000, "Léa", "Non")
        val second = line(3_000, "", "oui")
        val lines = listOf(first, other, second)
        assertEquals(0, MessageFinder.placeOf(first, lines, shown = 2))
        assertEquals(1, MessageFinder.placeOf(second, lines, shown = 2))
        assertEquals(0, MessageFinder.placeOf(other, lines, shown = 1))
        assertNull(MessageFinder.placeOf(first, lines, shown = 1))
        assertNull(MessageFinder.placeOf(other, lines, shown = 2))
        assertNull(MessageFinder.placeOf(other, lines, shown = 0))
    }

    @Test fun reactionsAreRecognised() {
        for (reaction in Reaction.entries) assertEquals(reaction, ReactionWords.of(reaction.emoji))
        assertEquals(Reaction.HEART, ReactionWords.of("Réagir avec J\u2019adore"))
        assertEquals(Reaction.LIKE, ReactionWords.of("J'aime"))
        assertEquals(Reaction.ANGRY, ReactionWords.of("Colère"))
        assertEquals(Reaction.SAD, ReactionWords.of("React with Sad"))
        assertNull(ReactionWords.of("Dislike"))
        assertNull(ReactionWords.of("Répondre"))
        assertNull(ReactionWords.of("\u2764\uFE0F \uD83D\uDC4D"))
    }

    @Test fun aPageSurvivesTheTrip() {
        val rows = PhonePages.rowsOf(
            listOf(
                PageRowKind.TEXT to "Voici la\nréponse",
                PageRowKind.BUTTON to "Autoriser",
                PageRowKind.BUTTON to "Autoriser",
                PageRowKind.TEXT to " ",
                PageRowKind.FIELD to "",
            ),
        )
        assertEquals(listOf("Voici la réponse", "Autoriser", "Autoriser", ""), rows.map { it.text })
        assertNotEquals(rows[1].id, rows[2].id)
        val sent = RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.PAGE, page = rows)
        assertEquals(sent, trip(sent))
    }

    @Test fun theEndOfALongPageIsKept() {
        val text = "\u20AC".repeat(WatchRemoteProtocol.MAX_MESSAGE_LENGTH - 3)
        val rows = PhonePages.rowsOf((100..199).map { PageRowKind.TEXT to "$it$text" })
        assertTrue(rows.last().text.startsWith("199"))
        assertTrue(rows.size in 10..PhonePages.MAX_ROWS)
        val sent = RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.PAGE, page = rows)
        assertEquals(sent, trip(sent))
    }
}
