package com.scrcpy.remote.watch

import java.util.Locale
import kotlin.math.abs

/** The networks Beeper connects, with the app each one has on the phone and what that app is called. */
enum class BeeperNetwork(val packageName: String, val label: String, private vararg val names: String) {
    // Meta's two networks may share a name there: the longer one goes first.
    INSTAGRAM("com.instagram.android", "Instagram", "instagram"),
    MESSENGER("com.facebook.orca", "Messenger", "messenger", "facebook", "meta"),
    WHATSAPP("com.whatsapp", "WhatsApp", "whatsapp"),
    SIGNAL("org.thoughtcrime.securesms", "Signal", "signal"),
    TELEGRAM("org.telegram.messenger", "Telegram", "telegram"),
    MESSAGES("com.google.android.apps.messaging", "Messages", "gmessages", "sms", "rcs"),
    DISCORD("com.discord", "Discord", "discord"),
    SLACK("com.Slack", "Slack", "slack"),
    LINKEDIN("com.linkedin.android", "LinkedIn", "linkedin"),

    /** Beeper's own conversations, and those of a network that is not known here. */
    BEEPER("com.beeper.android", "Beeper"),
    ;

    companion object {
        fun of(protocol: String): BeeperNetwork {
            val name = protocol.lowercase(Locale.ROOT)
            return entries.firstOrNull { network -> network.names.any { it in name } } ?: BEEPER
        }
    }
}

/** A conversation, as Beeper lists it. */
data class BeeperRoom(
    val id: String,
    val network: BeeperNetwork,
    val title: String,
    val isOneToOne: Boolean,
    val isMuted: Boolean,
    val unread: Int,
    val atMs: Long,
)

/** What a message without a text is. */
enum class BeeperMedia(private vararg val names: String) {
    PHOTO("image", "photo", "picture"),
    VIDEO("video", "gif"),
    VOICE("voice", "audio"),
    STICKER("sticker"),
    FILE("file", "document"),
    ;

    companion object {
        fun of(type: String): BeeperMedia? {
            val name = type.lowercase(Locale.ROOT)
            return entries.firstOrNull { media -> media.names.any { it in name } }
        }
    }
}

/** [sender] is empty for the user. [stand] is what is shown of a picture or a voice message that has no [text]. */
data class BeeperMessage(
    val id: String,
    val atMs: Long,
    val sender: String,
    val text: String,
    val stand: String = "",
    val isDeleted: Boolean = false,
    val reaction: Reaction? = null,
)

/** A conversation put together from what two sources say of it. */
class BlendedChat(
    val lines: List<ChatLine>,
    /** The lines that each source calls by another id than here. */
    val names: Map<String, String>,
    /** The ids of the lines that were not known before. */
    val new: Set<String>,
    /** The ids of those that only say what the message is, for want of a text. */
    val stands: Set<String>,
    /** Whether both sources know at least one same message. */
    val isShared: Boolean,
)

/**
 * Puts what Beeper says of a conversation with what the notifications of its app say. They agree
 * neither on the ids of the messages nor quite on their time or on who wrote them, so that a message
 * is known by its text and by which side it is on. Each line keeps the first id it had here.
 */
object BeeperChats {
    private const val SAME_MS = 5 * 60_000L

    /** Without a text, only the time tells. */
    private const val SAME_MEDIA_MS = 60_000L

    /** An edited message keeps its time, which some apps round to the second. */
    private const val EDIT_MS = 1_000L

    /** To tell a conversation by one of its messages, that message must not be one that anybody writes. */
    private const val MIN_SHARED = 6
    private const val SHARED_MS = 10_000L

    /** WhatsApp shows one before what is written under a picture, a video or a file. */
    private val mark = Regex("^(\uD83D\uDCF7|\uD83D\uDCF9|\uD83C\uDFA5|\uD83C\uDFA4|\uD83D\uDCC4|\uD83D\uDDBC\uFE0F?)\\s*")

    private val fileName = Regex("[^\\s/]+\\.(jpe?g|png|webp|gif|heic|mp4|mov|3gp|ogg|opus|m4a|mp3|aac|webm|was)", RegexOption.IGNORE_CASE)

    /** Null for a text that is only the name of a file nobody chose. */
    fun textOf(text: String?, media: BeeperMedia?): String =
        text.orEmpty().trim().let { if (media != null && fileName.matches(it)) "" else it }

    /** The user's own reaction, or the last one, of "emoji|sender|isSentByMe|order" separated by commas. */
    fun reactionOf(reactions: String?): Reaction? {
        val all = reactions.orEmpty().split(',').map { it.trim().split('|') }
            .mapNotNull { fields -> ReactionWords.of(fields[0])?.let { it to fields } }
        val own = all.lastOrNull { (_, fields) -> fields.getOrNull(2).let { it == "1" || it.equals("true", ignoreCase = true) } }
        return (own ?: all.maxByOrNull { (_, fields) -> fields.getOrNull(3)?.toLongOrNull() ?: 0 })?.first
    }

