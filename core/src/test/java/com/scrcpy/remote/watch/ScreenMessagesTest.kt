package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMessagesTest {
    private val now = 100_000L

    private fun line(atMs: Long, sender: String, text: String) = checkNotNull(Chats.lineOf(atMs, sender, text, false))

    private fun chat(vararg lines: ChatLine, title: String = "L\u00E9a Martin") =
        Chat(Chats.idOf(title), "Messenger", title, 0, canReply = true, canReact = true, lines = lines.toList())

    private fun row(kind: PageRowKind, text: String, place: RowPlace, sender: String = "") =
        PageRow(Chats.hash("$kind$text", 8), kind, text, place, sender)

    private fun title(text: String) = row(PageRowKind.BUTTON, text, RowPlace.OUTSIDE)
    private fun lea(text: String) = row(PageRowKind.TEXT, text, RowPlace.START, "L\u00E9a")
    private fun mine(text: String) = row(PageRowKind.TEXT, text, RowPlace.END)
    private val field = row(PageRowKind.FIELD, "", RowPlace.OUTSIDE)

    private fun newIn(chat: Chat, vararg rows: PageRow) = ScreenMessages.newIn(rows.toList(), chat, now)

    @Test fun whatTheUserWroteOnThePhoneIsPutInItsPlace() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Tu viens ?"), line(5_000, "L\u00E9a Martin", "Super"))
        val new = newIn(chat, lea("Tu viens ?"), mine("Oui"), mine("Vers 8h"), lea("Super"), mine("A plus"))
        assertEquals(listOf("Oui", "Vers 8h", "A plus"), new.map { it.text })
        assertEquals(listOf("", "", ""), new.map { it.sender })
        assertEquals(listOf(1_001L, 1_002L, now + 1), new.map { it.atMs })
        val all = chat.copy(lines = (chat.lines + new).sortedBy { it.atMs })
        assertEquals(listOf("Tu viens ?", "Oui", "Vers 8h", "Super", "A plus"), all.lines.map { it.text })
        // The page is read again and again.
        assertEquals(0, newIn(all, lea("Tu viens ?"), mine("Oui"), mine("Vers 8h"), lea("Super"), mine("A plus")).size)
        assertEquals(listOf("Oui"), newIn(all, mine("Vers 8h"), lea("Super"), mine("A plus"), mine("Oui")).map { it.text })
    }

    @Test fun whatCameWhileThePhoneShowedItIsAddedToo() {
        val new = newIn(chat(line(1_000, "L\u00E9a Martin", "Tu viens ?")), lea("Tu viens ?"), mine("Oui"), lea("Super"))
        assertEquals(listOf("", "L\u00E9a Martin"), new.map { it.sender })
    }

    @Test fun inDoubtNothingIsAdded() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Tu viens ?"), line(2_000, "L\u00E9a Martin", "Demain soir"))
        assertEquals("nothing known on the page", 0, newIn(chat, lea("Autre chose"), mine("Oui")).size)
        assertEquals("above what is known", 0, newIn(chat, mine("Oui"), lea("Tu viens ?")).size)
        assertEquals("edited", 0, newIn(chat, lea("Tu viens ?"), lea("Demain midi")).size)
        val quote = arrayOf(lea("Demain soir"), mine("L\u00E9a Martin"), mine("Tu viens ?"), mine("Oui"))
        val asked = chat(line(1_000, "L\u00E9a Martin", "Tu viens demain ?"), line(2_000, "L\u00E9a Martin", "Demain soir"))
        quote[2] = mine("Tu viens demain ?")
        assertEquals(listOf("Oui"), newIn(asked, *quote).map { it.text })
    }

    @Test fun aPhotoIsWhatItsNotificationSays() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Regarde"), line(2_000, "L\u00E9a Martin", "A envoy\u00E9 une photo."))
        val photo = row(PageRowKind.PICTURE, "388x319", RowPlace.START)
        assertEquals(listOf(now + 1), newIn(chat, lea("Regarde"), photo, mine("Superbe")).map { it.atMs })
    }

    @Test fun anAnswerThatThePageDoesNotShowIsPutWhereItGoes() {
        val lines = listOf(
            line(1_000, "L\u00E9a Martin", "Tu viens ?"),
            line(2_000, "", "Oui"),
            line(3_000, "L\u00E9a Martin", "Super"),
            line(4_000, "", "J'arrive"),
        )
        val day = row(PageRowKind.TEXT, "Hier", RowPlace.CENTER)
        val shown = listOf(day, lea("Tu viens ?"), lea("Super"), lea("Pas encore connu"))
        assertEquals(mapOf(1 to listOf(lines[1]), 3 to listOf(lines[3])), ScreenMessages.unseen(shown, lines))
        val all = listOf(lea("Tu viens ?"), mine("Oui"), lea("Super"), mine("J'arrive, Envoy\u00E9"))
        assertEquals(emptyMap<Int, List<ChatLine>>(), ScreenMessages.unseen(all, lines))
    }

    @Test fun theConversationIsKnownByItsTitle() {
        val first = chat(line(1_000, "L\u00E9a Martin", "Salut"))
        val tom = chat(line(1_000, "Tom", "Salut"), title = "Tom")
        val salut = row(PageRowKind.TEXT, "Salut", RowPlace.START)
        assertEquals(tom, ScreenMessages.chatOf(listOf(title("Tom, En ligne"), salut, field), listOf(first, tom)))
        assertNull(ScreenMessages.chatOf(listOf(title("Tomas"), salut, field), listOf(first, tom)))
        assertNull("the list of conversations", ScreenMessages.chatOf(listOf(title("Tom"), field, salut), listOf(first, tom)))
        assertNull("another one of that name", ScreenMessages.chatOf(listOf(title("Tom"), lea("Autre"), field), listOf(first, tom)))
    }

    @Test fun whatAnAppDoesNotSignIsFromTheOnlyOtherPerson() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Tu viens ?"))
        fun said(text: String) = row(PageRowKind.TEXT, text, RowPlace.START)
        val rows = listOf(title("L\u00E9a Martin"), said("Tu viens ?"), mine("Oui"), mine("Distribu\u00E9"), said("Super"), field)
        assertTrue(ScreenMessages.isAlone(rows, chat))
        val new = ScreenMessages.newIn(rows, chat, now, isAlone = true)
        assertEquals(listOf("" to "Oui", "L\u00E9a Martin" to "Super"), new.map { it.sender to it.text })
        assertEquals(listOf("Oui"), ScreenMessages.newIn(rows, chat, now).map { it.text })
        assertFalse("a group", ScreenMessages.isAlone(listOf(title("L\u00E9a, Tom, Vous")) + rows, chat))
        assertFalse("others wrote", ScreenMessages.isAlone(rows, chat.copy(lines = chat.lines + line(2_000, "Tom", "Moi aussi"))))
    }

    @Test fun whatWasSaidBeforeTheNotificationsIsCopiedToo() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Tu viens ?"), line(2_000, "L\u00E9a Martin", "Demain soir"))
        val rows = listOf(lea("Coucou"), mine("Salut"), lea("Tu viens ?"), lea("Demain soir"))
        val older = ScreenMessages.olderIn(rows, chat, isAlone = false, room = 5)
        assertEquals(listOf("Coucou" to 998L, "Salut" to 999L), older.map { it.text to it.atMs })
        assertEquals(listOf("Salut"), ScreenMessages.olderIn(rows, chat, isAlone = false, room = 1).map { it.text })
        assertEquals(0, ScreenMessages.olderIn(rows, chat, isAlone = false, room = -1).size)
        assertEquals("not above the first", 0, ScreenMessages.olderIn(rows.filterIndexed { i, _ -> i != 2 }, chat, false, 5).size)
        assertEquals(0, ScreenMessages.olderIn(rows, chat.copy(lines = older + chat.lines), isAlone = false, room = 5).size)
    }

    @Test fun atItsEndTheNameOfTheConversationIsEnough() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Tu viens ?"))
        val rows = listOf(title("Retour"), title("L\u00E9a Martin"), mine("On se voit lundi"), lea("Parfait"), field)
        assertNull(ScreenMessages.chatOf(rows, listOf(chat)))
        assertEquals(chat, ScreenMessages.chatOf(rows, listOf(chat), isAtEnd = true))
        assertNull(ScreenMessages.chatOf(rows, listOf(chat(line(1_000, "L\u00E9a", "Tu viens ?"), title = "L\u00E9a")), isAtEnd = true))
        assertEquals(listOf("On se voit lundi", "Parfait"), ScreenMessages.newIn(rows, chat, now, isAtEnd = true).map { it.text })
        assertEquals("not shown yet", 0, ScreenMessages.newIn(rows, chat, 1_500, isAtEnd = true).size)
    }

    @Test fun aConversationThatNoNotificationTellsHasItsName() {
        val above = listOf(title("Retour"), title("Photo de profil"), title("L\u00E9a Martin, En ligne"), title("Appel vid\u00E9o"))
        assertEquals("L\u00E9a Martin", ScreenMessages.newTitleIn(above + mine("Coucou") + field))
        assertNull("nothing written", ScreenMessages.newTitleIn(above + lea("Coucou") + field))
        assertNull("no field", ScreenMessages.newTitleIn(above + mine("Coucou")))
        assertEquals("Martin, L\u00E9a", ScreenMessages.titleAmong(listOf("Back", "3", "Martin, L\u00E9a")))
        assertEquals("06 00 00 00 01", ScreenMessages.titleAmong(listOf("Navigate up", "06 00 00 00 01")))
        val new = ScreenMessages.newIn(above + mine("Coucou") + field, chat(), now, isAtEnd = true)
        assertEquals(listOf("Coucou"), new.map { it.text })
    }

    @Test fun aPhotoOfTheUserIsNotedOnce() {
        val chat = chat(line(1_000, "L\u00E9a Martin", "Montre"))
        val photo = row(PageRowKind.PICTURE, "388x319", RowPlace.END)
        val new = newIn(chat, lea("Montre"), photo)
        assertEquals(listOf("Photo"), new.map { it.text })
        assertEquals(0, newIn(chat.copy(lines = chat.lines + new), lea("Montre"), photo).size)
    }

    @Test fun theNotificationThatComesLaterDoesNotRepeatIt() {
        val seen = line(now, "L\u00E9a Martin", "Super")
        val known = listOf(line(1_000, "L\u00E9a Martin", "Tu viens ?"), seen)
        val told = listOf(line(90_000, "L\u00E9a Martin", "Super"), line(95_000, "L\u00E9a Martin", "A demain"))
        val settled = ScreenMessages.settled(known, setOf(seen.id), told)
        assertEquals(listOf(known[0], told[0]), settled)
        assertEquals(1, Chats.countNew(settled, told))
        assertEquals("told before", known, ScreenMessages.settled(known, emptySet(), told))
    }
}
