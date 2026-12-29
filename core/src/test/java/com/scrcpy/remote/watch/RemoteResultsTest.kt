package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteResultsTest {
    private val cover = "https://cdn-images.dzcdn.net/images/cover/ab/56x56-000000-80-0-0.jpg"

    private fun found(kind: ResultKind, id: String, title: String) = FoundResult(RemoteResult(kind, id, title), null)

    @Test fun deezerTracksCarryTheirArtistAndCover() {
        val answer = """{"data":[{"id":6297555,"title":"Alors on danse","artist":{"id":310260,"name":"Stromae"},
            "album":{"cover_small":"$cover"}}]}"""
        assertEquals(
            listOf(FoundResult(RemoteResult(ResultKind.TRACK, "6297555", "Alors on danse", "Stromae"), cover)),
            CatalogueAnswers.deezer(ResultKind.TRACK, answer),
        )
    }

    @Test fun deezerArtistsAreReadByName() {
        val answer = """{"data":[{"id":310260,"name":"Stromae","picture_small":"$cover"}]}"""
        assertEquals(
            listOf(FoundResult(RemoteResult(ResultKind.ARTIST, "310260", "Stromae"), cover)),
            CatalogueAnswers.deezer(ResultKind.ARTIST, answer),
        )
    }

    @Test fun youTubeTitlesAreTurnedBackIntoText() {
        val answer = """{"items":[{"id":{"videoId":"abc_DEF-123"},"snippet":{"title":"L&#39;eau &amp; &quot;feu&quot;",
            "channelTitle":"A &amp; B","thumbnails":{"default":{"url":"https://i.ytimg.com/vi/abc_DEF-123/default.jpg"}}}}]}"""
        assertEquals(
            listOf(
                FoundResult(
                    RemoteResult(ResultKind.VIDEO, "abc_DEF-123", "L'eau & \"feu\"", "A & B"),
                    "https://i.ytimg.com/vi/abc_DEF-123/default.jpg",
                ),
            ),
            CatalogueAnswers.youTube(answer),
        )
    }

    @Test fun uselessAnswersGiveNothing() {
        for (text in listOf("", "<html>", "[]", "{}", """{"data":[]}""", """{"data":"x","items":7}""",
            """{"error":{"code":4}}""",
            """{"data":[{"id":"../x","title":"a"},{"id":-1,"title":"a"},{"id":5},{"id":5,"title":" "},7],
                "items":[{"id":{"videoId":"../../x"},"snippet":{"title":"a"}},{"id":{}}]}""")) {
            assertEquals(text, emptyList<FoundResult>(), CatalogueAnswers.deezer(ResultKind.TRACK, text))
            assertEquals(text, emptyList<FoundResult>(), CatalogueAnswers.youTube(text))
        }
    }

    @Test fun picturesOnlyComeFromTheServicesThemselves() {
        assertTrue(CatalogueAnswers.isPictureAddress(cover))
        for (url in listOf("http://i.ytimg.com/a.jpg", "https://dzcdn.net.example.com/a", "https://evil-dzcdn.net/a",
            "https://i.ytimg.com:8080/a", "https://i.ytimg.com@example.com/a", "file:///a", "not a url")) {
            assertFalse(url, CatalogueAnswers.isPictureAddress(url))
        }
        val answer = """{"data":[{"id":5,"title":"a","album":{"cover_small":"https://example.com/a.jpg"}}]}"""
        assertNull(CatalogueAnswers.deezer(ResultKind.TRACK, answer).single().pictureUrl)
    }

    @Test fun anArtistComesFirstOnlyWhenNamed() {
        val artists = listOf(found(ResultKind.ARTIST, "1", "Angèle"), found(ResultKind.ARTIST, "2", "Edith Piaf"))
        val tracks = listOf(found(ResultKind.TRACK, "3", "La Foule"))
        fun order(query: String) =
            CatalogueAnswers.arrange(query, artists, tracks, emptyList(), emptyList()).map { it.result.id }
        assertEquals(listOf("2", "3", "1"), order("Édith Piaf"))
        assertEquals(listOf("3", "1", "2"), order("la foule"))
    }

    @Test fun linksOnlyCarryTheId() {
        assertEquals("deezer://www.deezer.com/track/6297555?autoplay=true", ResultLinks.app(ResultKind.TRACK, "6297555"))
        assertEquals("https://www.deezer.com/artist/2908", ResultLinks.web(ResultKind.ARTIST, "2908"))
        assertEquals("https://www.youtube.com/watch?v=abc_DEF-123", ResultLinks.app(ResultKind.VIDEO, "abc_DEF-123"))
        assertEquals("https://www.youtube.com/watch?v=abc_DEF-123&t=754s", ResultLinks.video("abc_DEF-123", 754_900))
        assertEquals("https://www.youtube.com/watch?v=abc_DEF-123", ResultLinks.video("abc_DEF-123", 900))
        assertEquals("deezer://www.deezer.com/user/me/flow?autoplay=true", ResultLinks.app(DeezerMood.FLOW))
        assertTrue((DeezerMood.entries - DeezerMood.FLOW).all { Regex("playlist/[1-9][0-9]+").matches(it.path) })
    }

    @Test fun lyricsAreReadInTheOrderTheyAreSung() {
        val answer = """{"syncedLyrics":"[00:10.50] un\n[ti:x]\n[00:02.00][01:00.5] deux\n[00:20] \nsans temps"}"""
        assertEquals(
            listOf(LyricLine(2_000, "deux"), LyricLine(10_500, "un"), LyricLine(20_000, ""), LyricLine(60_500, "deux")),
            Lyrics.parse(answer),
        )
        for (text in listOf("", "{}", """{"syncedLyrics":null,"plainLyrics":"a"}""", """{"syncedLyrics":"a"}""")) {
            assertEquals(text, emptyList<LyricLine>(), Lyrics.parse(text))
        }
    }

    @Test fun theLineFollowsThePosition() {
        val lines = listOf(LyricLine(1_000, "a"), LyricLine(5_000, "b"))
        assertEquals(-1, Lyrics.indexAt(lines, 999))
        assertEquals(0, Lyrics.indexAt(lines, 1_000))
        assertEquals(1, Lyrics.indexAt(lines, 60_000))
    }

    @Test fun longLyricsStillFitInOneMessage() {
        val synced = (0 until 400).joinToString("\\n") { "[%02d:%02d.00] %s".format(it / 60, it % 60, "é".repeat(200)) }
        val lines = Lyrics.parse("""{"syncedLyrics":"$synced"}""")
        val reply = RemoteReply("0123456789abcdef", RemoteStatus.LYRICS, lyrics = lines)
        assertTrue(lines.isNotEmpty())
        assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
    }

    @Test fun aSuggestedVideoIsFoundAgainByItsTitle() {
        fun video(id: String, title: String) = FoundResult(RemoteResult(ResultKind.VIDEO, id, title), null)
        val long = "Une tr\u00E8s longue vid\u00E9o sur les trains de nuit en Europe"
        val found = listOf(video("aaaaaaaaaaa", "Trains"), video("bbbbbbbbbbb", "Les trains !"), video("ccccccccccc", long))
        assertEquals("bbbbbbbbbbb", CatalogueAnswers.called(found, "Les Trains"))
        assertEquals("ccccccccccc", CatalogueAnswers.called(found, long.take(45)))
        assertNull("too short to be a cut title", CatalogueAnswers.called(found, "Une"))
        assertNull(CatalogueAnswers.called(found, "!"))
    }
}
