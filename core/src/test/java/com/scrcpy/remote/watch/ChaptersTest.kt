package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaptersTest {
    @Test fun chaptersAreReadHoweverTheyAreWritten() {
        val description = """
            Ma recette du pain. Merci aux 12:30 personnes !

            00:00 Introduction
            1:05 - La p\u00E2te (longue)
            [12:40] La cuisson
            \u2022 D\u00E9gustation : 1:02:03
            https://example.com
        """.trimIndent()
        assertEquals(
            listOf(
                LyricLine(0, "Introduction"),
                LyricLine(65_000, "La p\u00E2te (longue)"),
                LyricLine(760_000, "La cuisson"),
                LyricLine(3_723_000, "D\u00E9gustation"),
            ),
            Chapters.parse(description, 4_000_000),
        )
    }

    @Test fun afterTheEndThereIsNoChapter() {
        assertEquals(3, Chapters.parse("0:00 A\n1:00 B\n2:00 C\n9:00 D", 300_000).size)
    }

    @Test fun otherTimesAreNotChapters() {
        for (text in listOf("", "0:00 A\n1:00 B", "1:00 A\n2:00 B\n3:00 C", "Live at 20:30 on Monday")) {
            assertTrue(text, Chapters.parse(text, 0).isEmpty())
        }
    }

    @Test fun theVideoIsFoundByItsTitleAndLength() {
        val answer = """{"items":[
            {"snippet":{"title":"Le pain","description":"court"},"contentDetails":{"duration":"PT45S"}},
            {"snippet":{"title":"Le Pain !","description":"long"},"contentDetails":{"duration":"PT1H2M3S"}},
            {"snippet":{"title":"Sans dur\u00E9e"}}]}"""
        val videos = CatalogueAnswers.videos(answer)
        assertEquals(listOf(45_000L, 3_723_000L), videos.map { it.durationMs })
        assertEquals("long", CatalogueAnswers.playing(videos, "Le pain", 3_722_400)?.description)
        assertNull(CatalogueAnswers.playing(videos, "Le pain", 100_000))
        assertNull(CatalogueAnswers.playing(videos, "Le vin", 45_000))
    }
}
