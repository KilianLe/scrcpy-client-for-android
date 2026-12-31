package com.scrcpy.remote.watch

import java.util.Locale

/**
 * What the phone's screen says of a conversation that no notification does: what the user writes on
 * the phone, and what comes while the conversation is open there.
 */
object ScreenMessages {
    /** A line that is found again, by how surely it is the same one. */
    private const val SURE = 4
    private const val PICTURE = 2
    private const val DOUBTFUL = 1

    /** For a conversation whose name is not on the screen. */
    private const val SURE_WITHOUT_TITLE = 2 * SURE

    /** Shorter messages are said again and again. */
    private const val MIN_SURE = 4

    /** Long enough for the user not to have written by chance what somebody else did. */
    private const val MIN_QUOTE = 12

    private val me = setOf("vous", "you")

    /** The rows that are messages, at these [places] of the page, each with the number of the line it was found to be. */
    private class Match(val rows: List<PageRow>, val lines: List<Int?>, val weight: Int, val places: List<Int>)

    /** Which of [chats] the page shows, or null in doubt. */
    fun chatOf(rows: List<PageRow>, chats: List<Chat>): Chat? {
        if (!hasFieldUnder(rows)) return null
        val found = chats.map { it to match(rows, it.lines).weight }.filter { it.second > 0 }
        val titled = found.filter { (chat, _) -> rows.any { it.place == RowPlace.OUTSIDE && isTitle(it.text, chat.title) } }
        return titled.ifEmpty { found.filter { it.second >= SURE_WITHOUT_TITLE } }.singleOrNull()?.first
    }

    /**
     * The messages of the page that [chat] does not have, with times that put them in their places:
     * the real ones are not on the screen. Those of others are only taken from an app that signs them.
     */
    fun newIn(rows: List<PageRow>, chat: Chat, nowMs: Long): List<ChatLine> {
        val match = match(rows, chat.lines)
        val names = (chat.lines.map { it.sender } + chat.title).filter { it.isNotEmpty() }
        val new = mutableListOf<ChatLine>()
        var last: Int? = null
        var added = 0L
        match.rows.forEachIndexed { index, row ->
            val line = match.lines[index]
            if (line != null) {
                last = line
                added = 0
                return@forEachIndexed
            }
            // Where what comes before the first known message belongs is not known.
            val at = last ?: return@forEachIndexed
            val before = chat.lines[at]
            val sender = when {
                row.kind != PageRowKind.TEXT -> null
                row.place == RowPlace.END -> "".takeUnless { isQuote(row.text, chat.lines, names) }
                row.sender.isEmpty() -> null
                else -> names.firstOrNull { firstName(it) == firstName(row.sender) } ?: row.sender
            } ?: return@forEachIndexed
            // It may be one of those that were not found there, edited since or written in another way.
            val end = match.lines.drop(index + 1).firstOrNull { it != null } ?: chat.lines.size
            if (chat.lines.subList(at + 1, end).any { it.sender == sender }) return@forEachIndexed
            added++
            val next = chat.lines.getOrNull(at + 1)
            val atMs = if (next == null) {
                maxOf(nowMs, before.atMs) + added
            } else {
                minOf(before.atMs + added, next.atMs - 1).coerceAtLeast(before.atMs)
            }
            Chats.lineOf(atMs, sender, row.text, hasPicture = false)?.let { new += it }
        }
        return new
    }

    /**
     * What the user wrote that the page does not show, for an app that says it in a way not known here:
     * by the place in [rows] of what each comes after.
     */
    fun unseen(rows: List<PageRow>, lines: List<ChatLine>): Map<Int, List<ChatLine>> {
        val match = match(rows, lines)
        val missing = lines.indices.filter { lines[it].sender.isEmpty() && lines[it].text.isNotEmpty() && it !in match.lines }
        return missing.mapNotNull { number ->
            val before = match.lines.indexOfLast { it != null && it < number }
            if (before < 0) return@mapNotNull null
            val isLast = match.lines.none { it != null && it > number }
            (if (isLast) rows.lastIndex else match.places[before]) to lines[number]
        }.groupBy({ it.first }, { it.second })
    }

