package com.scrcpy.remote.watch

import java.text.Normalizer
import java.util.Locale

/**
 * Finds somebody to write to in an app of messages, which shares neither its conversations nor its
 * contacts: with its own search, as a finger would. The names of the buttons are those of the apps in
 * French and in English.
 */
object ChatSearch {
    /** What leads to a field where a name can be written. */
    enum class Door {
        SEARCH,

        /** A new conversation, whose field also knows the contacts that were never written to. */
        NEW,
    }

    const val GOOGLE_MESSAGES = "com.google.android.apps.messaging"
    const val SIGNAL = "org.thoughtcrime.securesms"
    private const val MAX_FOUND = 12

    /** Digits that are enough for a number. */
    private const val MIN_NUMBER = 6

    /** An app may show the first letters of a name before it. */
    private const val MAX_INITIALS = 2

    private val search = Regex(
        "(re)?chercher?( .{0,40})?|search( .{0,40})?|(demander|ask) .{0,30}(rechercher|search)( .{0,20})?",
    )
    private val new = Regex(
        "(demarrer|commencer|nouveau|nouvelle|start|new|compose|rediger|ecrire)( .{0,14})? (discussion|conversation|message|chat)s?",
    )

    /** Beside a result, or something else to do with what was written. */
    private val action = Regex(
        "(rechercher|chercher|search|demander|ask|voir|view|see|appeler|appel|call|photo|image|avatar|profil|profile|effacer|clear|" +
            "supprimer|delete|remove|retirer|info|infos|details|retour|back|creer|create|ajouter|add|inviter|invite|story)( .*)?",
    )
    private val send = Regex("(envoyer|send)( .{0,40})?")
    private val sendOther = Regex(
        "\\b(aime|like|pouce|thumbs?|vocal|voice|audio|photo|image|picture|video|argent|money|paiement|payment|position|location|" +
            "emoji|sticker|autocollant|gif|tard|later|programmer|schedule)\\b",
    )

    /** In the order they are to be tried. */
    fun doorsOf(packageName: String): List<Door> = when (packageName) {
        GOOGLE_MESSAGES -> listOf(Door.NEW, Door.SEARCH)
        // Its search only knows those who were written to before.
        SIGNAL -> listOf(Door.SEARCH, Door.NEW)
        else -> listOf(Door.SEARCH)
    }

    fun isDoor(name: String, door: Door): Boolean = (if (door == Door.SEARCH) search else new).matches(plain(name))

    /** Whether a button sends what was written, and not a like or a voice message. */
    fun isSend(name: String): Boolean = plain(name).let { send.matches(it) && !sendOther.containsMatchIn(it) }

    /** Whether every word of [query] starts one of [text], whatever the accents, or whether it has that number. */
    fun matches(text: String, query: String): Boolean {
        val number = query.filter { it.isDigit() }
        if (number.length >= MIN_NUMBER && query.none { it.isLetter() }) {
            // After the code of a country, a number has no zero.
            return text.filter { it.isDigit() }.contains(number.trimStart('0'))
        }
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        val said = " " + plain(text)
        return words.isNotEmpty() && words.all { " $it" in said }
    }

    /** The rows of a search that are people or conversations, those called [query] before those that only speak of it. */
    fun resultsIn(rows: List<PageRow>, query: String): List<PageRow> {
        val found = rows.filter { it.kind == PageRowKind.BUTTON && !action.matches(plain(it.text)) && matches(it.text, query) }
            .distinctBy { it.text }
        val (named, others) = found.partition { matches(nameIn(it.text, query), query) }
        return (named + others).take(MAX_FOUND)
    }

    /** Whose row it is, out of all that it says. */
    fun nameIn(text: String, query: String): String {
        val parts = PhonePages.partsOf(text).map { it.substringBefore(", ").trim() }.filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: return text
        return if (first.length > MAX_INITIALS) first else parts.firstOrNull { matches(it, query) } ?: first
    }

    /** Whether a row of the results is the one of [name], and not only about it. */
    fun isCalled(text: String, name: String): Boolean = plain(nameIn(text, name)) == plain(name)

    /** Whether the page around the messages of [rows] says that they are with [name]. */
    fun isWith(rows: List<PageRow>, name: String): Boolean {
        val wanted = plain(name)
        return wanted.isNotEmpty() && rows.any { row ->
            row.place == RowPlace.OUTSIDE && row.kind != PageRowKind.FIELD && " $wanted " in " ${plain(row.text)} "
        }
    }

    private val marks = Regex("\\p{Mn}+")
    private val between = Regex("[^\\p{L}\\p{N}]+")

    /** In small letters, without accents nor marks. */
    internal fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(marks, "").lowercase(Locale.ROOT).replace(between, " ").trim()
}
