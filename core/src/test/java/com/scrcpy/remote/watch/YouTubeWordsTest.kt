package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeWordsTest {
    @Test fun likeIsToldFromItsOpposite() {
        assertTrue(YouTubeWords.isLike("J\u2019aime"))
        assertTrue(YouTubeWords.isLike("Indiquer que j'aime cette vidéo, comme 1 234 autres personnes"))
        assertTrue(YouTubeWords.isLike("like this video along with 12,345 other people"))
        for (text in listOf("Je n'aime pas", "Dislike this video", "J'aime ce commentaire", "Unlikely story", "Partager")) {
            assertFalse(text, YouTubeWords.isLike(text))
        }
    }

    @Test fun savingIsToldFromHavingSaved() {
        assertTrue(YouTubeWords.isSave("Enregistrer dans une playlist"))
        assertTrue(YouTubeWords.isSave("Save"))
        assertFalse(YouTubeWords.isSave("Enregistrements"))
        assertFalse(YouTubeWords.isSavedForLater("Enregistrer dans À regarder plus tard"))
        assertFalse(YouTubeWords.isSavedForLater("Save to Watch later"))
        assertTrue(YouTubeWords.isSavedForLater("Enregistré dans À regarder plus tard"))
        assertTrue(YouTubeWords.isSavedForLater("Vidéo ajoutée à la playlist À regarder plus tard"))
        assertTrue(YouTubeWords.isSavedForLater("Saved to Watch later"))
        assertFalse(YouTubeWords.isSavedForLater("Enregistré dans Musique"))
    }

    @Test fun aVideoAlreadyThereIsNotTakenOut() {
        assertTrue(YouTubeWords.isRemoval("Supprimer de À regarder plus tard"))
        assertTrue(YouTubeWords.isRemoval("Remove from Watch later"))
        assertFalse(YouTubeWords.isRemoval("À regarder plus tard"))
        assertTrue(YouTubeWords.isOn("À regarder plus tard, sélectionnée"))
        assertTrue(YouTubeWords.isOn("Watch later, checked"))
        for (text in listOf("À regarder plus tard, non sélectionnée", "Watch later, not checked", "décochée", "unchecked")) {
            assertFalse(text, YouTubeWords.isOn(text))
        }
    }

    @Test fun reportsHideEverythingButTheNamesOfButtons() {
        assertEquals("Enregistrer xxxx À regarder plus tard".replace("À", "x"),
            YouTubeWords.masked("Enregistrer dans À regarder plus tard"))
        assertEquals("xx xxxxx xxxxxx, 00 x xxxx", YouTubeWords.masked("Ma vidéo privée, 12 k vues"))
    }
}
