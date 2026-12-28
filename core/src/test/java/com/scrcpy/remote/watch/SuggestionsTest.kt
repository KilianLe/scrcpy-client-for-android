package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionsTest {
    @Test fun aVideoIsReadInEnglishAndInFrench() {
        val english = Suggestions.read(
            "How to bake - 4 minutes, 5 seconds - Go to channel - Kitchen - 2M views - 3 days ago - play video",
        )!!
        assertEquals("How to bake", english.title)
        assertEquals("Kitchen \u00B7 4 minutes, 5 seconds", english.subtitle)
        assertTrue(english.timed)

        val french = Suggestions.read(
            "Le pain \u2013 12 minutes \u2013 Acc\u00E9der \u00E0 la cha\u00EEne \u2013 Cuisine \u2013 1,2 M de vues \u2013 il y a 3 jours",
        )!!
        assertEquals("Le pain", french.title)
        assertEquals("Cuisine \u00B7 12 minutes", french.subtitle)
    }

    @Test fun aDashInATitleIsKept() {
        assertEquals(
            "Stromae - Alors on danse",
            Suggestions.read("Stromae - Alors on danse - 3 minutes - Go to channel - Stromae - 5M views")!!.title,
        )
    }

    @Test fun otherSeparatorsAreUnderstoodToo() {
        val read = Suggestions.read("Le pain, 12 minutes, Cuisine, 1 M de vues")!!
        assertEquals("Le pain", read.title)
        assertEquals("Cuisine \u00B7 12 minutes", read.subtitle)
    }

    @Test fun theChannelIsNotMistakenForTheViews() {
        assertEquals("Cuisine \u00B7 4:05", Suggestions.read("Le pain - 4:05 - Cuisine - 1,2 M de vues")!!.subtitle)
    }

    @Test fun whatHasNoLengthIsNotTimed() {
        assertFalse(Suggestions.read("Sponsored - Buy this - Learn more")!!.timed)
        assertFalse(Suggestions.read("Un jeu - Sponsoris\u00E9 - 100 M de t\u00E9l\u00E9chargements - Installer")!!.timed)
    }

    @Test fun aVideoWithOnlyItsViewsIsAVideo() {
        assertTrue(Suggestions.read("Le pain - Cuisine - 1,2 M de vues - il y a 3 jours")!!.timed)
        assertFalse(Suggestions.read("Le pain, 1,2 M de vues, lire le Short")!!.timed)
        assertFalse(Suggestions.read("Le pain - 0:30 - Sponsoris\u00E9 - Cuisine - 2 k vues")!!.timed)
    }

    @Test fun buttonsAreNotVideos() {
        for (text in listOf("", "Home", "Search", "Action menu", "Subscriptions - new content")) {
            assertNull(text, Suggestions.read(text))
        }
    }

    @Test fun aVideoKeepsItsIdWhileItsViewsGrow() {
        fun read(views: String, title: String = "Le pain") =
            Suggestions.read("$title - 12 minutes - Go to channel - Cuisine - $views - 1 day ago")!!.id
        assertEquals(read("10 views"), read("12 views"))
        assertNotEquals(read("10 views"), read("10 views", title = "Le vin"))
        assertTrue(ResultKind.SUGGESTION.isValidId(read("10 views")))
    }
}
