package com.scrcpy.remote.watch

import java.util.Locale
import kotlin.math.abs

enum class PageRowKind {
    TEXT,
    BUTTON,
    FIELD,

    /** Its text is a [PictureNote]. */
    PICTURE,

    /** An answer of a poll, or anything else that can be ticked. */
    CHOICE,

    /** The same, once ticked. */
    CHOSEN,

    /** The button that plays or stops a voice message. */
    VOICE,
    ;

    val isChoice: Boolean get() = this == CHOICE || this == CHOSEN

    /** Whether it does something when it is pressed. */
    val reacts: Boolean get() = this == BUTTON || this == VOICE || isChoice
}

/** Where a row is in the list that fills most of a page, as a conversation does. */
enum class RowPlace {
    /** Not in it: around the page, as the title and what is under the conversation. */
    OUTSIDE,

    /** On the side of what others write. */
    START,

    /** Such as the day. */
    CENTER,

    /** On the side of what the user writes. */
    END,

    /** From one side to the other: something to choose in a list. */
    WIDE,
}

/**
 * What is told of a picture instead of the picture itself: its size on the phone's screen, which may
 * only show a part of its height, and the time it was sent at when that is known.
 */
data class PictureNote(val width: Int, val height: Int, val time: String = "") {
    override fun toString(): String = "${width}x$height $time".trim()

    /** The same picture stays the same as it goes under the edge of the screen. */
    fun isSame(other: PictureNote): Boolean =
        width == other.width && (time == other.time || time.isEmpty() || other.time.isEmpty())

    companion object {
        private val pattern = Regex("(\\d{1,5})x(\\d{1,5})(?: (.+))?")

        fun of(text: String): PictureNote? {
            val (width, height, time) = pattern.matchEntire(text)?.destructured ?: return null
            return PictureNote(width.toInt(), height.toInt(), time)
        }
    }
}

/** Something an app shows on the phone: a text, a button with its name, or a field to write in. */
data class PageRow(
    val id: String,
    val kind: PageRowKind,
    val text: String,
    val place: RowPlace = RowPlace.OUTSIDE,
    /** Who wrote it, when the app says so. */
    val sender: String = "",
)

/** The same as it was read. */
data class ShownRow(
    val kind: PageRowKind,
    val text: String,
    val place: RowPlace = RowPlace.OUTSIDE,
    val sender: String = "",
    /** Too low to be a message. */
    val isSmall: Boolean = false,
    /** Does something when a finger stays on it, as messages do. */
    val isHeld: Boolean = false,
)

/** The texts and the buttons of an app's page, light enough for Bluetooth where a picture is not. */
object PhonePages {
    const val MAX_ROWS = 60

    /** With accents in every letter, the message still stays below the limit of the Data Layer. */
    private const val MAX_TOTAL = 15_000

    private const val FIELDS = 5

    /** In hundredths of the width of the list. */
    private const val WIDE = 75
    private const val MAX_CENTERED = 60
    private const val MAX_UNBALANCE = 6

    /** Texts longer than that are not in a list to choose from. */
    private const val LONG_TEXT = 80

    private const val MAX_LATEST = 4
    private const val MAX_LIST_TITLE = 30
    private val latest = Regex("\\b(recents?\\b|r\u00E9cent)", RegexOption.IGNORE_CASE)

    private const val MAX_PICTURE_NAME = 80
    private val pictureName = Regex("\\b(photo|image|picture|vid\u00E9o|video|gif|sticker|autocollant)", RegexOption.IGNORE_CASE)

    /** Whether an app says that something is a picture, for those that do not draw it as one. */
    fun isPictureName(name: String): Boolean = name.length <= MAX_PICTURE_NAME && pictureName.containsMatchIn(name)

