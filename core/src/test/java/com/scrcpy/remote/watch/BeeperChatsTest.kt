package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeeperChatsTest {
    private val lea = "L\u00E9a"

    private fun line(atMs: Long, sender: String, text: String, picture: Boolean = false) =
        checkNotNull(Chats.lineOf(atMs, sender, text, picture))

    private fun message(id: Int, atMs: Long, sender: String, text: String, stand: String = "") =
        BeeperMessage("event$id", atMs, sender, text, stand)

    private fun room(id: String, title: String, isOneToOne: Boolean = true) =
        BeeperRoom(id, BeeperNetwork.WHATSAPP, title, isOneToOne, isMuted = false, unread = 0, atMs = 0)

    private fun candidate(title: String, isGroup: Boolean?, vararg lines: ChatLine) = BeeperChats.Candidate(
        Chat(Chats.idOf(title + lines.size), "WhatsApp", title, 0, canReply = true, canReact = false, lines = lines.toList()),
        isGroup,
    )

    @Test fun eachNetworkIsTheAppOfThePhone() {
        val expected = mapOf(
            "whatsapp" to BeeperNetwork.WHATSAPP,
            "local-whatsapp" to BeeperNetwork.WHATSAPP,
            "signal" to BeeperNetwork.SIGNAL,
            "gmessages" to BeeperNetwork.MESSAGES,
            "facebookgo" to BeeperNetwork.MESSENGER,
            "Messenger" to BeeperNetwork.MESSENGER,
            "instagramgo" to BeeperNetwork.INSTAGRAM,
            "matrix" to BeeperNetwork.BEEPER,
            "beeper" to BeeperNetwork.BEEPER,
            "somethingelse" to BeeperNetwork.BEEPER,
        )
        assertEquals(expected, expected.keys.associateWith { BeeperNetwork.of(it) })
    }

    @Test fun theNameOfAFileIsNoText() {
        assertEquals("", BeeperChats.textOf("IMG-2026.jpg", BeeperMedia.of("m.image")))
        assertEquals("Regarde", BeeperChats.textOf("Regarde", BeeperMedia.PHOTO))
        assertEquals("photo.jpg", BeeperChats.textOf("photo.jpg", BeeperMedia.of("TEXT")))
    }

    @Test fun theUsersOwnReactionGoesFirst() {
        assertEquals(Reaction.HEART, BeeperChats.reactionOf("\u2764\uFE0F|@me|1|1,\uD83D\uDE02|@lea|0|2"))
        assertEquals(Reaction.LAUGH, BeeperChats.reactionOf("\uD83D\uDC4D|@tom|0|1,\uD83D\uDE02|@lea|0|2"))
        assertNull(BeeperChats.reactionOf(null))
        assertNull(BeeperChats.reactionOf("\uD83C\uDF89|@lea|0|1"))
    }

    @Test fun aMessageToldTwiceIsShownOnce() {
        val known = listOf(line(10_000, lea, "Tu viens ?"))
        val beeper = listOf(message(1, 10_400, "Lea M.", "Tu viens ?"), message(2, 20_000, "", "Oui"))
        val first = BeeperChats.withBeeper(known, beeper, name = lea)
        assertEquals(listOf("Tu viens ?", "Oui"), first.lines.map { it.text })
        assertEquals("its first id is kept", known.single().id, first.lines.first().id)
        assertEquals(lea, first.lines.first().sender)
        assertTrue(first.isShared)
        // The other way round: Beeper was faster than the notification.
        val told = listOf(line(10_000, lea, "Tu viens ?"), line(30_000, lea, "Super"))
        val next = BeeperChats.withNotice(first.lines, told, first.names, first.stands)
        assertEquals(listOf("Tu viens ?", "Oui", "Super"), next.lines.map { it.text })
        assertEquals(setOf(told.last().id), next.new)
        // And once more, with nothing new.
        val again = BeeperChats.withNotice(next.lines, told, next.names, next.stands)
        assertEquals(next.lines, again.lines)
        assertEquals(emptySet<String>(), again.new)
    }

    @Test fun theSameWordTwiceStaysTwice() {
        val told = listOf(message(1, 10_000, lea, "ok"), message(2, 40_000, lea, "ok"))
        val known = line(40_100, lea, "ok")
        val blend = BeeperChats.withBeeper(listOf(known), told)
        assertEquals(listOf(10_000L, 40_000L), blend.lines.map { it.atMs })
        assertEquals("the closest one is the one that was known", known.id, blend.lines.last().id)
        assertEquals(setOf(blend.lines.first().id), blend.new)
    }

    @Test fun aPictureKeepsItsPlace() {
        val stand = "\uD83D\uDCF7 Photo"
        val told = listOf(message(1, 10_000, lea, "", stand), message(2, 20_000, lea, "Jolie vue", stand))
        val beeper = BeeperChats.withBeeper(emptyList(), told)
        assertEquals(listOf(stand, "Jolie vue"), beeper.lines.map { it.text })
        val notice = listOf(
            line(10_500, lea, "$lea a envoy\u00E9 une photo.", picture = true),
            line(20_300, lea, "\uD83D\uDCF7 Jolie vue", picture = true),
        )
        val both = BeeperChats.withNotice(beeper.lines, notice, beeper.names, beeper.stands)
        assertEquals(beeper.lines.map { it.id }, both.lines.map { it.id })
        assertEquals("nothing stands for a picture that is there", listOf("", "Jolie vue"), both.lines.map { it.text })
        assertTrue(both.lines.all { it.hasPicture })
        assertEquals(both.lines, BeeperChats.withBeeper(both.lines, told, both.names).lines)
    }

    @Test fun anEditTakesThePlaceOfTheMessage() {
        val beeper = BeeperChats.withBeeper(emptyList(), listOf(message(1, 10_000, lea, "A 8h")))
        val edited = BeeperChats.withNotice(beeper.lines, listOf(line(10_000, lea, "A 9h")))
        assertEquals(listOf("A 9h"), edited.lines.map { it.text })
        assertEquals(emptySet<String>(), edited.new)
        val later = BeeperChats.withBeeper(edited.lines, listOf(message(1, 10_000, lea, "A 9h30")), edited.names)
        assertEquals(listOf("A 9h30"), later.lines.map { it.text })
    }

    @Test fun whatIsDeletedOrOnlyGuessedGoesAway() {
        val told = listOf(message(1, 10_000, lea, "Oups"), message(2, 20_000, lea, "Bonjour"))
        val known = BeeperChats.withBeeper(emptyList(), told).lines
        val guess = line(15_000, "", "Lu sur l'\u00E9cran")
        val now = listOf(told[0].copy(isDeleted = true, text = ""), told[1])
        val blend = BeeperChats.withBeeper(known + guess, now, guessed = setOf(guess.id))
        assertEquals(listOf("Bonjour"), blend.lines.map { it.text })
    }

    @Test fun whatWasReadHereIsNotCountedAgain() {
        val lines = listOf(line(1_000, "", "Oui"), line(2_000, lea, "Un"), line(3_000, lea, "Deux"), line(9_000, lea, "Trois"))
        assertEquals(3, BeeperChats.unreadOf(lines, counted = 5, toldMs = 9_000, readTo = null))
        assertEquals(1, BeeperChats.unreadOf(lines, counted = 5, toldMs = 9_000, readTo = lines[2].id))
        assertEquals("read in the app", 0, BeeperChats.unreadOf(lines, counted = 0, toldMs = 9_000, readTo = null))
        assertEquals("not in Beeper yet", 1, BeeperChats.unreadOf(lines, counted = 0, toldMs = 3_000, readTo = null))
    }

    @Test fun twoPeopleWithOneNameStayApart() {
        val rooms = listOf(room("a", lea), room("b", lea))
        val told = listOf(message(1, 10_000, lea, "On se voit demain ?"))
        val one = candidate(lea, false, line(10_200, lea, "On se voit demain ?"))
        val other = candidate(lea, false, line(10_200, lea, "Bonne nuit \u00E0 toi"), line(11_000, lea, "ok"))
        assertNull("nothing tells which one it is", BeeperChats.chatOf(rooms[0], emptyList(), rooms, listOf(one)))
        assertEquals(one.chat.id, BeeperChats.chatOf(rooms[0], told, rooms, listOf(one, other)))
        assertEquals(one.chat.id, BeeperChats.chatOf(rooms[0], emptyList(), rooms.take(1), listOf(one)))
        assertNull("a group is no person", BeeperChats.chatOf(room("c", lea, isOneToOne = false), emptyList(), rooms.take(1), listOf(one)))
        // Named otherwise in Beeper than in its app.
        assertEquals(one.chat.id, BeeperChats.chatOf(room("d", "Lea M."), told, listOf(room("d", "Lea M.")), listOf(one, other)))
    }

    @Test fun theAppOfTheOtherPhoneIsNamed() {
        assertEquals("Teams", MirroredApps.nameOf("net.extrawdw.apps.notisync", "via Teams"))
        assertNull(MirroredApps.nameOf("net.extrawdw.apps.notisync", null))
        assertNull(MirroredApps.nameOf("com.whatsapp", "via Teams"))
        assertFalse(MirroredApps.nameOf("net.extrawdw.apps.notisync", "Via  Outlook").isNullOrEmpty())
    }
}
