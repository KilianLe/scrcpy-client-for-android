package com.scrcpy.remote.watch

import com.scrcpy.remote.watch.ClaudeList.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeListTest {
    private var count = 0

    private fun row(text: String, place: RowPlace = RowPlace.WIDE, kind: PageRowKind = PageRowKind.BUTTON) =
        PageRow("%016x".format(count++), kind, text, place)

    private fun title(text: String) = row(text, RowPlace.OUTSIDE, PageRowKind.TEXT)

    private val menu = listOf(
        row("Nouvelle discussion"), row("Discussions"), row("Projets"), row("Artefacts"), row("Code"),
        row("R\u00E9cents", RowPlace.START, PageRowKind.TEXT),
        row("Recette de cr\u00EApes"), row("Nouvelle cuisine \u00B7 Hier"), row("Projet de vacances"),
    )

    @Test fun thePagesOfTheMenuAreNoConversations() {
        assertEquals(listOf("Recette de cr\u00EApes", "Nouvelle cuisine \u00B7 Hier", "Projet de vacances"),
            ClaudeList.conversationsIn(menu).map { it.text })
        assertTrue(ClaudeList.isList(menu, ClaudePage.CHAT))
        assertEquals("Recette de cr\u00EApes", PhonePages.latestIn(menu).first().text)
        assertFalse("pages only", ClaudeList.isList(menu.take(5), ClaudePage.CHAT))
    }

    @Test fun theSessionsAreNotTheConversations() {
        val sessions = listOf(title("Code"), row("Montre \u00B7 En cours"), row("Site \u00B7 Termin\u00E9"))
        assertTrue(ClaudeList.isList(sessions, ClaudePage.CODE))
        assertFalse(ClaudeList.isList(sessions, ClaudePage.CHAT))
        assertTrue(ClaudeList.isList(listOf(title("Discussions")) + sessions.drop(1), ClaudePage.CHAT))
    }

    @Test fun theMenuLeadsToTheList() {
        val named = Spot("Ouvrir le menu", 2, 5, 12, 6)
        val nameless = Spot("", 2, 5, 12, 6)
        val new = Spot("Nouvelle discussion", 85, 5, 12, 6)
        val back = Spot("Retour", 2, 5, 12, 6)
        val send = Spot("", 85, 90, 12, 6)
        assertEquals(named, ClaudeList.wayIn(listOf(new, send, named), ClaudePage.CHAT, emptySet()))
        assertEquals(nameless, ClaudeList.wayIn(listOf(new, send, nameless), ClaudePage.CHAT, emptySet()))
        assertEquals(back, ClaudeList.wayIn(listOf(send, back), ClaudePage.CODE, emptySet()))
        assertNull(ClaudeList.wayIn(listOf(new, send), ClaudePage.CHAT, emptySet()))
        assertNull("only once", ClaudeList.wayIn(listOf(named), ClaudePage.CHAT, setOf(named)))
    }

    @Test fun thePageOfTheMenuComesBeforeItsButton() {
        val button = Spot("Menu", 2, 5, 12, 6)
        val chats = Spot("Chats", 4, 30, 70, 6)
        val code = Spot("Code", 4, 40, 70, 6)
        assertEquals(chats, ClaudeList.wayIn(listOf(button, code, chats), ClaudePage.CHAT, emptySet()))
        assertEquals(code, ClaudeList.wayIn(listOf(button, chats, code), ClaudePage.CODE, emptySet()))
    }
}