    /** Gives each row its id. The end is kept when there is too much: conversations grow at the bottom. */
    fun rowsOf(shown: List<ShownRow>): List<PageRow> {
        val seen = mutableMapOf<Pair<PageRowKind, String>, Int>()
        val rows = shown.mapNotNull { row ->
            val text = WatchRemoteProtocol.cleanMessage(row.text).orEmpty()
            if (text.isEmpty() && row.kind != PageRowKind.FIELD) return@mapNotNull null
            val count = seen.merge(row.kind to text, 1, Int::plus)
            val sender = WatchRemoteProtocol.cleanMediaText(row.sender)
            PageRow(Chats.hash("$count\n${row.kind}\n$text", 8), row.kind, text, row.place, sender)
        }
        var total = 0
        return rows.takeLastWhile { row ->
            total += row.text.length + row.sender.length
            total <= MAX_TOTAL
        }.takeLast(MAX_ROWS)
    }

    /**
     * Where something stands with [before] on its left and [after] on its right, in a list of [width].
     * [canBeWide] is for the lists to choose from: a long message is still on one of the sides.
     */
    fun placeOf(before: Int, after: Int, width: Int, canBeWide: Boolean): RowPlace {
        val taken = 100 - (before + after) * 100 / width.coerceAtLeast(1)
        return when {
            canBeWide && taken >= WIDE -> RowPlace.WIDE
            taken < MAX_CENTERED && abs(before - after) * 100 < width * MAX_UNBALANCE -> RowPlace.CENTER
            after < before -> RowPlace.END
            else -> RowPlace.START
        }
    }

    /** What there is to choose from when the page is a list, or nothing when it is something to read. */
    fun choicesIn(rows: List<PageRow>): List<PageRow> {
        val choices = rows.filter { it.kind == PageRowKind.BUTTON && it.place == RowPlace.WIDE }
        // A list only has a few texts between its rows, as "Today".
        val isRead = hasLongText(rows) || textsIn(rows).size > choices.size
        return if (isRead) emptyList() else choices
    }

    /**
     * The conversations of [rows] that were used last, which apps put first. What is above their title
     * is something else, as the computers of Claude Code.
     */
    fun latestIn(rows: List<PageRow>): List<PageRow> {
        val title = rows.indexOfFirst { it.kind == PageRowKind.TEXT && it.text.length < MAX_LIST_TITLE && latest.containsMatchIn(it.text) }
        val choices = ClaudeList.conversationsIn(rows)
        val under = ClaudeList.conversationsIn(rows.drop(title + 1)).filter { it in choices }
        return under.ifEmpty { choices }.take(MAX_LATEST)
    }

    /** What a row of a list says: its name first, then the rest. Never empty. */
    fun partsOf(text: String): List<String> = text.split(" \u00B7 ", "\n").filter { it.isNotBlank() }.ifEmpty { listOf(text) }

    private const val MAX_ANSWER = 60
    private val yes = Regex(
        "(oui|yes|ok|autoriser|allow|accepter|accept|approuver|approve|confirmer|confirm|continuer|continue|" +
            "envoyer|send|valider|submit)\\b.*",
        RegexOption.IGNORE_CASE,
    )
    private val no = Regex("(non|no|refuser|deny|reject|rejeter|decline|annuler|cancel|ignorer|skip)\\b.*", RegexOption.IGNORE_CASE)

    fun isYes(text: String): Boolean = text.length <= MAX_ANSWER && yes.matches(text.trim())

    /** Whether a button answers what the app asks, and is not one of its own. */
    fun isAnswer(text: String): Boolean = isYes(text) || (text.length <= MAX_ANSWER && no.matches(text.trim()))

    /** Whether the page is a conversation, with its field under the messages or with a long one. */
    fun isConversation(rows: List<PageRow>): Boolean {
        val last = rows.indexOfLast { it.place != RowPlace.OUTSIDE }
        return last >= 0 && (rows.indexOfLast { it.kind == PageRowKind.FIELD } > last || hasLongText(rows))
    }

    private fun textsIn(rows: List<PageRow>) = rows.filter { it.kind == PageRowKind.TEXT && it.place != RowPlace.OUTSIDE }

