package com.scrcpy.remote.watch

import com.scrcpy.remote.watch.ChatSearch.Door
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSearchTest {
    private var count = 0

    private fun row(text: String, place: RowPlace = RowPlace.WIDE, kind: PageRowKind = PageRowKind.BUTTON) =
        PageRow("%016x".format(count++), kind, text, place)

    @Test fun theSearchOfEachAppIsFound() {
        val searches = listOf(
            "Rechercher", "Search\u2026", "Demander \u00E0 Meta AI ou rechercher", "Ask Meta AI or Search", "Rechercher dans Messages",
        )
        for (name in searches) assertTrue(name, ChatSearch.isDoor(name, Door.SEARCH))
        for (name in listOf("D\u00E9marrer une discussion", "Start chat", "Nouvelle conversation", "New message")) {
            assertTrue(name, ChatSearch.isDoor(name, Door.NEW))
        }
        for (name in listOf("", "Menu", "L\u00E9a \u00B7 je recherche un appartement", "Nouveau groupe", "Researcher")) {
            assertFalse(name, ChatSearch.isDoor(name, Door.SEARCH) || ChatSearch.isDoor(name, Door.NEW))
        }
    }

    @Test fun signalIsSearchedThenAskedForItsContacts() {
        assertEquals(listOf(Door.SEARCH, Door.NEW), ChatSearch.doorsOf(ChatSearch.SIGNAL))
        assertEquals(listOf(Door.NEW, Door.SEARCH), ChatSearch.doorsOf(ChatSearch.GOOGLE_MESSAGES))
        assertEquals(listOf(Door.SEARCH), ChatSearch.doorsOf("com.whatsapp"))
        assertTrue(ChatSearch.isDoor("New chat", Door.NEW))
        assertTrue(ChatSearch.isCalled("L\u00E9a Martin \u00B7 Hier \u00B7 \u00C0 demain", "lea martin"))
        assertFalse(ChatSearch.isCalled("Famille \u00B7 Hier \u00B7 L\u00E9a Martin : on mange ?", "L\u00E9a Martin"))
    }

    @Test fun onlyTheButtonThatSendsTheTextIsPressed() {
        for (name in listOf("Envoyer", "Send", "Envoyer un message", "Envoyer le SMS", "Send encrypted message")) {
            assertTrue(name, ChatSearch.isSend(name))
        }
        val others = listOf(
            "", "Envoyer un J\u2019aime", "Send a like", "Envoyer un message vocal", "Envoyer de l'argent", "Envoy\u00E9", "Sender",
        )
        for (name in others) assertFalse(name, ChatSearch.isSend(name))
    }

    @Test fun aNameIsFoundWhateverItsAccentsAndItsOrder() {
        assertTrue(ChatSearch.matches("L\u00E9a Martin", "lea"))
        assertTrue(ChatSearch.matches("L\u00E9a Martin", "Martin L\u00E9a"))
        assertTrue(ChatSearch.matches("Jean-Pierre", "Pierre"))
        assertFalse(ChatSearch.matches("Azalea", "Lea"))
        assertFalse(ChatSearch.matches("L\u00E9a Martin", "L\u00E9a Durand"))
        assertFalse(ChatSearch.matches("L\u00E9a Martin", "\u2026"))
        assertTrue(ChatSearch.matches("L\u00E9a \u00B7 +33 6 00 00 00 01", "06 00 00 00 01"))
    }

    @Test fun peopleComeBeforeWhatOnlySpeaksOfThem() {
        val rows = listOf(
            row("Rechercher \u00AB L\u00E9a \u00BB", RowPlace.OUTSIDE),
            row("Demander \u00E0 Meta AI : L\u00E9a"),
            row("Discussions", kind = PageRowKind.TEXT),
            row("Famille \u00B7 Hier \u00B7 L\u00E9a : on mange ?"),
            row("Photo de profil de L\u00E9a Martin"),
            row("L\u00E9a Martin \u00B7 Hier \u00B7 \u00C0 demain"),
            row("Tom"),
            row("L\u00E9a Martin \u00B7 Hier \u00B7 \u00C0 demain"),
        )
        val found = ChatSearch.resultsIn(rows, "L\u00E9a")
        assertEquals(listOf(rows[5], rows[3]), found)
        assertEquals("L\u00E9a Martin", ChatSearch.nameIn(found.first().text, "L\u00E9a"))
        assertEquals("Famille", ChatSearch.nameIn(found.last().text, "L\u00E9a"))
        assertEquals("L\u00E9a Martin", ChatSearch.nameIn("L \u00B7 L\u00E9a Martin \u00B7 Mobile", "L\u00E9a"))
        assertEquals("L\u00E9a Martin", ChatSearch.nameIn("L\u00E9a Martin, En ligne", "L\u00E9a"))
    }

    @Test fun aMessageOnlyGoesToTheOneItIsFor() {
        val page = listOf(
            row("L\u00E9a Martin \u00B7 en ligne", RowPlace.OUTSIDE),
            row("Tom arrive", RowPlace.START, PageRowKind.TEXT),
            row("Tom", RowPlace.OUTSIDE, PageRowKind.FIELD),
        )
        assertTrue(ChatSearch.isWith(page, "L\u00E9a Martin"))
        assertFalse("part of a word", ChatSearch.isWith(page, "L\u00E9a Mart"))
        assertFalse("only in the messages or in the field", ChatSearch.isWith(page, "Tom"))
        assertFalse(ChatSearch.isWith(page, ""))
    }
}
