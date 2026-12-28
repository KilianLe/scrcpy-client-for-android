package com.scrcpy.remote.wear

import android.content.Context
import android.util.Base64
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.Tickets
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.time.LocalDateTime

/** What the remote has to say on the watch face, the most useful first. */
internal sealed interface FaceNews {
    data class Playing(val media: MediaState) : FaceNews
    data class Train(val ticket: Ticket) : FaceNews

    /** Nothing now: the way into the remote. */
    data object Remote : FaceNews

    companion object {
        /** The phone tells each change: after that long without one, it is more likely out of reach. */
        private const val PLAY_SHOWN_MS = 4 * 60 * 60_000L

        /** A pause is only worth a place on the face while the user may still come back to it. */
        private const val PAUSE_SHOWN_MS = 60 * 60_000L

        /** A ticket still serves on board. */
        private const val TRIP_HOURS = 3L

        /** [sinceMs]: for how long [media] has been as it is. */
        fun of(media: MediaState?, sinceMs: Long, tickets: List<Ticket>, now: LocalDateTime): FaceNews {
            if (media?.playing == true && sinceMs in 0..PLAY_SHOWN_MS) return Playing(media)
            val train = Tickets.toCome(tickets, now).firstOrNull { ticket ->
                val leaves = ticket.time?.let(ticket.day::atTime)
                Tickets.isToday(ticket, now) && (leaves == null || now < leaves.plusHours(TRIP_HOURS))
            }
            return when {
                train != null -> Train(train)
                media?.playing == false && sinceMs in 0..PAUSE_SHOWN_MS -> Playing(media)
                else -> Remote
            }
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

/** What played on the phone the last time it told, and when that was. */
internal class PlayingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("playing", Context.MODE_PRIVATE)

    val sinceMs: Long get() = System.currentTimeMillis() - prefs.getLong(KEY_TIME, 0L)

    fun load(): MediaState? = prefs.getString(KEY_NEWS, null)
        ?.let { WatchRemoteProtocol.decodeReply(Base64.decode(it, Base64.NO_WRAP)) }?.media

    /** [news] is a reply of [WatchRemoteProtocol]; without a title, nothing plays any more. */
    fun save(news: ByteArray) {
        if (WatchRemoteProtocol.decodeReply(news) == null) return
        prefs.edit().putString(KEY_NEWS, Base64.encodeToString(news, Base64.NO_WRAP))
            .putLong(KEY_TIME, System.currentTimeMillis()).apply()
    }

    private companion object {
        const val KEY_NEWS = "news"
        const val KEY_TIME = "time"
    }
}
