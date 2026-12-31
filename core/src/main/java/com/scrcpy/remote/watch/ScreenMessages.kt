package com.scrcpy.remote.watch

import java.util.Locale

/**
 * What the phone's screen says of a conversation that no notification does: what the user writes on
 * the phone, what comes while the conversation is open there, and what was said before.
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

    /** A notification may tell about a message before the screen shows it. */
    private const val JUST_TOLD_MS = 5_000L

    private const val MAX_TITLE = 60

    /** Digits that are enough for a number. */
    private const val MIN_NUMBER = 4

    /** For a photo that the user sent: it can only be seen on the phone's screen. */
    private const val PHOTO = "Photo"

    private val me = setOf("vous", "you")

    /** What apps write around the messages, without accents nor marks. */
    private val notice = Regex(
        "(envoye|distribue|remis|lu|sent|delivered|read|envoi en cours|sending|non envoye|not sent|sms|mms|rcs|texto|modifie|edited|" +
            "transfere|forwarded)( (a|at|le|par|via|as|hier|yesterday|aujourd hui|today|sms|mms|rcs|am|pm|h|\\d+))*|" +
            ".{0,60}(est en train d ecrire|is typing)|(appuyez|touchez) pour .{0,40}|tap to .{0,40}",
    )

    /** What is beside the name of a conversation, or written after it. */
    private val notTitle = Regex(
        "(retour|back|naviguer|navigate|revenir|remonter|acceder|aller|precedent|previous|haut|up|fermer|close|annuler|cancel|menu|plus|" +
            "more|autres|options|parametres|settings|appel|appeler|call|voice|vocal|audio|video|camera|photo|image|avatar|icone|icon|" +
            "contact|profil|profile|rechercher|search|info|infos|details|epingler|pin|nouveau|nouvelle|new|modifier|edit|selection|" +
            "traduire|translate|en ligne|online|actif|active|vu|last seen|sms|mms|rcs|chat|message|messages|discussion|conversation|" +
            "\\d{1,3}(?= [a-z]|$))( .*)?",
    )

    /** Said after the name by some apps, as "L\u00E9a Martin, En ligne". */
    private val presence = Regex(
        "(en ligne|online|actif|active|vu|last seen|appuye|double|touche|tap|info|detail|conversation|discussion|" +
            "profil|parametres|settings).*",
    )
    private val groupHint = Regex("\\b(groupe?|membres?|members?|participants?)\\b")

    fun isNotice(text: String): Boolean = notice.matches(ChatSearch.plain(text))

    /** The rows that are messages, at these [places] of the page, each with the number of the line it was found to be. */
    private class Match(val rows: List<PageRow>, val lines: List<Int?>, val weight: Int, val places: List<Int>)

    /**
     * Which of [chats] the page shows, or null in doubt. When it [isAtEnd] of the conversation, there may
     * be nothing left there of what is known: the whole name is then enough.
     */
    fun chatOf(rows: List<PageRow>, chats: List<Chat>, isAtEnd: Boolean = false): Chat? {
        if (!hasFieldUnder(rows)) return null
        val found = chats.map { it to match(rows, it.lines).weight }.filter { it.second > 0 }
        val titled = found.filter { (chat, _) -> rows.any { it.place == RowPlace.OUTSIDE && isTitle(it.text, chat.title) } }
        val sure = titled.ifEmpty { found.filter { it.second >= SURE_WITHOUT_TITLE } }
        if (sure.isNotEmpty() || !isAtEnd) return sure.singleOrNull()?.first
        val title = titleIn(rows) ?: return null
        return chats.filter { it.title.equals(title, ignoreCase = true) }.singleOrNull()
    }

    /** The name of a conversation that no notification has told about, once the user has written there. */
    fun newTitleIn(rows: List<PageRow>): String? {
        val isAnswered = rows.any { it.place == RowPlace.END && it.kind == PageRowKind.TEXT && !isNotice(it.text) }
        return if (isAnswered && hasFieldUnder(rows)) titleIn(rows) else null
    }

    private fun titleIn(rows: List<PageRow>): String? =
        titleAmong(rows.takeWhile { it.place == RowPlace.OUTSIDE }.filter { it.kind != PageRowKind.FIELD }.map { it.text })

    /** Whom the conversation is with, out of what is written [above] it. */
    fun titleAmong(above: List<String>): String? = above.map(::withoutPresence).firstOrNull { text ->
        val said = ChatSearch.plain(text)
        text.length <= MAX_TITLE && !notTitle.matches(said) && (said.any { it.isLetter() } || said.count { it.isDigit() } >= MIN_NUMBER)
    }

    private fun withoutPresence(text: String): String {
        val first = PhonePages.partsOf(text).first().trim()
        val at = first.indexOf(", ")
        return if (at > 0 && presence.matches(ChatSearch.plain(first.substring(at + 2)))) first.substring(0, at) else first
    }

    /**
     * Whether [chat] is with only one person, as far as the page tells: whatever the user did not write
     * is then from that person, even if the app does not say so.
     */
    fun isAlone(rows: List<PageRow>, chat: Chat): Boolean =
        chat.title.isNotEmpty() && chat.lines.all { it.sender.isEmpty() || it.sender == chat.title } &&
            rows.none { it.sender.isNotEmpty() && it.place == RowPlace.START && firstName(it.sender) != firstName(chat.title) } &&
            rows.takeWhile { it.place == RowPlace.OUTSIDE }.none { row ->
                row.text.count { it == ',' } > 1 || groupHint.containsMatchIn(ChatSearch.plain(row.text))
            }

    /** Who wrote [row] and what, or null when it is no message, or when it is not known whose it is. */
    private fun saidIn(row: PageRow, chat: Chat, isAlone: Boolean): Pair<String, String>? {
        val names = (chat.lines.map { it.sender } + chat.title).filter { it.isNotEmpty() }
        val isMine = row.place == RowPlace.END
        return when {
            row.kind == PageRowKind.PICTURE -> if (isMine) "" to PHOTO else null
            row.kind != PageRowKind.TEXT || isNotice(row.text) -> null
            isMine -> ("" to row.text).takeUnless { isQuote(row.text, chat.lines.filter { it.sender.isNotEmpty() }, names) }
            row.sender.isNotEmpty() -> (names.firstOrNull { firstName(it) == firstName(row.sender) } ?: row.sender) to row.text
            else -> (chat.title to row.text).takeIf { isAlone && !isQuote(row.text, chat.lines, names) }
        }
    }

    /**
     * What the page shows before the first message that [chat] has, for as many as there is [room] for:
     * a notification only tells the last ones.
     */
    fun olderIn(rows: List<PageRow>, chat: Chat, isAlone: Boolean, room: Int): List<ChatLine> {
        val match = match(rows, chat.lines)
        val first = match.lines.indexOfFirst { it != null }
        if (first <= 0 || match.lines[first] != 0) return emptyList()
        val before = match.rows.take(first).mapNotNull { saidIn(it, chat, isAlone) }.takeLast(room.coerceAtLeast(0))
        return before.mapIndexedNotNull { index, (sender, text) ->
            Chats.lineOf(chat.lines[0].atMs - (before.size - index), sender, text, hasPicture = false)
        }
    }

    /**
     * The messages of the page that [chat] does not have, with times that put them in their places:
     * the real ones are not on the screen. Those of others are only taken from an app that signs them,
     * or when the conversation [isAlone] with one person.
     */
    fun newIn(rows: List<PageRow>, chat: Chat, nowMs: Long, isAtEnd: Boolean = false, isAlone: Boolean = false): List<ChatLine> {
        val match = match(rows, chat.lines)
        if (isAtEnd && match.lines.all { it == null }) return allOf(match.rows, chat, nowMs, isAlone)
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
            val (sender, text) = saidIn(row, chat, isAlone) ?: return@forEachIndexed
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
            Chats.lineOf(atMs, sender, text, hasPicture = false)?.let { new += it }
        }
        return new
    }

    /** At the end of the conversation, where nothing is left of what was known: all of it came since. */
    private fun allOf(rows: List<PageRow>, chat: Chat, nowMs: Long, isAlone: Boolean): List<ChatLine> {
        val last = chat.lines.lastOrNull()?.atMs ?: 0
        if (nowMs - last < JUST_TOLD_MS) return emptyList()
        return rows.mapNotNull { saidIn(it, chat, isAlone) }
            .mapIndexedNotNull { index, (sender, text) -> Chats.lineOf(nowMs + index + 1, sender, text, hasPicture = false) }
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
            (said.length >= MIN_QUOTE && lines.any { MessageFinder.isSame(it.text, text) })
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
