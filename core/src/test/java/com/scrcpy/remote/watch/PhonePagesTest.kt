package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePagesTest {
    private val hint = ", Appuyez deux fois pour voir la date et l\u2019heure d\u2019envoi/de lecture"

    private fun text(text: String, place: RowPlace = RowPlace.START, small: Boolean = false) =
        ShownRow(PageRowKind.TEXT, text, place, isSmall = small)

    private fun button(text: String, place: RowPlace = RowPlace.START, held: Boolean = false) =
        ShownRow(PageRowKind.BUTTON, text, place, isHeld = held)

    private fun rows(vararg texts: String) = PhonePages.rowsOf(texts.map { text(it) })

    private fun textsOf(talk: Talk) = talk.rows.map { it.text }

    @Test fun messengerIsReadWithoutWhatItAdds() {
        val shown = listOf(
            text("Léa Martin", RowPlace.OUTSIDE),
            text("jeu., 20:14", RowPlace.CENTER, small = true),
            text("Modifié", small = true),
            text("Léa, On se retrouve où, ce soir ?$hint"),
            button("Ouvrir la photo de profil de Léa"),
            button("Message photo de Léa", held = true),
            text("Léa a répondu à Tom", small = true),
            text("Tom, Devant le ciné"),
            button("Ouvrir la photo de profil de Léa"),
            text("Léa, Parfait"),
            button("2 réactions, dont \u2764"),
            text("2", small = true),
        )
        val kept = MessageRows.of(shown, setOf("Léa Martin", "Tom"))
        assertEquals(shown.size, kept.size)
        assertEquals(
            listOf("Léa Martin", "jeu., 20:14", "On se retrouve où, ce soir ?", "Message photo de Léa", "Parfait"),
            kept.filterNotNull().map { it.text },
        )
        assertEquals(listOf("", "", "Léa", "", "Léa"), kept.filterNotNull().map { it.sender })
    }

    @Test fun aPictureThatIsAnsweredDoesNotHideTheAnswer() {
        val shown = listOf(text("Léa a répondu à Tom", small = true), button("Profil de Léa"), text("Léa, Superbe !"))
        assertEquals(listOf("Superbe !"), MessageRows.of(shown, setOf("Léa")).filterNotNull().map { it.text })
    }

    @Test fun theStartOfAMessageIsNotTakenForAName() {
        val kept = MessageRows.of(listOf(text("Oui, demain"), text("Vous, À demain", RowPlace.END)), setOf("Léa")).filterNotNull()
        assertEquals(listOf("Oui, demain", "À demain"), kept.map { it.text })
    }

    @Test fun otherAppsAreReadToo() {
        val shown = listOf(
            text("Hier", RowPlace.CENTER, small = true),
            text("Tu arrives quand ?", small = true),
            text("20:14", small = true),
            text("Dans 5 min", RowPlace.END, small = true),
            text("20:15 \u2713", RowPlace.END, small = true),
            button("Transférer"),
            text("3", small = true),
        )
        val kept = MessageRows.of(shown).filterNotNull()
        assertEquals(listOf("Hier", "Tu arrives quand ?", "Dans 5 min"), kept.map { it.text })
        assertEquals(listOf(RowPlace.CENTER, RowPlace.START, RowPlace.END), kept.map { it.place })
    }

    @Test fun theSideTellsWhoWrote() {
        assertEquals(RowPlace.START, PhonePages.placeOf(110, 222, 1080, canBeWide = false))
        assertEquals(RowPlace.END, PhonePages.placeOf(600, 30, 1080, canBeWide = false))
        assertEquals(RowPlace.CENTER, PhonePages.placeOf(458, 459, 1080, canBeWide = false))
        assertEquals(RowPlace.START, PhonePages.placeOf(110, 110, 1080, canBeWide = false))
        assertEquals(RowPlace.WIDE, PhonePages.placeOf(40, 40, 1080, canBeWide = true))
    }

    @Test fun aListIsToldFromSomethingToRead() {
        val list = PhonePages.rowsOf(listOf(text("Sessions"), button("Site \u00B7 2 min", RowPlace.WIDE), button("Menu", RowPlace.OUTSIDE)))
        assertEquals(listOf("Site \u00B7 2 min"), PhonePages.choicesIn(list).map { it.text })
        val read = PhonePages.rowsOf(listOf(text("Voilà ce que j'ai fait. ".repeat(5)), button("3 outils", RowPlace.WIDE)))
        assertTrue(PhonePages.choicesIn(read).isEmpty())
    }

    @Test fun theLatestSessionsAreTheFirstOnesUnderTheirTitle() {
        val sessions = (1..6).map { button("Session $it \u00B7 main", RowPlace.WIDE) }
        val device = button("Mon ordinateur", RowPlace.WIDE)
        val first = sessions.take(4).map { it.text }
        assertEquals(first, PhonePages.latestIn(PhonePages.rowsOf(sessions)).map { it.text })
        for (title in listOf("R\u00E9centes", "Recents", "Sessions r\u00E9centes")) {
            val rows = PhonePages.rowsOf(listOf(device, text(title)) + sessions)
            assertEquals(first, PhonePages.latestIn(rows).map { it.text })
        }
        val two = PhonePages.rowsOf(listOf(text("R\u00E9centes")) + sessions.take(2))
        assertEquals(2, PhonePages.latestIn(two).size)
        // A title with nothing under it says nothing of the rest.
        assertEquals(first, PhonePages.latestIn(PhonePages.rowsOf(sessions + text("R\u00E9centes"))).map { it.text })
    }

    @Test fun aConversationHasItsFieldUnderTheMessages() {
        val field = ShownRow(PageRowKind.FIELD, "")
        assertTrue(PhonePages.isConversation(PhonePages.rowsOf(listOf(text("Coucou"), field))))
        assertFalse(PhonePages.isConversation(PhonePages.rowsOf(listOf(field, text("Léa")))))
        assertFalse(PhonePages.isConversation(PhonePages.rowsOf(listOf(field))))
    }

    @Test fun olderMessagesGoBeforeTheOthers() {
        val start = Talk().plus(rows("c", "d", "e"))
        assertEquals(1, start.turn)
        val more = start.plus(rows("a", "b", "c"), above = true)
        assertEquals(listOf("a", "b", "c", "d", "e"), textsOf(more))
        assertEquals(-2, more.first)
        assertEquals(1, more.turn)
        assertFalse(more.isAtEnd)
        assertEquals(-2, more.shownFrom)
        // Back down, a screen at a time.
        val lower = more.plus(rows("b", "c", "d"))
        assertEquals(-1, lower.shownFrom)
        assertEquals(more.rows, lower.rows)
        assertTrue(lower.plus(rows("c", "d", "e")).isAtEnd)
        // Read again without having moved, then asked for more when there is none.
        assertEquals(more, more.plus(rows("a", "b", "c")))
        assertFalse(more.plus(rows("a", "b", "c"), above = true).hasOlder)
        // Nothing in common: it was a whole page.
        assertEquals(listOf("x", "y", "c", "d", "e"), textsOf(start.plus(rows("x", "y"), above = true)))
    }

    @Test fun newMessagesGoAfterTheOthers() {
        val start = Talk().plus(rows("a", "b", "c"))
        val more = start.plus(rows("b", "c", "d"))
        assertEquals(listOf("a", "b", "c", "d"), textsOf(more))
        assertEquals(0, more.first)
        assertTrue(more.isAtEnd)
    }

    @Test fun aTextThatGrowsStaysTheSame() {
        val start = Talk().plus(rows("Question", "Je regarde le code"))
        val more = start.plus(rows("Question", "Je regarde le code, puis je corrige"))
        assertEquals(listOf("Question", "Je regarde le code, puis je corrige"), textsOf(more))
        assertEquals(1, more.turn)
        // Longer again on the phone, whose user went back up by hand.
        assertEquals(listOf("z", "Question", "Je regarde le code"), textsOf(start.plus(rows("z", "Question"))))
        // An edited last message, too.
        assertEquals(listOf("a", "b", "z"), textsOf(Talk().plus(rows("a", "b", "c")).plus(rows("a", "b", "z"))))
    }

    @Test fun anotherConversationTakesThePlace() {
        val other = Talk().plus(rows("a", "b")).plus(rows("x", "y"))
        assertEquals(listOf("x", "y"), textsOf(other))
        assertEquals(2, other.turn)
    }
}
