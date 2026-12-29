package com.scrcpy.remote.companion

import android.content.Context
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.MediaState
import kotlin.math.abs

/**
 * The video YouTube was left on, to go on with it once YouTube has forgotten it. Only the latest
 * one, in the app's own file, which goes in no backup.
 */
internal object LastVideo {
    /** The position moves all the time, which is no reason to write each time. */
    private const val STEP_MS = 10_000L

    /** Nothing is left to go on with this close to the end. */
    private const val END_MS = 15_000L

    /** Where the video with this id is to start, for as long as no other one is opened. */
    @Volatile
    private var start: Pair<String, Long>? = null

    fun load(context: Context): MediaState? = RemoteShortcutStore(context).lastVideo

    fun keep(context: Context, media: MediaState) {
        if (media.title.isEmpty() || media.ad != AdState.NONE) return
        val store = RemoteShortcutStore(context)
        val known = store.lastVideo?.takeIf { it.title == media.title && it.artist == media.artist }
        if (media.durationMs > 0 && media.positionMs > media.durationMs - END_MS) {
            if (known != null) store.lastVideo = null
            return
        }
        if (known != null) {
            if (abs(known.positionMs - media.positionMs) < STEP_MS) return
            // YouTube has just come back and does not know yet where it was.
            if (!media.playing && media.positionMs == 0L) return
        }
        store.lastVideo = media.copy(playing = false)
    }

    fun startAt(id: String, positionMs: Long) {
        start = id to positionMs
    }

    fun startOf(id: String): Long = start?.takeIf { it.first == id }?.second ?: 0L

    fun forgetStart() {
        start = null
    }
}
