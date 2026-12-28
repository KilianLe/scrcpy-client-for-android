package com.scrcpy.remote.companion

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.Suggestion
import com.scrcpy.remote.watch.Suggestions
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/**
 * What YouTube's app shows on this phone, already signed in to the user's account: the button that
 * ends an ad, and the videos it suggests. Read only when the watch asks for it, and kept nowhere.
 */
internal object YouTubeScreen {
    /** Names YouTube has given its button over the years. */
    private val skipButtons = listOf("skip_ad_button", "modern_skip_ad_button", "modern_skip_ad_text", "ad_skip_button")

    /** Only on the screen during an ad. */
    private val adSigns = listOf("ad_progress_text", "ad_countdown", "player_learn_more_button")

    /** From the text of a button up to what reacts to a touch. */
    private const val MAX_PARENTS = 5
    private const val MAX_NODES = 1_500
    private const val MAX_SCROLLS = 5
    private const val READING_MS = 7_000L
    private const val LOADING_MS = 300L

    /** For the list to stop and its pictures to load. */
    private const val SCROLL_MS = 900L
    private const val PICTURE_TIMEOUT_MS = 1_500L
    private const val PICTURE_WIDTH = 176

    private class Card(val node: AccessibilityNodeInfo, val bounds: Rect, val video: Suggestion)

    /** Shapes and names of what was on the screen when no video was found, without any of its text. */
    @Volatile
    var lastFailure: String? = null
        private set

    val isReadable: Boolean get() = YouTubeAccessService.current != null

    fun ad(): AdState {
        val window = YouTubeAccessService.current?.youTubeWindow() ?: return AdState.NONE
        return when {
            find(window, skipButtons) != null -> AdState.SKIPPABLE
            find(window, adSigns) != null -> AdState.PLAYING
            else -> AdState.NONE
        }
    }

    fun skipAd() {
        val window = YouTubeAccessService.current?.youTubeWindow() ?: return
        find(window, skipButtons)?.let(::press)
    }

