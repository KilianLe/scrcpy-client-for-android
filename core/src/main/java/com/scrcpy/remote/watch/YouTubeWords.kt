package com.scrcpy.remote.watch

import java.util.Locale

/**
 * How YouTube names the buttons the watch can press, in French and in English. Nothing else tells
 * them apart: most have no identifier, and their place changes. In another language they are not
 * found, and the watch says so.
 */
object YouTubeWords {
    private const val MAX_LENGTH = 160
    private val like = Regex("(?<!\\p{L})(j'aime|like)(?!\\p{L})")
    private val notLike = Regex("n'aime|dislike|comment")
    private val save = Regex("^(enregistrer|enregistrée?|saved?)(?!\\p{L})")
    private val later = Regex("regarder plus tard|watch later")
    private val saved = Regex("(?<!\\p{L})(enregistrée?|ajoutée?|saved|added)(?!\\p{L})")
    private val removal = Regex("^(supprimer|retirer|remove)(?!\\p{L})")
    private val change = Regex("^(modifier|change)$")
    private val on = Regex("(?<!\\p{L}|non |not )(sélectionnée?|cochée?|selected|checked)(?!\\p{L})")

    fun isLike(text: String): Boolean = plain(text).let { like in it && notLike !in it }

    fun isSave(text: String): Boolean = save in plain(text)

    /** The list itself, whatever is said about it. */
    fun isWatchLater(text: String): Boolean = later in plain(text)

    /** Tells that the video is now in the list. */
    fun isSavedForLater(text: String): Boolean = plain(text).let { later in it && saved in it }

    /** Offered instead of adding a video that the list already has. */
    fun isRemoval(text: String): Boolean = removal in plain(text)

    /** The button to choose another list than the one YouTube has just used. */
    fun isChange(text: String): Boolean = change.matches(plain(text))

    fun isOn(text: String): Boolean = on in plain(text)

    private val known = setOf(
        "enregistrer", "enregistré", "enregistrée", "regarder", "plus", "tard", "playlist", "modifier", "partager",
        "aime", "menu", "options", "save", "saved", "watch", "later", "like", "share", "change", "action",
    )

    /** [text] for a report: only the names of buttons stay readable, never a title or a channel. */
    fun masked(text: String): String = text.replace(Regex("\\p{L}+")) { word ->
        if (word.value.lowercase(Locale.ROOT) in known) word.value else "x".repeat(word.value.length)
    }.replace(Regex("\\d"), "0")

    private fun plain(text: String): String =
        text.take(MAX_LENGTH).trim().lowercase(Locale.ROOT).replace('\u2019', '\'').replace('\u00A0', ' ')
}
