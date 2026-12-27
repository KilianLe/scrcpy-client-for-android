package com.scrcpy.remote.companion

import android.util.Log
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.Lyrics
import com.scrcpy.remote.watch.WatchSearchUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

/** What identifies a song for the lyrics database. */
internal data class Song(val title: String, val artist: String, val album: String?, val durationMs: Long)

/**
 * Timed lyrics from LRCLIB, for the song that is playing only. Fetched in the background, because
 * the database can take seconds and the watch's other commands wait behind the one being answered.
 */
internal object LyricsCatalogue {
    private const val TAG = "LyricsCatalogue"
    private const val TIMEOUT_MS = 6_000

    /** LRCLIB asks programs to say what they are. */
    private val headers = mapOf("User-Agent" to "ScrcpyWatchRemote/1")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var current: Song? = null
    private var lines: List<LyricLine>? = null

    /** Null while they are being fetched; empty when there are none. */
    @Synchronized
    fun linesFor(song: Song): List<LyricLine>? {
        if (song != current) {
            current = song
            lines = null
            scope.launch { keep(song, fetch(song)) }
        }
        return lines
    }

    @Synchronized
    private fun keep(song: Song, found: List<LyricLine>) {
        if (song == current) lines = found
    }

    private fun fetch(song: Song): List<LyricLine> {
        // Services do not always name an album alike, so a miss is tried again without it.
        for (album in listOf(song.album, null).distinct()) {
            val answer = try {
                RemoteHttp.get(
                    WatchSearchUrls.lyrics(song.title, song.artist, album, (song.durationMs + 500) / 1_000),
                    headers,
                    timeoutMs = TIMEOUT_MS,
                )
            } catch (e: IOException) {
                Log.w(TAG, "The lyrics could not be read: ${e.javaClass.simpleName}")
                return emptyList()
            }
            if (answer.ok) {
                val found = Lyrics.parse(answer.text())
                if (found.isNotEmpty()) return found
            }
        }
        return emptyList()
    }
}
