package com.scrcpy.remote.wear

import android.content.Context
import android.util.Base64
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.Tickets
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.time.LocalDateTime

/** What the remote has to say on the watch face, the most useful first. */
internal sealed interface FaceNews {
    data class Playing(val media: MediaState) : FaceNews
    data class Train(val ticket: Ticket) : FaceNews

    data class Messages(val unread: Int) : FaceNews

    /** Nothing now: the way into the remote. */
    data object Remote : FaceNews

    companion object {
        /** The phone tells each change: after that long without one, it is more likely out of reach. */
        private const val PLAY_SHOWN_MS = 4 * 60 * 60_000L

        /** A pause is only worth a place on the face while the user may still come back to it. */
        private const val PAUSE_SHOWN_MS = 60 * 60_000L

        /** For that long after a message came, it goes before all the rest. */
        const val MESSAGE_FIRST_MS = 30 * 60_000L

        /** A ticket still serves on board. */
        private const val TRIP_HOURS = 3L

        /** [sinceMs]: for how long [media] has been as it is, and [unreadMs]: since the last of the [unread] messages. */
        fun of(
            media: MediaState?,
            sinceMs: Long,
            tickets: List<Ticket>,
            now: LocalDateTime,
            unread: Int = 0,
            unreadMs: Long = 0L,
            first: FaceFirst = FaceFirst.AUTO,
        ): FaceNews {
            val messages = Messages(unread).takeIf { unread > 0 }
            val playing = media?.takeIf { it.playing && sinceMs in 0..PLAY_SHOWN_MS }?.let(::Playing)
            val train = Tickets.toCome(tickets, now).firstOrNull { ticket ->
                val leaves = ticket.time?.let(ticket.day::atTime)
                Tickets.isToday(ticket, now) && (leaves == null || now < leaves.plusHours(TRIP_HOURS))
            }?.let(::Train)
            val chosen = when (first) {
                FaceFirst.AUTO -> null
                FaceFirst.MESSAGES -> messages
                FaceFirst.PLAYING -> playing
                FaceFirst.TICKET -> train
            }
            return chosen
                ?: messages?.takeIf { unreadMs in 0..MESSAGE_FIRST_MS }
                ?: playing
                ?: train
                ?: messages
                ?: media?.takeIf { !it.playing && sinceMs in 0..PAUSE_SHOWN_MS }?.let(::Playing)
                ?: Remote
        }

        /** The end of a title such as "Paris \u2192 Lyon", or all of another one. */
        fun destination(title: String): String = title.split(" \u2192 ", " - ").last().ifEmpty { title }

        /** The first words of [text]: the places for a short text hold about ten letters. */
        fun shortened(text: String): String {
            if (text.length <= SHORT_LENGTH) return text
            val words = text.take(SHORT_LENGTH + 1).substringBeforeLast(' ', "")
            return words.trimEnd(' ', ',', ':', '-', '|').ifEmpty { text.take(SHORT_LENGTH - 1) + "\u2026" }
        }

        private const val SHORT_LENGTH = 10
    }
}

/** What plays on the phone, as far as the watch knows without asking. */
internal fun playingNow(context: Context): MediaState? {
    val store = PlayingStore(context)
    val media = store.load()
    val news = FaceNews.of(media, store.sinceMs(media), emptyList(), LocalDateTime.now())
    return (news as? FaceNews.Playing)?.media?.takeIf { it.playing }
}

/**
 * How many messages wait to be read in each conversation, for the face and the tile to know it even
 * once this process is gone. Nothing else of the messages is written: the ids tell nothing of them.
 */
internal class UnreadStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("unread", Context.MODE_PRIVATE)

    private val counts: Map<String, Int>
        get() = prefs.all.filterKeys(Chats::isValidId).mapNotNull { (id, count) -> (count as? Int)?.let { id to it } }.toMap()

    val count: Int get() = counts.values.sum()

    /** Since the last one came. */
    val sinceMs: Long get() = System.currentTimeMillis() - prefs.getLong(KEY_TIME, 0L)

    /** True when something has changed. What comes in the [quiet] conversations is counted, and is no news. */
    @Synchronized
    fun save(told: Map<String, Int>, isAll: Boolean, quiet: Set<String> = emptySet()): Boolean {
        val before = counts
        val now = (if (isAll) told else before + told).filterValues { it > 0 }
        if (now == before) return false
        val edit = prefs.edit().clear()
        val hasNew = now.any { (id, count) -> id !in quiet && count > (before[id] ?: 0) }
        edit.putLong(KEY_TIME, if (hasNew) System.currentTimeMillis() else prefs.getLong(KEY_TIME, 0L))
        now.forEach { (id, count) -> edit.putInt(id, count) }
        edit.apply()
        return true
    }

    private companion object {
        const val KEY_TIME = "time"
    }
}

/** What played on the phone the last time it was heard of. */
internal class PlayingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("playing", Context.MODE_PRIVATE)

    /** Since the phone was heard of, however little it had to say. */
    val heardMs: Long get() = System.currentTimeMillis() - prefs.getLong(KEY_HEARD, 0L)

    /** Since what [load] gives has been so: a pause grows old, while what plays is only to be confirmed. */
    fun sinceMs(media: MediaState?): Long =
        if (media?.playing == true) heardMs else System.currentTimeMillis() - prefs.getLong(KEY_TIME, 0L)

    fun load(): MediaState? = prefs.getString(KEY_NEWS, null)
        ?.let { WatchRemoteProtocol.decodeReply(Base64.decode(it, Base64.NO_WRAP)) }?.media

    /** Null when nothing plays. True when the face has something else to show. */
    fun save(media: MediaState?): Boolean {
        val shown = media?.forFace()
        val now = System.currentTimeMillis()
        if (shown == load()) {
            if (heardMs !in 0..HEARD_STEP_MS) prefs.edit().putLong(KEY_HEARD, now).apply()
            return false
        }
        val status = if (shown == null) RemoteStatus.NO_MEDIA else RemoteStatus.MEDIA
        val news = WatchRemoteProtocol.encodeReply(RemoteReply(WatchRemoteProtocol.NO_REQUEST, status, media = shown))
        prefs.edit().putString(KEY_NEWS, Base64.encodeToString(news, Base64.NO_WRAP))
            .putLong(KEY_TIME, now).putLong(KEY_HEARD, now).apply()
        return true
    }

    private companion object {
        const val KEY_NEWS = "news"
        const val KEY_TIME = "time"
        const val KEY_HEARD = "heard"

        /** The player asks every few seconds, which is no reason to write each time. */
        const val HEARD_STEP_MS = 30_000L
    }
}