    private fun hasLongText(rows: List<PageRow>) = textsIn(rows).any { it.text.length > LONG_TEXT }

    internal fun format(row: PageRow): String = "${row.id}\t${row.kind.name}\t${row.place.name}\t${row.sender}\t${row.text}"

    internal fun parse(row: String): PageRow? {
        val fields = row.split('\t')
        if (fields.size != FIELDS || !Chats.isValidLineId(fields[0])) return null
        val kind = PageRowKind.entries.firstOrNull { it.name == fields[1] } ?: return null
        val place = RowPlace.entries.firstOrNull { it.name == fields[2] } ?: return null
        val (sender, text) = fields.drop(3)
        if (WatchRemoteProtocol.cleanMediaText(sender) != sender) return null
        if (WatchRemoteProtocol.cleanMessage(text).orEmpty() != text) return null
        if (text.isEmpty() && kind != PageRowKind.FIELD) return null
        return PageRow(fields[0], kind, text, place, sender)
    }
}

/** Keeps the messages of a conversation and the days between them, out of all that its app shows there. */
object MessageRows {
    private val spoken = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private const val TIME = "\\d{1,2} ?[:h.] ?\\d{2}( ?[ap]\\.?m\\.?)?"
    private val time = Regex(TIME, RegexOption.IGNORE_CASE)
    private val onlyTime = Regex("\\W*$TIME\\W*", RegexOption.IGNORE_CASE)

    /** Messenger reads a message out after the name of who wrote it. */
    private val signed = Regex("([^,:]{1,40}), (.+)", RegexOption.DOT_MATCHES_ALL)

    private val me = setOf("vous", "you")

    /** What Google Messages reads out: "Vous avez dit, A demain, 20:14, Distribu\u00E9". The colour of a message says it better. */
    private val saidByMe = Regex("\\W*(?:vous avez dit|you said)\\b\\s*[,:]?\\s*(.+)", spoken)
    private val saidByOther = Regex("\\W*(\\S.{0,60}?) (?:a dit|said)\\b(\\s*[,:])?\\s*(.+)", spoken)

    /** The same for a message with a link, which is then read on its own. */
    private val sentOnly = Regex(
        "\\W*(?:vous avez envoy[e\u00E9] un message|you sent a message|exp[e\u00E9]diteur du message ?:|message from ).*", spoken,
    )
    private const val DAY = "(?:aujourd.hui|hier|today|yesterday|\\d{1,2}|(?:lun|mar|mer|jeu|ven|sam|dim|mon|tue|wed|thu|fri|sat|sun|" +
        "jan|f[e\u00E9]v|feb|avr|apr|mai|may|jui|jun|jul|ao[u\u00FB]|aug|sep|oct|nov|d[e\u00E9]c)\\p{L}*)[.,]?"
    private val endTime = Regex(
        "[,.\u00B7]\\s+(?:$DAY (?:[a\u00E0] |at )?){0,4}\\d{1,2}:\\d{2}(?:\\s?[ap]\\.?m\\.?)?\\W*$", RegexOption.IGNORE_CASE,
    )

    /** What a poll has besides its answers: "Voter", "Voir les votes". */
    private val vote = Regex("\\b(vot(e|es|er|ez)|sondage|poll)\\b", RegexOption.IGNORE_CASE)
    private const val MAX_VOTE = 40

    /** The buttons Messenger may have beside what the user sent. */
    private val beside = Regex(
        "transf[e\u00E9]r|forward|partag|share|profil|r[e\u00E9]action|enregistr|save|options|more|d[e\u00E9]fil|scroll",
        RegexOption.IGNORE_CASE,
    )

    private const val PLAY = "lire|lecture|[e\u00E9]couter|play|pause|mettre en pause|arr[e\u00EA]ter|stop"
    private const val VOICE = "message vocal|message audio|clip audio|clip vocal|voice message|voice clip|audio message|audio clip"
    private val voice = Regex("\\W*(($PLAY)|($PLAY)\\b.{0,40}(vocal|audio|voice).*|($VOICE)\\b.*)\\W*", RegexOption.IGNORE_CASE)
    private const val MAX_VOICE = 90

