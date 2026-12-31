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

    @Test fun theUsersOwnMessagesStayWhateverTheyAreDrawnAs() {
        val shown = listOf(button("Vous, J'arrive"), text("Vous, ok", small = true), button("J'aime"), ownButton("Transf\u00E9rer"))
        val kept = MessageRows.of(shown, setOf("L\u00E9a")).filterNotNull()
        assertEquals(listOf("J'arrive", "ok"), kept.map { it.text })
        assertEquals(listOf(RowPlace.END, RowPlace.END), kept.map { it.place })
        assertEquals(listOf(PageRowKind.TEXT, PageRowKind.TEXT), kept.map { it.kind })
    }

    private fun ownButton(text: String) = ShownRow(PageRowKind.BUTTON, text, RowPlace.END)

    @Test fun aMessageMayBeAButtonThatSaysNothingOfWhoWroteIt() {
        val kept = MessageRows.of(listOf(ownButton("On arrive"), ownButton("Partager")), setOf("L\u00E9a")).filterNotNull()
        assertEquals(listOf(PageRowKind.TEXT to "On arrive"), kept.map { it.kind to it.text })
    }

    @Test fun answersAreToldFromTheButtonsOfTheApp() {
        assertTrue(PhonePages.isYes("Autoriser une fois"))
        assertTrue(PhonePages.isAnswer("Non, dire \u00E0 Claude quoi faire"))
        assertFalse(PhonePages.isYes("Refuser"))
        for (name in listOf("Joindre un fichier", "Notes", "Okapi", "Lu 3 fichiers")) assertFalse(name, PhonePages.isAnswer(name))
        assertEquals(listOf("Site", "main", "2 min"), PhonePages.partsOf("Site \u00B7 main \u00B7 2 min"))
        assertEquals(listOf(""), PhonePages.partsOf(""))
    }

    @Test fun voiceMessagesAreKeptWithTheirButton() {
        for (name in listOf("Lire", "Lire le message vocal", "Message vocal, 12 secondes", "Play voice message", "Pause")) {
            assertTrue(name, MessageRows.isVoice(name))
        }
        for (name in listOf("Lire la suite", "Playlist", "Tu as \u00E9cout\u00E9 mon message vocal ?")) {
            assertFalse(name, MessageRows.isVoice(name))
        }
        val kept = MessageRows.of(listOf(button("Lire le message vocal"), button("Plus"))).filterNotNull()
        assertEquals(listOf(PageRowKind.VOICE), kept.map { it.kind })
        val talk = Talk().plus(PhonePages.rowsOf(kept + text("a") + text("b")))
        val playing = kept[0].copy(text = "Mettre en pause le message vocal")
        assertEquals(talk.turn, talk.plus(PhonePages.rowsOf(listOf(playing, text("a"), text("b")))).turn)
        assertTrue(MessageRows.isPlaying(playing.text))
        assertFalse(MessageRows.isPlaying("Lire le message vocal"))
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

    @Test fun whatGoogleMessagesReadsOutIsShownAsABubble() {
        val shown = listOf(
            text("L\u00E9a Martin", RowPlace.OUTSIDE),
            text("L\u00E9a Martin a dit, Tu viens ?, 20:14"),
            text("Vous avez dit, Oui, vers 8h, 20:15, Distribu\u00E9"),
            button("Vous avez dit : J\u2019arrive, lun. 29 d\u00E9c. 20:16"),
            text("Vous avez dit Super"),
            text("You said, On my way, 8:17 PM, Read"),
            text("L\u00E9a Martin a dit \u00C0 demain"),
            text("Vous avez envoy\u00E9 un message, 20:18"),
            text("https://example.org", RowPlace.END),
            text("Il a dit quoi ?"),
        )
        val kept = MessageRows.of(shown, isReadOut = true).filterNotNull().drop(1)
        val said = listOf(
            "Tu viens ?", "Oui, vers 8h", "J\u2019arrive", "Super", "On my way", "\u00C0 demain", "https://example.org", "Il a dit quoi ?",
        )
        assertEquals(said, kept.map { it.text })
        val (start, end) = RowPlace.START to RowPlace.END
        assertEquals(listOf(start, end, end, end, end, start, end, start), kept.map { it.place })
        assertEquals(listOf("L\u00E9a Martin", "", "", "", "", "L\u00E9a Martin", "", ""), kept.map { it.sender })
        // Any other app shows what was written.
        assertEquals("Vous avez dit quoi ?", MessageRows.of(listOf(text("Vous avez dit quoi ?"))).single()?.text)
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

    private fun picture(note: String, place: RowPlace = RowPlace.START) = ShownRow(PageRowKind.PICTURE, note, place)

    private fun choice(text: String, chosen: Boolean = false) =
        ShownRow(if (chosen) PageRowKind.CHOSEN else PageRowKind.CHOICE, text, RowPlace.START)

    @Test fun picturesStayInTheConversation() {
        val shown = listOf(
            picture("612x408"),
            text("20:14 \u2713\u2713", RowPlace.END, small = true),
            text("Regarde \u00E7a"),
            text("20:15", small = true),
            picture("500x700", RowPlace.END),
        )
        val kept = MessageRows.of(shown).filterNotNull()
        assertEquals(listOf("612x408 20:14", "Regarde \u00E7a", "500x700"), kept.map { it.text })
        // The one shown again over its answer is left out, and the answer stays.
        val answered = listOf(text("L\u00E9a a r\u00E9pondu \u00E0 Tom", small = true), picture("200x200"), text("L\u00E9a, Superbe !"))
        assertEquals(listOf("Superbe !"), MessageRows.of(answered, setOf("L\u00E9a")).filterNotNull().map { it.text })
    }

    @Test fun aPictureIsKnownAgainUnderTheEdgeOfTheScreen() {
        assertEquals(PictureNote(612, 408, "20:14"), PictureNote.of("612x408 20:14"))
        assertEquals(PictureNote(612, 408), PictureNote.of(PictureNote(612, 408).toString()))
        assertEquals(null, PictureNote.of("Photo"))
        val cut = PhonePages.rowsOf(listOf(picture("612x120"), text("a"), text("b")))
        val whole = PhonePages.rowsOf(listOf(text("z"), picture("612x408 20:14"), text("a")))
        val talk = Talk().plus(cut).plus(whole, above = true)
        assertEquals(listOf("z", "612x408 20:14", "a", "b"), textsOf(talk))
        val other = PhonePages.rowsOf(listOf(picture("612x408 20:14"), picture("612x408 20:16")))
        assertEquals(2, Talk().plus(PhonePages.rowsOf(listOf(picture("612x408 20:14")))).plus(other).rows.size)
    }

    @Test fun thePollKeepsItsAnswersAndItsButtons() {
        val shown = listOf(
            text("On mange quoi ?"),
            choice("Pizza \u00B7 2"),
            choice("Sushi \u00B7 1"),
            button("Voir les votes"),
            button("Plus"),
        )
        val kept = MessageRows.of(shown).filterNotNull()
        assertEquals(listOf("On mange quoi ?", "Pizza \u00B7 2", "Sushi \u00B7 1", "Voir les votes"), kept.map { it.text })
        val before = Talk().plus(PhonePages.rowsOf(kept))
        val voted = PhonePages.rowsOf(listOf(kept[0], choice("Pizza \u00B7 3", chosen = true), kept[2], kept[3]))
        val after = before.plus(voted)
        assertEquals(before.turn, after.turn)
        assertEquals(PageRowKind.CHOSEN, after.rows[1].kind)
    }

    @Test fun theEndIsOnlyKnownOnceThePhoneCanGoNoFurther() {
        val start = Talk().plus(rows("a", "b", "c"))
        assertTrue(start.isAtEnd)
        assertFalse(start.isEndKnown)
        assertFalse(start.plus(rows("a", "b", "c")).isEndKnown)
        // The next page may have no row in common with the one before.
        val more = start.plus(rows("d", "e"), below = true)
        assertEquals(listOf("a", "b", "c", "d", "e"), textsOf(more))
        assertEquals(3 to 5, more.shownFrom to more.shownTo)
        assertEquals(1, more.turn)
        assertFalse(more.isEndKnown)
        val end = more.plus(rows("d", "e"), below = true)
        assertTrue(end.isEndKnown)
        // It stays known with the messages to come.
        assertTrue(end.plus(rows("e", "f")).isEndKnown)
        // Back down from older messages, there may be more under the last known one.
        val higher = start.plus(rows("x", "y", "a"), above = true)
        assertEquals(-2 to 1, higher.shownFrom to higher.shownTo)
        assertFalse(higher.plus(rows("a", "b", "c"), below = true).isEndKnown)
    }

    private fun news(vararg texts: String) = texts.mapIndexed { index, said -> ChatLine("0123abc$index", 1_000L + index, "L\u00E9a", said) }

    @Test fun theFirstUnreadMessageIsFound() {
        val talk = Talk().plus(PhonePages.rowsOf(listOf(text("ok"), text("Et toi ?", RowPlace.END), text("ok"), text("On y va"))))
        assertEquals(2, talk.firstUnread(news("ok", "On y va")))
        // A photo is told by its number only.
        assertEquals(3, talk.firstUnread(news("\uD83D\uDCF7 Photo")))
        assertEquals("more of it is needed", null, talk.firstUnread(news("Coucou", "Tu es l\u00E0 ?", "ok", "On y va")))
        assertEquals("nothing new", null, talk.firstUnread(emptyList()))
        val older = talk.plus(rows("Coucou", "Tu es l\u00E0 ?", "ok"), above = true)
        assertEquals(-2, older.firstUnread(news("Coucou", "Tu es l\u00E0 ?", "ok", "On y va")))
    }

    @Test fun theTitleOfTheAppTellsWhatIsUnread() {
        val shown = MessageRows.of(listOf(text("Hier soir"), text("2 messages non lus"), text("Salut"), text("\u00C7a va ?")))
        val talk = Talk().plus(PhonePages.rowsOf(shown.filterNotNull()))
        assertEquals(RowPlace.CENTER, talk.rows[1].place)
        assertEquals(2, talk.firstUnread(news("a", "b", "c", "d", "e")))
        // It counts the next ones too, and is still the same.
        val next = MessageRows.of(listOf(text("3 messages non lus"), text("Salut"), text("\u00C7a va ?"), text("Tu dors ?")))
        assertEquals(talk.turn, talk.plus(PhonePages.rowsOf(next.filterNotNull())).turn)
    }
}