    /** The videos of the list on the screen, scrolled through until there are enough of them. */
    suspend fun suggestions(): List<RemoteResult> {
        val found = LinkedHashMap<String, RemoteResult>()
        val end = SystemClock.elapsedRealtime() + READING_MS
        var scrolls = 0
        while (SystemClock.elapsedRealtime() < end) {
            val service = YouTubeAccessService.current ?: break
            val cards = service.youTubeWindow()?.let(::cardsIn).orEmpty()
            if (cards.isEmpty()) {
                delay(LOADING_MS)
                continue
            }
            val screen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                withTimeoutOrNull(PICTURE_TIMEOUT_MS) { service.picture() }
            } else {
                null
            }
            val scrollable = scrollableAbove(cards.first().node)
            val top = scrollable?.let(::boundsOf)?.top ?: 0
            for (card in cards) {
                // A video first seen at the edge of the screen gets its picture on the next page.
                if (found[card.video.id]?.picture != null) continue
                found[card.video.id] = RemoteResult(
                    ResultKind.SUGGESTION, card.video.id, card.video.title, card.video.subtitle,
                    screen?.let { thumbnail(it, card.bounds, top) },
                )
            }
            if (found.size >= WatchRemoteProtocol.MAX_SUGGESTIONS || scrolls == MAX_SCROLLS) break
            if (scrollable?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != true) break
            scrolls++
            delay(SCROLL_MS)
        }
        lastFailure = if (found.isEmpty()) outline() else null
        return found.values.take(WatchRemoteProtocol.MAX_SUGGESTIONS)
    }

    /** Looks for a video of [suggestions] back up the list, then further down, and presses it. */
    suspend fun play(id: String): Boolean {
        for (direction in listOf(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        )) {
            for (scroll in 0..MAX_SCROLLS) {
                val cards = YouTubeAccessService.current?.youTubeWindow()?.let(::cardsIn).orEmpty()
                cards.firstOrNull { it.video.id == id }?.let { return press(it.node) }
                val list = cards.firstOrNull()?.let { scrollableAbove(it.node) } ?: return false
                if (!list.performAction(direction)) break
                delay(SCROLL_MS / 2)
            }
        }
        return false
    }

    private fun find(window: AccessibilityNodeInfo, names: List<String>): AccessibilityNodeInfo? =
        names.firstNotNullOfOrNull { name ->
            window.findAccessibilityNodeInfosByViewId("${StoredShortcuts.YOUTUBE_PACKAGE}:id/$name")
                .orEmpty().firstOrNull { it.isVisibleToUser }
        }

    private fun press(node: AccessibilityNodeInfo): Boolean =
        generateSequence(node) { it.parent }.take(MAX_PARENTS)
            .any { it.isClickable && it.performAction(AccessibilityNodeInfo.ACTION_CLICK) } ||
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)

    /** From the top of the screen to its bottom. Told apart from buttons by their size and their text. */
    private fun cardsIn(window: AccessibilityNodeInfo): List<Card> {
        val width = boundsOf(window).width()
        val cards = mutableListOf<Card>()
        visit(window) { node, _ ->
            val bounds = boundsOf(node)
            val large = bounds.width() * 5 >= width * 2 && bounds.height() * 5 >= bounds.width()
            val video = if (large) node.contentDescription?.let { Suggestions.read(it.toString()) } else null
            if (video != null) cards += Card(node, bounds, video)
            video == null
        }
        // Most ads look like the videos around them, except that they do not tell their length.
        val videos = if (cards.any { it.video.timed }) cards.filter { it.video.timed } else cards
        return videos.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    }

    /** Goes through what is on the screen, and into a part of it only if [action] returns true. */
    private fun visit(window: AccessibilityNodeInfo, action: (AccessibilityNodeInfo, depth: Int) -> Boolean) {
        val waiting = ArrayDeque(listOf(window to 0))
        var seen = 0
        while (waiting.isNotEmpty() && seen++ < MAX_NODES) {
            val (node, depth) = waiting.removeLast()
            if (!node.isVisibleToUser || !action(node, depth)) continue
            for (index in node.childCount - 1 downTo 0) node.getChild(index)?.let { waiting.addLast(it to depth + 1) }
        }
    }

    private fun scrollableAbove(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        generateSequence(node.parent) { it.parent }.take(MAX_NODES).firstOrNull { it.isScrollable }

    private fun boundsOf(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    /** The 16:9 picture that takes the top of a card, or null when the card is not whole on the screen. */
    private fun thumbnail(screen: Bitmap, card: Rect, listTop: Int): String? {
        val height = card.width() * 9 / 16
        if (card.top <= listTop || card.height() < height || card.left < 0) return null
        if (card.right > screen.width || card.top + height > screen.height) return null
        val cut = Bitmap.createBitmap(screen, card.left, card.top, card.width(), height)
        val small = Bitmap.createScaledBitmap(cut, PICTURE_WIDTH, PICTURE_WIDTH * 9 / 16, true)
        return listOf(60, 45, 30).firstNotNullOfOrNull { quality ->
            val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            Base64.encodeToString(jpeg, Base64.NO_WRAP)
                .takeIf { it.length <= WatchRemoteProtocol.MAX_SUGGESTION_PICTURE_LENGTH }
        }
    }

    /** Every letter becomes an x and every digit a 0: enough to see how YouTube is built today. */
    private fun outline(): String = buildString {
        val window = YouTubeAccessService.current?.youTubeWindow()
        if (window == null) {
            append("YouTube is not on the screen")
            return@buildString
        }
        visit(window) { node, depth ->
            val name = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val text = node.contentDescription?.toString().orEmpty().take(120)
                .replace(Regex("\\p{L}"), "x").replace(Regex("\\d"), "0")
            if (name.isNotEmpty() || text.isNotEmpty() || node.isScrollable) {
                val bounds = boundsOf(node)
                append(" ".repeat(depth)).append(node.className?.toString()?.substringAfterLast('.'))
                append(" #").append(name).append(' ').append(bounds.width()).append('x').append(bounds.height())
                if (node.isScrollable) append(" scrolls")
                if (node.isClickable) append(" clicks")
                append(" \"").append(text).append("\"\n")
            }
            length < MAX_OUTLINE
        }
    }

    private const val MAX_OUTLINE = 12_000
}
