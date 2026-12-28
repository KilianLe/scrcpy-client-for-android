package com.scrcpy.remote.wear

import com.scrcpy.remote.session.MirrorViewModel
import com.scrcpy.remote.watch.MediaState
import kotlin.math.abs

/** What is shown of the phone. */
internal enum class MirrorView {
    PHONE,

    /** YouTube's pages, to choose a video in them. */
    SUGGESTIONS,

    /** The top of the phone's screen, where YouTube has its video. */
    VIDEO,

    /** Claude's app, large enough to read a conversation and to answer. */
    CLAUDE,
    ;

    val isYouTube: Boolean get() = this == SUGGESTIONS || this == VIDEO
}

/** Tells when the user has started a video in the mirrored YouTube, from what the phone says it plays. */
internal class VideoPick {
    private var downX = 0
    private var downY = 0
    private var downAt = 0L
    private var tappedAt: Long? = null
    private var started = false
    private var before: String? = null

    /** True once something was tapped and something plays: leaving then takes the video along. */
    var playing = false
        private set

    /** [width] is the one of the picture that [x] and [y] are measured on. */
    fun onTouch(action: Int, x: Int, y: Int, width: Int, now: Long) {
        if (action == MirrorViewModel.ACTION_DOWN) {
            downX = x
            downY = y
            downAt = now
        } else if (action == MirrorViewModel.ACTION_UP) {
            val still = abs(x - downX) * 20 <= width && abs(y - downY) * 20 <= width
            if (still && now - downAt <= TAP_MS) tappedAt = now
        }
    }

    /** True when [media] is a video that was not playing before the last tap. */
    fun isPicked(media: MediaState?, now: Long): Boolean {
        val title = media?.title.orEmpty()
        val tapped = tappedAt?.let { now - it <= START_MS } == true
        playing = tappedAt != null && media?.playing == true
        val picked = started && tapped && media?.playing == true && title.isNotEmpty() && title != before
        // YouTube also plays previews by itself while its page is scrolled.
        if (!started || !tapped) before = title.takeIf { media?.playing == true }
        started = true
        return picked
    }

    private companion object {
        const val TAP_MS = 600L

        /** A video may start with an ad, or take its time. */
        const val START_MS = 10_000L
    }
}
