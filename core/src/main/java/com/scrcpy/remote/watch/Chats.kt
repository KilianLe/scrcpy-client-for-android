package com.scrcpy.remote.watch

import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/** The reactions Messenger proposes for a message, in its order. */
enum class Reaction(val emoji: String) {
    HEART("\u2764\uFE0F"),
    LAUGH("\uD83D\uDE06"),
    WOW("\uD83D\uDE2E"),
    SAD("\uD83D\uDE22"),
    ANGRY("\uD83D\uDE21"),
    LIKE("\uD83D\uDC4D"),
}

/** One message, as a notification gave it. [sender] is empty for what the user wrote. */
data class ChatLine(
    val id: String,
    val atMs: Long,
    val sender: String,
    val text: String,
    val hasPicture: Boolean = false,
    /** Put from the watch; the ones put elsewhere are not known. */
    val reaction: Reaction? = null,
)

data class Chat(
    val id: String,
    /** The name of the app it comes from. */
    val app: String,
    val title: String,
    val unread: Int,
    val canReply: Boolean,
    val canReact: Boolean,
    /** The oldest first. In a list of conversations, only the last one. */
    val lines: List<ChatLine>,
    /** Its app can be told that it was read without opening it. */
    val canMarkRead: Boolean = false,
    /** All of it comes from Beeper: the phone does not have to show it for it to be read. */
    val isWhole: Boolean = false,
)

/** Conversations put together from notifications, and their form in messages between phone and watch. */
object Chats {
    const val MAX_CHATS = 20
    const val MAX_LINES = 40

    /** An answer given from the watch may come back later in a notification, with another time. */
    private const val ECHO_MS = 5 * 60_000L

    private const val HEADER_FIELDS = 8
    private const val LINE_FIELDS = 6
    private val idPattern = Regex("[0-9a-f]{16}")
    private val lineIdPattern = Regex("[0-9a-f]{8}")
    private val countPattern = Regex("[0-9]{1,3}")

    fun isValidId(id: String): Boolean = idPattern.matches(id)

    fun isValidLineId(id: String): Boolean = lineIdPattern.matches(id)

    /** Always the same for the same conversation, and tells nothing about it. */
    fun idOf(key: String): String = hash(key, 16)

    /** Null when there is nothing to show of it. */
    fun lineOf(atMs: Long, sender: String?, text: String?, hasPicture: Boolean): ChatLine? {
        val from = WatchRemoteProtocol.cleanMediaText(sender)
        val said = text?.let(WatchRemoteProtocol::cleanMessage).orEmpty()
        if (said.isEmpty() && !hasPicture) return null
        return ChatLine(hash("$atMs\n$from\n$said", 8), atMs.coerceAtLeast(0), from, said, hasPicture)
    }

    /**
     * [known] with what a notification adds to it: each one only repeats the last messages. One that
     * was edited takes the place of what it said before, and one taken back goes away.
     */
    fun merged(known: List<ChatLine>, told: List<ChatLine>): List<ChatLine> {
        val kept = known.filterNot { isGone(it, told) }.map { line ->
            if (told.any { it.id == line.id && it.hasPicture }) line.copy(hasPicture = true) else line
        }
        val new = told.distinctBy { it.id }.filter { line -> known.none { it.id == line.id || isEcho(it, line) } }
            .map { line -> known.firstOrNull { isBefore(it, line, told) }?.let { line.copy(reaction = it.reaction) } ?: line }
        return (kept + new).sortedBy { it.atMs }.takeLast(MAX_LINES)
    }

    /** How many messages of [told] are news: neither known, nor an edit, nor before the user's own last answer. */
    fun countNew(known: List<ChatLine>, told: List<ChatLine>): Int =
        merged(known, told).takeLastWhile { it.sender.isNotEmpty() }
            .count { line -> known.none { it.id == line.id || isBefore(it, line, told) } }

    /** Whether [old] is what [line] said before it was edited: its time stays the same. */
    private fun isBefore(old: ChatLine, line: ChatLine, told: List<ChatLine>): Boolean =
        old.atMs == line.atMs && old.sender == line.sender && told.none { it.id == old.id }