    internal fun idOf(message: BeeperMessage): String = Chats.hash("beeper|" + message.id, 8)

    private fun lineOf(message: BeeperMessage): ChatLine? =
        Chats.lineOf(message.atMs, message.sender, message.text.ifBlank { message.stand }, hasPicture = false)
            ?.copy(id = idOf(message), reaction = message.reaction)

    /**
     * [known] with what Beeper has [told]. The [guessed] lines were read on the screen, which does not
     * say when they were written. [name] is who the user talks with, when there is only one person.
     */
    fun withBeeper(
        known: List<ChatLine>,
        told: List<BeeperMessage>,
        names: Map<String, String> = emptyMap(),
        guessed: Set<String> = emptySet(),
        name: String? = null,
    ): BlendedChat {
        val left = known.associateByTo(LinkedHashMap()) { it.id }
        for (message in told.filter { it.isDeleted }) idOf(message).let { left.remove(names[it] ?: it) }
        val said = told.filterNot { it.isDeleted }.distinctBy { it.id }.sortedBy { it.atMs }
        val found = mutableMapOf<String, ChatLine>()
        // Those that are already known by their ids first, so that no other message takes their place.
        for (message in said) idOf(message).let { id -> left.remove(names[id] ?: id)?.let { found[id] = it } }
        val sameIds = found.size
        // The same word may be there twice: those that are the closest go together.
        said.filter { idOf(it) !in found }
            .flatMap { message -> left.values.filter { isAlike(message, it, said) }.map { message to it } }
            .sortedBy { (message, line) -> abs(message.atMs - line.atMs) }
            .forEach { (message, line) -> if (idOf(message) !in found && left.remove(line.id) != null) found[idOf(message)] = line }
        val renamed = names.toMutableMap()
        val new = mutableSetOf<String>()
        val stands = mutableSetOf<String>()
        val lines = said.mapNotNull { message ->
            val id = idOf(message)
            val old = found[id]
            if (old != null && old.id != id) renamed[id] = old.id
            val line = lineOf(message) ?: return@mapNotNull old
            if (message.text.isBlank()) stands += old?.id ?: id
            if (old == null) {
                new += id
                return@mapNotNull line
            }
            line.copy(
                id = old.id,
                // The picture is there: nothing has to stand for it.
                text = if (old.hasPicture && message.text.isBlank()) "" else line.text,
                hasPicture = old.hasPicture,
                reaction = line.reaction ?: old.reaction,
            )
        }
        val first = told.minOfOrNull { it.atMs } ?: Long.MAX_VALUE
        val last = said.lastOrNull()?.atMs ?: 0
        val others = left.values.filter { line -> line.id !in guessed || line.atMs < first }.filterNot { line ->
            line.atMs <= last && said.any { hasSameText(it.sender, it.text, line) && abs(it.atMs - line.atMs) < SAME_MS }
        }
        return blend(lines + others, renamed, new, stands, isShared = found.size > sameIds, name)
    }

    /** [known], which Beeper told, with what a notification has [told]. The [stands] are the lines without a text of their own. */
    fun withNotice(
        known: List<ChatLine>,
        told: List<ChatLine>,
        names: Map<String, String> = emptyMap(),
        stands: Set<String> = emptySet(),
        name: String? = null,
    ): BlendedChat {
        val left = known.associateByTo(LinkedHashMap()) { it.id }
        val said = told.distinctBy { it.id }
        val found = mutableMapOf<String, ChatLine>()
        for (line in said) left.remove(names[line.id] ?: line.id)?.let { found[line.id] = it }
        said.filter { it.id !in found }
            .flatMap { line -> left.values.filter { hasSameText(line.sender, line.text, it) }.map { line to it } }
            .sortedBy { (line, old) -> abs(line.atMs - old.atMs) }
            .filter { (line, old) -> abs(line.atMs - old.atMs) < SAME_MS }
            .forEach { (line, old) -> if (line.id !in found && left.remove(old.id) != null) found[line.id] = old }
        val edited = mutableSetOf<String>()
        for (line in said) {
            if (line.id in found) continue
            val near = left.values.filter { it.sender.isEmpty() == line.sender.isEmpty() }.sortedBy { abs(it.atMs - line.atMs) }
            val same = near.firstOrNull { it.id in stands && abs(it.atMs - line.atMs) < SAME_MEDIA_MS }
                ?: near.firstOrNull { old ->
                    abs(old.atMs - line.atMs) < EDIT_MS && told.none { it.id != line.id && isSame(it.text, old.text) }
                }?.also { edited += line.id }
                ?: continue
            left.remove(same.id)
            found[line.id] = same
        }
        val renamed = names.toMutableMap()
        val new = mutableSetOf<String>()
        val lines = said.map { line ->
            val old = found[line.id]
            if (old == null) {
                new += line.id
                return@map line
            }
            if (old.id != line.id) renamed[line.id] = old.id
            val text = when {
                line.hasPicture && old.id in stands -> ""
                line.id in edited -> line.text
                else -> old.text
            }
            old.copy(text = text, hasPicture = old.hasPicture || line.hasPicture)
        }
        return blend(lines + left.values, renamed, new, stands, isShared = found.isNotEmpty(), name)
    }

