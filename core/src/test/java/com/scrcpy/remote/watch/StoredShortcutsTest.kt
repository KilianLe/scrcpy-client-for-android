package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredShortcutsTest {
    private val defaults = StoredShortcuts.defaults

    @Test fun theListSurvivesStorage() {
        val list = defaults + StoredShortcut("app_1", ShortcutKind.APP, "Mes notes", "com.example.notes")
        assertEquals(list, StoredShortcuts.decode(StoredShortcuts.encode(list)))
        assertEquals(emptyList<StoredShortcut>(), StoredShortcuts.decode(StoredShortcuts.encode(emptyList())))
    }

    @Test fun damagedRowsAreLeftOut() {
        val text = listOf(
            "web\tWEB\t\tWeb",
            "nonsense",
            "x\tAPP\t\tNo package",
            "y\tAPP\tnot a package\tBad package",
            "z\tOTHER\tcom.example.z\tUnknown kind",
            "web\tWEB\t\tTwice",
        ).joinToString("\n")
        assertEquals(listOf("Web"), StoredShortcuts.decode(text).map { it.label })
    }

    @Test fun aKnownAppKeepsItsOwnShortcut() {
        assertSame(defaults.first(), StoredShortcuts.forApp(StoredShortcuts.YOUTUBE_PACKAGE, "YT") { "unused" })
        val other = StoredShortcuts.forApp("com.example.notes", " Mes\nnotes ") { "app_1" }
        assertEquals(StoredShortcut("app_1", ShortcutKind.APP, "Mes notes", "com.example.notes"), other)
    }

    @Test fun anAppIsAddedOnceAndTheListIsLimited() {
        assertSame(defaults, StoredShortcuts.add(defaults, defaults[2]))
        val notes = StoredShortcut("app_1", ShortcutKind.APP, "Notes", "com.example.notes")
        assertEquals(defaults + notes, StoredShortcuts.add(defaults, notes))
        val full = (1..WatchRemoteProtocol.MAX_SHORTCUTS).fold(emptyList<StoredShortcut>()) { list, number ->
            StoredShortcuts.add(list, notes.copy(id = "app_$number", packageName = "com.example.a$number"))
        }
        assertEquals(WatchRemoteProtocol.MAX_SHORTCUTS, full.size)
        assertSame(full, StoredShortcuts.add(full, notes.copy(id = "app_other", packageName = "com.example.other")))
        val single = listOf(notes)
        assertSame(single, StoredShortcuts.add(single, notes.copy(id = "app_2")))
    }

    @Test fun movingStopsAtTheEnds() {
        assertEquals(listOf("web", "youtube"), StoredShortcuts.move(defaults, "web", -1).take(2).map { it.id })
        assertSame(defaults, StoredShortcuts.move(defaults, "youtube", -1))
        assertSame(defaults, StoredShortcuts.move(defaults, "sncf", 1))
        assertSame(defaults, StoredShortcuts.move(defaults, "missing", 1))
    }

    @Test fun defaultsAreValid() {
        assertTrue(defaults.size <= WatchRemoteProtocol.MAX_SHORTCUTS)
        assertEquals(defaults, StoredShortcuts.decode(StoredShortcuts.encode(defaults)))
    }
}