    /** A notification repeats messages without a gap: one missing among them is no longer in the conversation. */
    private fun isGone(line: ChatLine, told: List<ChatLine>): Boolean {
        if (told.isEmpty() || told.any { it.id == line.id }) return false
        val isInside = line.atMs > told.minOf { it.atMs } && line.atMs < told.maxOf { it.atMs }
        // The user's own answers may have another time in the notification, or not be in it at all.
        return told.any { isBefore(line, it, told) } || (isInside && line.sender.isNotEmpty())
    }

    private fun isEcho(known: ChatLine, told: ChatLine): Boolean =
        known.sender.isEmpty() && told.sender.isEmpty() && known.text == told.text &&
            abs(known.atMs - told.atMs) < ECHO_MS

    internal fun formatHeader(chat: Chat): String = listOf(
        chat.id,
        WatchRemoteProtocol.cleanMediaText(chat.app),
        WatchRemoteProtocol.cleanMediaText(chat.title),
        chat.unread.coerceIn(0, 999).toString(),
        flag(chat.canReply),
        flag(chat.canReact),
        flag(chat.canMarkRead),
        flag(chat.isWhole),
    ).joinToString("\t")

    internal fun formatLine(line: ChatLine): String = listOf(
        line.id,
        line.atMs.toString(),
        WatchRemoteProtocol.cleanMediaText(line.sender),
        WatchRemoteProtocol.cleanMessage(line.text).orEmpty(),
        flag(line.hasPicture),
        line.reaction?.name.orEmpty(),
    ).joinToString("\t")

    /** The conversation with the start of its last message, on one row. */
    internal fun formatSummary(chat: Chat): String? {
        val last = chat.lines.lastOrNull() ?: return null
        return formatHeader(chat) + "\t" + formatLine(last.copy(text = WatchRemoteProtocol.cleanMediaText(last.text)))
    }

    internal fun parseSummary(row: String): Chat? {
        val fields = row.split('\t')
        if (fields.size != HEADER_FIELDS + LINE_FIELDS) return null
        val line = parseLine(fields.drop(HEADER_FIELDS)) ?: return null
        return parseHeader(fields.take(HEADER_FIELDS))?.copy(lines = listOf(line))
    }

    internal fun parseChat(rows: List<String>): Chat? {
        if (rows.isEmpty() || rows.size > MAX_LINES + 1) return null
        val chat = parseHeader(rows.first().split('\t')) ?: return null
        return chat.copy(lines = rows.drop(1).map { parseLine(it.split('\t')) ?: return null })
    }

    private fun parseHeader(fields: List<String>): Chat? {
        if (fields.size != HEADER_FIELDS) return null
        val (id, app, title, unread, canReply) = fields
        if (!isValidId(id) || !countPattern.matches(unread)) return null
        if (WatchRemoteProtocol.cleanMediaText(app) != app || WatchRemoteProtocol.cleanMediaText(title) != title) return null
        return Chat(
            id,
            app,
            title,
            unread.toInt(),
            canReply = parseFlag(canReply) ?: return null,
            canReact = parseFlag(fields[5]) ?: return null,
            lines = emptyList(),
            canMarkRead = parseFlag(fields[6]) ?: return null,
            isWhole = parseFlag(fields[7]) ?: return null,
        )
    }

    private fun parseLine(fields: List<String>): ChatLine? {
        if (fields.size != LINE_FIELDS) return null
        val (id, atMs, sender, text, picture) = fields
        if (!isValidLineId(id) || WatchRemoteProtocol.cleanMediaText(sender) != sender) return null
        if (WatchRemoteProtocol.cleanMessage(text).orEmpty() != text) return null
        val reaction = if (fields[5].isEmpty()) null else reaction(fields[5]) ?: return null
        val time = atMs.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return ChatLine(id, time, sender, text, parseFlag(picture) ?: return null, reaction)
    }

    internal fun reaction(name: String): Reaction? = Reaction.entries.firstOrNull { it.name == name }

    private fun flag(value: Boolean): String = if (value) "1" else "0"

    private fun parseFlag(field: String): Boolean? = when (field) {
        "1" -> true
        "0" -> false
        else -> null
    }

    internal fun hash(text: String, length: Int): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { String.format(Locale.ROOT, "%02x", it) }
            .take(length)
}

/** Finds again, among what an app shows, a message that a notification told. */
object MessageFinder {
    /** Shorter messages are part of too many others. */
    private const val MIN_PART = 4
    private const val MIN_CUT = 100

    /** An app may read a message out with its sender and its time. */
    private const val MAX_AROUND = 60