    private fun blend(
        lines: List<ChatLine>,
        names: Map<String, String>,
        new: Set<String>,
        stands: Set<String>,
        isShared: Boolean,
        name: String?,
    ): BlendedChat {
        val kept = lines.sortedBy { it.atMs }.takeLast(Chats.MAX_LINES)
            .map { if (name.isNullOrEmpty() || it.sender.isEmpty()) it else it.copy(sender = name) }
        val ids = kept.mapTo(mutableSetOf()) { it.id }
        return BlendedChat(kept, names.filterValues { it in ids }, new intersect ids, stands intersect ids, isShared)
    }

    private fun isSame(one: String, other: String): Boolean = MessageFinder.isSame(one.replace(mark, ""), other.replace(mark, ""))

    private fun hasSameText(sender: String, text: String, line: ChatLine): Boolean =
        text.isNotBlank() && sender.isEmpty() == line.sender.isEmpty() && isSame(text, line.text)

    private fun isAlike(message: BeeperMessage, line: ChatLine, said: List<BeeperMessage>): Boolean {
        val gap = abs(message.atMs - line.atMs)
        if (message.text.isNotBlank()) return gap < SAME_MS && hasSameText(message.sender, message.text, line)
        // The notification says it in its own words, as "Léa a envoyé une photo".
        return gap < SAME_MEDIA_MS && message.sender.isEmpty() == line.sender.isEmpty() &&
            said.none { hasSameText(it.sender, it.text, line) }
    }

    /**
     * How many of the [lines] are to be read: at most as many as Beeper has [counted] until [toldMs], and
     * all that came later. [readTo] is the last one that was read here, which Beeper is not told about.
     */
    fun unreadOf(lines: List<ChatLine>, counted: Int, toldMs: Long, readTo: String?): Int {
        val read = lines.indexOfLast { it.id == readTo || it.sender.isEmpty() }
        val (told, later) = lines.drop(read + 1).partition { it.atMs <= toldMs }
        return minOf(told.size, counted.coerceAtLeast(0)) + later.size
    }

    /** A conversation the notifications have told about. [isGroup] is null when they did not say. */
    class Candidate(val chat: Chat, val isGroup: Boolean?)

    /**
     * Which of [chats] is [room], or null when none is. Two people may have the same name: without a
     * message to tell them apart nothing is chosen, so that no answer goes to the wrong one.
     */
    fun chatOf(room: BeeperRoom, told: List<BeeperMessage>, rooms: List<BeeperRoom>, chats: List<Candidate>): String? {
        val fitting = chats.filter { it.isGroup == null || it.isGroup != room.isOneToOne }.map { it.chat }
        val named = fitting.filter { it.title.equals(room.title, ignoreCase = true) }
        if (rooms.count { it.title.equals(room.title, ignoreCase = true) } == 1 && named.size == 1) return named.single().id
        return sharing(told.mapNotNull(::lineOf), named.ifEmpty { fitting })
    }

    /** The only one of [chats] with one of the messages received in [lines]. */
    fun sharing(lines: List<ChatLine>, chats: List<Chat>): String? {
        val received = lines.filter { it.sender.isNotEmpty() && it.text.length >= MIN_SHARED }
        return chats.filter { chat ->
            chat.lines.any { line ->
                line.sender.isNotEmpty() && received.any { abs(it.atMs - line.atMs) < SHARED_MS && isSame(it.text, line.text) }
            }
        }.singleOrNull()?.id
    }
}

/** NotiSync shows here the notifications of another phone, each with the name of its app: "via Teams". */
object MirroredApps {
    private const val NOTISYNC = "notisync"
    private val via = Regex("via\\s+(.+)", RegexOption.IGNORE_CASE)

    /** Null for the notifications of this phone. */
    fun nameOf(packageName: String, subText: String?): String? {
        if (NOTISYNC !in packageName.lowercase(Locale.ROOT)) return null
        val name = via.matchEntire(subText.orEmpty().trim())?.groupValues?.get(1) ?: return null
        return WatchRemoteProtocol.cleanMediaText(name).ifEmpty { null }
    }
}
