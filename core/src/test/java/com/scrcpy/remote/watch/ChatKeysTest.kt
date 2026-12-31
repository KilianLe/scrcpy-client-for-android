package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatKeysTest {
    private fun key(title: String, isGroup: Boolean?, shortcut: String?, notification: String, vararg lines: String) =
        ChatKey(title, isGroup, setOfNotNull(shortcut), notification, lines.toSet())

    @Test fun theCountOfMessagesIsNoPartOfTheTitle() {
        assertEquals("La familia", ChatKeys.titleOf("La familia (2 messages)"))
        assertEquals("La familia", ChatKeys.titleOf("La familia (3 nouveaux messages): L\u00E9a"))
        assertEquals("Nouvel an (27)", ChatKeys.titleOf("Nouvel an (27)"))
    }

    @Test fun oneConversationKeepsItsIdWhateverItsNotificationSays() {
        val known = mapOf("a" to key("Nouvel an", true, "s1", "n1"), "b" to key("Tom", false, "s2", "n2"))
        assertEquals("a", ChatKeys.find(key("Autre titre", true, "s1", "n9"), known))
        assertEquals("a", ChatKeys.find(key("nouvel an", true, "s9", "n9"), known))
        assertEquals("a", ChatKeys.find(key("Nouvel an", null, null, "n9"), known))
        assertEquals("b", ChatKeys.find(key("Tom", false, null, "n9"), known))
        assertEquals("b", ChatKeys.find(key("Tom", false, "s9", "n2"), known))
        assertEquals("b", ChatKeys.find(key("Tom", false, "s9", "n9", "x"), known + ("b" to key("Tom", false, "s2", "n2", "x"))))
    }

    @Test fun peopleWithOneNameStayApart() {
        val known = mapOf("b" to key("Tom", false, "s2", "n2"))
        assertNull(ChatKeys.find(key("Tom", false, "s9", "n9"), known))
        assertNull("a group and a person", ChatKeys.find(key("Tom", true, null, "n9"), known))
        assertNull("a group without a name", ChatKeys.find(key("", true, "s9", "n9"), mapOf("c" to key("", true, "s1", "n1"))))
        val two = known + ("d" to key("Tom", false, "s3", "n3"))
        assertNull("which of the two is not known", ChatKeys.find(key("Tom", false, null, "n9"), two))
    }

    @Test fun oneNotificationMayBeUsedForSeveralConversations() {
        val known = mapOf("a" to key("L\u00E9a", false, "s1", "n1"))
        assertNull(ChatKeys.find(key("Tom", false, "s2", "n1"), known))
        assertEquals("a", ChatKeys.find(key("Tom", null, null, "n1"), mapOf("a" to key("L\u00E9a", null, null, "n1"))))
    }
}