    /** Whether a button plays a voice message, as "Lire le message vocal". */
    fun isVoice(name: String): Boolean = name.length <= MAX_VOICE && voice.matches(name)

    /** Whether it can be stopped now. */
    fun isPlaying(name: String): Boolean = Regex("pause|arr[e\u00EA]ter|stop", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /** "3 messages non lus", over the first of them. */
    private val unreadTitle = Regex(
        "\\W*\\d*\\s*(nouveaux? messages?|messages? non lus?|unread messages?|new messages?)\\W*", RegexOption.IGNORE_CASE,
    )

    internal fun isUnreadTitle(text: String): Boolean = unreadTitle.matches(text)

    /** Whether Messenger reads it out as a message of the user: "Vous, à demain". */
    fun isMine(text: String): Boolean = signerOf(MessageFinder.withoutHint(text), me) != null

    /** Whether it is a message of the user as Google Messages reads it out. */
    fun isSaidByMe(text: String): Boolean = saidByMe.matches(text)

    /**
     * Null for each of [rows] to be left out; those outside of the conversation stay as they are.
     * [names]: of those who write there, for an app that says who wrote each message, and that shows
     * again the ones that are answered. A name that is not known stays before the message.
     * [isReadOut]: for an app that reads out who said each message, with its time.
     */
    fun of(rows: List<ShownRow>, names: Set<String>? = null, isReadOut: Boolean = false): List<ShownRow?> {
        val isSigned = names != null
        val titles = if (isReadOut) rows.filter { it.place == RowPlace.OUTSIDE }.map { it.text } else emptyList()
        val known = me + names.orEmpty().map(::firstName)
        var isRepeated = false
        return rows.mapIndexed { index, row ->
            when {
                row.place == RowPlace.OUTSIDE || row.kind.isChoice -> row
                isReadOut && row.kind != PageRowKind.PICTURE && sentOnly.matches(row.text) -> null
                isReadOut && row.kind != PageRowKind.PICTURE && said(row, titles) != null -> said(row, titles)
                isSigned && MessageFinder.isAnswerTitle(row.text) -> {
                    isRepeated = true
                    null
                }
                row.kind == PageRowKind.BUTTON && isVoice(row.text) -> {
                    isRepeated = false
                    row.copy(kind = PageRowKind.VOICE)
                }
                row.kind == PageRowKind.BUTTON && !row.isHeld && !(isSigned && isMine(row.text)) -> {
                    // The picture of who wrote what follows: the message shown again is over.
                    isRepeated = false
                    when {
                        row.text.length <= MAX_VOTE && vote.containsMatchIn(row.text) -> row
                        // What the user wrote may be a button, that says nothing of who wrote it.
                        isSigned && row.place == RowPlace.END && !row.isSmall && !isBeside(row.text) -> row.copy(kind = PageRowKind.TEXT)
                        else -> null
                    }
                }
                isRepeated -> {
                    isRepeated = false
                    null
                }
                row.kind == PageRowKind.PICTURE -> if (isSigned) row else dated(row, rows.getOrNull(index + 1))
                isSigned -> signed(row, known)
                else -> unsigned(row)
            }
        }
    }

    /** The message alone, on the side of who wrote it: its row may take the whole width. Null when nothing is read out. */
    private fun said(row: ShownRow, titles: List<String>): ShownRow? {
        saidByMe.matchEntire(row.text)?.let { mine ->
            return row.copy(kind = PageRowKind.TEXT, text = withoutEnd(mine.groupValues[1]), place = RowPlace.END)
        }
        val (name, mark, text) = saidByOther.matchEntire(row.text)?.destructured ?: return null
        // A message may also tell what somebody said.
        if (mark.isEmpty() && titles.none { it.startsWith(name, ignoreCase = true) }) return null
        return row.copy(kind = PageRowKind.TEXT, text = withoutEnd(text), place = RowPlace.START, sender = name)
    }

    /** Without its time, nor how far it went. */
    private fun withoutEnd(text: String): String {
        var left = text
        while (true) {
            val at = left.lastIndexOf(", ")
            if (at <= 0 || !ScreenMessages.isNotice(left.substring(at + 2))) break
            left = left.substring(0, at)
        }
        val time = endTime.find(left)
        return (if (time != null && time.range.first > 0) left.substring(0, time.range.first) else left).trim()
    }

    private fun isBeside(name: String) = name.length <= MAX_VOTE && beside.containsMatchIn(name)

    private fun firstName(name: String) = name.trim().substringBefore(' ').lowercase(Locale.ROOT)

    private fun signed(row: ShownRow, known: Set<String>): ShownRow? {
        val said = MessageFinder.withoutHint(row.text)
        if (row.isSmall && signerOf(said, me) == null) return caption(row).takeIf { time.containsMatchIn(said) }
        val parts = signerOf(said, known) ?: return row.copy(kind = PageRowKind.TEXT, text = said)
        val (name, text) = parts.destructured
        // The row of a message may take the whole width, whoever wrote it.
        val place = if (firstName(name) in me) RowPlace.END else row.place
        return row.copy(kind = PageRowKind.TEXT, text = text, place = place, sender = name)
    }

    private fun signerOf(said: String, known: Set<String>): MatchResult? =
        signed.matchEntire(said)?.takeIf { firstName(it.groupValues[1]) in known }

    /** These apps write the time over the picture: it is what comes next. */
    private fun dated(row: ShownRow, next: ShownRow?): ShownRow {
        val at = next?.text?.takeIf(onlyTime::matches)?.let(time::find)?.value ?: return row
        return row.copy(text = "${row.text} $at")
    }

    private fun unsigned(row: ShownRow): ShownRow? = when {
        onlyTime.matches(row.text) -> null
        // How many reacted, or how many messages are not read.
        row.text.all { it.isDigit() } && row.isSmall && row.text.length < 3 -> null
        row.place == RowPlace.CENTER || isUnreadTitle(row.text) -> caption(row)
        else -> row.copy(kind = PageRowKind.TEXT)
    }

    private fun caption(row: ShownRow) = row.copy(kind = PageRowKind.TEXT, place = RowPlace.CENTER)
}

/**
 * A conversation put together from what the phone's screen shows of it, one part at a time.
 * [first] is the number of its first row: it goes down as older ones come before it.
 */
data class Talk(
    val rows: List<PageRow> = emptyList(),
    val first: Int = 0,
    /** Changes when nothing is left of what was there before. */
    val turn: Int = 0,
    /** The number of the first row on the phone's screen. */
    val shownFrom: Int = 0,
    /** The number after the one of the last row there. */
    val shownTo: Int = 0,
    /** Whether the phone shows the last of [rows]. */
    val isAtEnd: Boolean = true,
    /** Whether nothing comes after them: an app may open a conversation on the first message not read yet. */
    val isEndKnown: Boolean = false,
    val hasOlder: Boolean = true,
) {
    /** With what the phone shows now. [above]: after it was asked for older messages, or [below] for later ones. */
    fun plus(page: List<PageRow>, above: Boolean = false, below: Boolean = false): Talk {
        val shown = page.filter { it.place != RowPlace.OUTSIDE }
        if (shown.isEmpty()) return this
        if (rows.isEmpty()) return startOf(shown)
        val inside = (0..rows.size - shown.size).firstOrNull { at -> isSame(rows.subList(at, at + shown.size), shown) }
        if (inside != null) {
            val showsEnd = inside + shown.size == rows.size
            return copy(
                rows = rows.take(inside) + shown + rows.drop(inside + shown.size),
                shownFrom = first + inside,
                shownTo = first + inside + shown.size,
                isAtEnd = showsEnd,
                // It was there already, and could go no further.
                isEndKnown = isEndKnown || (below && isAtEnd && showsEnd),
                hasOlder = hasOlder && !(above && inside == 0),
            )
        }
        if (!above) after(rows, shown)?.let { return it }
        val shared = (minOf(rows.size, shown.size) downTo 1).firstOrNull { isSame(rows.take(it), shown.takeLast(it)) }
        if (above || shared != null) return before(shown, shared ?: 0)
        // The last message may have been edited, or be still under way.
        after(rows.dropLast(1), shown)?.let { return it }
        // The page that follows may start right after the last row.
        if (below && isAtEnd) return after(rows, shown, shared = 0)
        return startOf(shown)
    }

    /**
     * The number of the first of the messages not read yet, which are [news] as the notifications told
     * them. Null when more of the conversation is needed to find it.
     */
    fun firstUnread(news: List<ChatLine>): Int? {
        val title = rows.indexOfLast { MessageRows.isUnreadTitle(it.text) }
        if (title in 0 until rows.lastIndex) return first + title + 1
        val said = news.firstOrNull() ?: return null
        val theirs = rows.indices.filter { rows[it].place == RowPlace.START && !rows[it].kind.reacts }
        val byCount = theirs.getOrNull(theirs.size - news.size)
        val around = byCount ?: theirs.firstOrNull() ?: return null
        // A short message may be there more than once.
        val byText = theirs.filter { MessageFinder.shows(rows[it].text, said.text) }.minByOrNull { abs(it - around) }
        return (byText ?: byCount)?.let { first + it }
    }

    private fun startOf(shown: List<PageRow>) = Talk(shown, turn = turn + 1, shownTo = shown.size)

    private fun after(known: List<PageRow>, shown: List<PageRow>): Talk? {
        val shared = (minOf(known.size, shown.size) downTo 1).firstOrNull { isSame(known.takeLast(it), shown.take(it)) }
            ?: return null
        return after(known, shown, shared)
    }

    private fun after(known: List<PageRow>, shown: List<PageRow>, shared: Int): Talk {
        val all = known.dropLast(shared) + shown
        return copy(rows = all, shownFrom = first + all.size - shown.size, shownTo = first + all.size, isAtEnd = true)
    }

    private fun before(shown: List<PageRow>, shared: Int): Talk {
        val added = shown.size - shared
        val all = shown + rows.drop(shared)
        return copy(
            rows = all,
            first = first - added,
            shownFrom = first - added,
            shownTo = first + shared,
            isAtEnd = false,
            hasOlder = all.size < MAX_ROWS,
        )
    }

    private fun isSame(known: List<PageRow>, shown: List<PageRow>): Boolean = known.indices.all { index ->
        val (old, new) = known[index] to shown[index]
        old.place == new.place && old.sender == new.sender && isSameText(old, new)
    }

    private fun isSameText(old: PageRow, new: PageRow): Boolean = when {
        old.text == new.text -> true
        old.kind == PageRowKind.PICTURE && new.kind == PageRowKind.PICTURE ->
            PictureNote.of(new.text)?.let { PictureNote.of(old.text)?.isSame(it) } == true
        // Its button changes as it plays.
        old.kind == PageRowKind.VOICE && new.kind == PageRowKind.VOICE -> true
        // The votes are counted again each time.
        old.kind.isChoice && new.kind.isChoice -> withoutNumbers(old.text) == withoutNumbers(new.text)
        MessageRows.isUnreadTitle(old.text) -> MessageRows.isUnreadTitle(new.text)
        else -> old.text.length >= MIN_START && new.text.startsWith(old.text)
    }

    private fun withoutNumbers(text: String) = text.filterNot { it.isDigit() }

    private companion object {
        const val MAX_ROWS = 400

        /** Enough of a text to know it again once it has grown. */
        const val MIN_START = 12
    }
}