    /** [known] with the real time of the lines that were only [seen] on the screen, once a notification tells it. */
    fun settled(known: List<ChatLine>, seen: Set<String>, told: List<ChatLine>): List<ChatLine> {
        val left = told.filterTo(mutableListOf()) { line -> known.none { it.id == line.id } }
        return known.map { line ->
            val real = left.takeIf { line.id in seen }?.firstOrNull { it.sender == line.sender && MessageFinder.isSame(it.text, line.text) }
                ?: return@map line
            left -= real
            real.copy(reaction = line.reaction)
        }
    }

    /** The conversation has its field under it, where the list of all of them has a search over it. */
    private fun hasFieldUnder(rows: List<PageRow>): Boolean {
        val last = rows.indexOfLast { it.place != RowPlace.OUTSIDE }
        return last >= 0 && rows.indexOfLast { it.kind == PageRowKind.FIELD } > last
    }

    /** Some apps say more after the name, as "Léa Martin, En ligne". */
    private fun isTitle(text: String, title: String): Boolean =
        title.isNotEmpty() && text.startsWith(title, ignoreCase = true) && text.getOrNull(title.length)?.isLetterOrDigit() != true

    /** An answer may show again, inside it, the message it is about and who wrote it. */
    private fun isQuote(text: String, lines: List<ChatLine>, names: List<String>): Boolean {
        val said = text.trim().lowercase(Locale.ROOT)
        return said in me || names.any { it.equals(said, ignoreCase = true) } ||
            (said.length >= MIN_QUOTE && lines.any { it.sender.isNotEmpty() && MessageFinder.isSame(it.text, text) })
    }

    private fun firstName(name: String) = name.trim().substringBefore(' ').lowercase(Locale.ROOT)

    /** Zero when they are not the same message. */
    private fun weightOf(row: PageRow, line: ChatLine): Int {
        val isMine = row.place == RowPlace.END
        if (isMine != line.sender.isEmpty()) return 0
        if (!isMine && row.sender.isNotEmpty() && firstName(row.sender) != firstName(line.sender)) return 0
        if (row.kind == PageRowKind.PICTURE) {
            // The notification only says that there is one: "A envoyé une photo."
            return if (line.text.isEmpty() || PhonePages.isPictureName(line.text)) PICTURE else 0
        }
        // An app may add how far it went: "J'arrive, Envoyé".
        val isSame = if (!isMine) {
            MessageFinder.shows(row.text, line.text)
        } else {
            MessageFinder.isSame(row.text, line.text) || row.text.startsWith(line.text + ", ")
        }
        return if (!isSame) 0 else if (line.text.length >= MIN_SURE) SURE else DOUBTFUL
    }

    /** The surest way to find [lines] in the page without changing their order. */
    private fun match(page: List<PageRow>, lines: List<ChatLine>): Match {
        val places = page.indices.filter { index ->
            val row = page[index]
            (row.place == RowPlace.START || row.place == RowPlace.END) &&
                (row.kind == PageRowKind.TEXT || row.kind == PageRowKind.PICTURE)
        }
        val rows = places.map { page[it] }
        val weights = rows.map { row -> lines.map { weightOf(row, it) } }
        // The best that can be done from each row and each line on.
        val best = Array(rows.size + 1) { IntArray(lines.size + 1) }
        for (row in rows.indices.reversed()) {
            for (line in lines.indices.reversed()) {
                val weight = weights[row][line]
                val both = if (weight > 0) weight + best[row + 1][line + 1] else 0
                best[row][line] = maxOf(both, best[row + 1][line], best[row][line + 1])
            }
        }
        val found = arrayOfNulls<Int>(rows.size)
        var row = 0
        var line = 0
        while (row < rows.size && line < lines.size) {
            when (best[row][line]) {
                // The latest of the ways that are as good: a conversation is mostly read at its end.
                best[row][line + 1] -> line++
                best[row + 1][line] -> row++
                else -> found[row++] = line++
            }
        }
        return Match(rows, found.toList(), best[0][0], places)
    }
}