    /** What Messenger adds for screen readers after some messages, longer than many of them. */
    private val hint = Regex(
        "[,.] ((appuye|touche)[zr] (deux fois|longuement|et maintenez|de mani\u00E8re)|double[- ]tap|tap (twice|and hold)).*$",
        RegexOption.IGNORE_CASE,
    )

    /** Above the message an answer is about, which Messenger shows again there. */
    private val answerTitle = Regex("\\b(r\u00E9pondu \u00E0|replied to)")
    private const val MAX_TITLE = 100

    /** With the [sender], a message of a few letters is found too, if it is all that the label says. */
    fun shows(label: String, message: String, sender: String = ""): Boolean {
        val wanted = plain(message)
        val seen = plain(label)
        return wanted.isNotEmpty() && (says(seen, wanted, plain(sender)) || says(seen.replace(hint, ""), wanted, plain(sender)))
    }

    private fun says(seen: String, wanted: String, sender: String): Boolean {
        if (seen == wanted) return true
        if (wanted.length < MIN_PART) {
            val name = seen.removeSuffix(", $wanted")
            // Messenger may only show the first name.
            return name != seen && ',' !in name && sender.isNotEmpty() &&
                name.substringBefore(' ') == sender.substringBefore(' ')
        }
        if (seen.length > wanted.length + MAX_AROUND) return false
        val at = seen.indexOf(wanted)
        if (at < 0) return false
        return !isInWord(seen, at - 1, at) && !isInWord(seen, at + wanted.length - 1, at + wanted.length)
    }

    /** Whether both are one message, which an app may cut when it is long. */
    internal fun isSame(one: String, other: String): Boolean {
        val (short, long) = listOf(plain(one), plain(other)).sortedBy { it.length }
        return short == long || (short.length >= MIN_CUT && long.startsWith(short))
    }

    /** [label] without what Messenger adds for screen readers. */
    fun withoutHint(label: String): String = label.replace(hint, "")

    /** "Léa a répondu à Tom". A message itself is read out after its sender and a comma. */
    fun isAnswerTitle(label: String): Boolean {
        val text = plain(label)
        return text.length <= MAX_TITLE && ',' !in text && answerTitle.containsMatchIn(text)
    }

    /**
     * Which of the [shown] places that show the text of [line] is that message, from the top. Null
     * when it cannot be told: a reaction must not land on another message.
     */
    fun placeOf(line: ChatLine, lines: List<ChatLine>, shown: Int): Int? {
        val same = lines.filter { plain(it.text) == plain(line.text) }
        val index = same.indexOfFirst { it.id == line.id }
        return if (index >= 0 && shown == same.size) index else null
    }

    private fun isInWord(text: String, before: Int, after: Int): Boolean =
        text.getOrNull(before)?.isLetterOrDigit() == true && text.getOrNull(after)?.isLetterOrDigit() == true

    private fun plain(text: String): String =
        text.replace('\u2019', '\'').replace(Regex("[\\s\\u00A0\\u202F]+"), " ").trim().lowercase(Locale.ROOT)
}

/** How apps name the reactions they propose, in French and in English, or with the emoji itself. */
object ReactionWords {
    private const val MAX_LENGTH = 60

    private val words = mapOf(
        Reaction.HEART to Regex("\u2764|\\b(love|heart|coeur|j'adore)|c\u0153ur"),
        Reaction.LAUGH to Regex("\uD83D\uDE06|\uD83D\uDE02|\\b(haha|laugh|rire)"),
        Reaction.WOW to Regex("\uD83D\uDE2E|\uD83D\uDE2F|\\b(wow|waouh|ouah|surpris)"),
        Reaction.SAD to Regex("\uD83D\uDE22|\uD83D\uDE25|\\b(sad|triste|cry|pleur)"),
        Reaction.ANGRY to Regex("\uD83D\uDE21|\uD83D\uDE20|\\b(angry|grr|colere)|col\u00E8re"),
        Reaction.LIKE to Regex("\uD83D\uDC4D|\\b(like|j'aime|thumbs up|pouce)"),
    )

    /** Null for what is not one of them, or could be two. */
    fun of(text: String): Reaction? {
        if (text.length > MAX_LENGTH) return null
        val plain = text.lowercase(Locale.ROOT).replace('\u2019', '\'')
        return words.filterValues { it.containsMatchIn(plain) }.keys.singleOrNull()
    }
}
