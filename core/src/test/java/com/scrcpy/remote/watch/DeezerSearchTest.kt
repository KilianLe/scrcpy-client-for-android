package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeezerSearchTest {
    private val answer = """{"data":[
        {"id":4032295241,"title":"des fleurs x stromae","type":"track","artist":{"id":4103977,"name":"Tove Lo"}},
        {"id":6297555,"title":"Alors on danse","type":"track","artist":{"id":310260,"name":"Stromae"}},
        {"id":3129949,"title":"La Foule","type":"track","artist":{"id":2908,"name":"Edith Piaf"}}
    ],"total":3}"""

    @Test fun aNameOpensTheArtist() {
        assertEquals(DeezerItem(DeezerItem.Kind.ARTIST, 310260), DeezerSearch.bestMatch("stromae", answer))
        assertEquals(DeezerItem(DeezerItem.Kind.ARTIST, 2908), DeezerSearch.bestMatch("Édith Piaf", answer))
    }

    @Test fun anythingElseOpensTheFirstTrack() {
        assertEquals(DeezerItem(DeezerItem.Kind.TRACK, 4032295241), DeezerSearch.bestMatch("des fleurs", answer))
    }

    @Test fun uselessAnswersGiveNothing() {
        for (text in listOf("", "<html>", "[]", "{}", """{"data":[]}""", """{"data":"x"}""",
            """{"error":{"code":4}}""", """{"data":[{"id":"../x"},{"id":-1},{"title":"no id"},7]}""")) {
            assertNull(text, DeezerSearch.bestMatch("stromae", text))
        }
    }

    @Test fun addressesOnlyCarryTheNumber() {
        val item = DeezerItem(DeezerItem.Kind.TRACK, 6297555)
        assertEquals("deezer://www.deezer.com/track/6297555?autoplay=true", item.appUrl())
        assertEquals("https://www.deezer.com/track/6297555", item.webUrl())
    }
}
