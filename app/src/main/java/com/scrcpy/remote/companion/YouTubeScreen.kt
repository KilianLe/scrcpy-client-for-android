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
 * ends an ad, and the videos it suggests. Read only when the watch asks for it; nothing is saved.
 */
internal object YouTubeScreen {
    /** Names YouTube has given its button over the years. */
    private val skipButtons = listOf("skip_ad_button", "modern_skip_ad_button", "modern_skip_ad_text", "ad_skip_button")

    /** Only on the screen during an ad. */
    private val adSigns = listOf("ad_progress_text", "ad_countdown", "player_learn_more_button")

    private val playButtons = listOf("player_control_play_pause_replay_button", "player_control_play_pause_replay_button_touch_area")

    /** From the text of a button up to what reacts to a touch. */
    private const val MAX_PARENTS = 5
    private const val MAX_NODES = 1_500
    private const val MAX_SCROLLS = 8
    private const val MAX_LISTS = 3
    private const val MAX_KNOWN = 60

    /** With the time to open YouTube, less than the watch waits for an answer. */
    private const val READING_MS = 6_000L
    private const val MORE_MS = 3_000L

    /** After that, an empty page is one whose first videos are further down. */
    private const val LOADING_MS = 2_500L
    private const val POLL_MS = 150L

    /** For YouTube to leave by itself what it was showing before. */
    private const val COVERED_MS = 600L
    private const val SCROLL_MS = 1_000L

    /** For the pictures of a page that has just stopped. */
    private const val PICTURE_MS = 250L
    private const val PICTURE_TIMEOUT_MS = 1_500L
    private const val PICTURE_WIDTH = 176

    private class Card(val node: AccessibilityNodeInfo, val bounds: Rect, val video: Suggestion)

    /** Fewer videos than that are a failure to look into. */
    private const val ENOUGH = 3

    /** The videos the watch already has from this page. */
    private val given = mutableSetOf<String>()

    /** The latest ones from any page, to find a video again once YouTube shows something else. */
    private val known = LinkedHashMap<String, RemoteResult>()

    /** One of the videos of the page was opened, so the page is not on the screen any more. */
    private var left = false

    /** What was tried since the page was opened, for [lastFailure]. */
    private val steps = mutableListOf<String>()

    /** Shapes and names of what was on the screen when videos were missing, without any of its text. */
    @Volatile
    var lastFailure: String? = null
        private set

    val isReadable: Boolean get() = YouTubeAccessService.current != null

    /** On the whole screen. Unknown, and so false, without the accessibility service. */
    val isInFront: Boolean get() = YouTubeAccessService.current?.youTubeWindow() != null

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

    /** False when its button is not on the screen. */
    fun pressPlay(): Boolean {
        val window = YouTubeAccessService.current?.youTubeWindow() ?: return false
        return find(window, playButtons)?.let(::press) == true
    }

    /**
     * The videos on the screen or, with [more], the next ones down the list. Answers as soon as it
     * has some: the watch shows them and asks again.
     */
    suspend fun suggestions(more: Boolean): List<RemoteResult> {
        if (!more) {
            given.clear()
            steps.clear()
            left = false
            lastFailure = null
        }
        val found = mutableListOf<RemoteResult>()
        val doubtful = LinkedHashMap<String, RemoteResult>()
        val start = SystemClock.elapsedRealtime()
        var scrolls = more
        var closed = false
        while (SystemClock.elapsedRealtime() - start < if (more) MORE_MS else READING_MS) {
            if (scrolls && !scrollPage(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
            val window = YouTubeAccessService.current?.youTubeWindow()
            val cards = window?.let(::cardsIn).orEmpty()
            val (videos, others) = cards.partition { it.video.timed }
            val new = videos.filter { it.video.id !in given }
            steps += "${SystemClock.elapsedRealtime() - start} ms: ${videos.size} videos, ${new.size} new, ${others.size} others"
            if (window != null && new.isNotEmpty()) {
                val screen = picture()
                val list = listsIn(window).firstOrNull()?.let(::boundsOf) ?: boundsOf(window)
                new.mapTo(found) { resultOf(it, screen, list) }
                break
            }
            others.forEach { doubtful[it.video.id] = resultOf(it, null, Rect()) }
            val covered = window != null && cards.isEmpty() && showsPictures(window)
            if (covered && !closed && SystemClock.elapsedRealtime() - start > COVERED_MS) {
                closed = true
                steps += "a picture hides the page: ${YouTubeAccessService.current?.goBack()}"
                delay(SCROLL_MS)
                continue
            }
            // The page may still be loading.
            scrolls = more || cards.isNotEmpty() || SystemClock.elapsedRealtime() - start > LOADING_MS
            if (!scrolls) delay(POLL_MS)
        }
        // A single one is most likely an ad; several are a page whose texts have changed.
        if (found.isEmpty() && !more && doubtful.size >= ENOUGH) found += doubtful.values
        found.mapTo(given) { it.id }
        found.forEach { known[it.id] = it.copy(picture = null) }
        while (known.size > MAX_KNOWN) known.remove(known.keys.first())
        if (given.size >= ENOUGH) lastFailure = null else if (found.isEmpty()) lastFailure = report()
        return found.take(WatchRemoteProtocol.MAX_SUGGESTIONS)
    }

    fun knownVideo(id: String): RemoteResult? = known[id]

    /** Whether the page a video was read from should still be there. */
    fun stillShows(id: String): Boolean = !left && id in given && isInFront

    /** Looks for a video of [suggestions] back up the list, then further down, and presses it. */
    suspend fun play(id: String): Boolean {
        for (direction in listOf(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        )) {
            for (scroll in 0..MAX_SCROLLS) {
                val card = cardOf(id)
                if (card != null) {
                    // YouTube may obey and still say that it did not.
                    left = press(card.node) || run { delay(SCROLL_MS); cardOf(id) == null }
                    return left
                }
                if (!scrollPage(direction)) break
            }
        }
        return false
    }

    private fun cardOf(id: String): Card? =
        YouTubeAccessService.current?.youTubeWindow()?.let(::cardsIn)?.firstOrNull { it.video.id == id }

    private fun resultOf(card: Card, screen: Bitmap?, list: Rect) = RemoteResult(
        ResultKind.SUGGESTION, card.video.id, card.video.title, card.video.subtitle,
        screen?.let { thumbnail(it, card.bounds, list) },
    )

    private suspend fun picture(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        delay(PICTURE_MS)
        return withTimeoutOrNull(PICTURE_TIMEOUT_MS) { YouTubeAccessService.current?.picture() }
    }

    /**
     * Scrolls the page itself. A list can agree to scroll without the page moving, as the pictures
     * of an ad do, so what counts is where the videos end up.
     */
    private suspend fun scrollPage(direction: Int): Boolean {
        val window = YouTubeAccessService.current?.youTubeWindow() ?: return false
        val before = places(window)
        for (list in listsIn(window).take(MAX_LISTS)) {
            val bounds = boundsOf(list)
            val moved = list.performAction(direction) && hasMoved(before)
            steps += "scroll ${bounds.width()}x${bounds.height()}: ${if (moved) "moved" else "still"}"
            if (moved) return true
        }
        return false
    }

    /** Waits for the page to leave [before] and then to stop. */
    private suspend fun hasMoved(before: List<Any>): Boolean {
        val end = SystemClock.elapsedRealtime() + SCROLL_MS
        var last = before
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            val now = YouTubeAccessService.current?.youTubeWindow()?.let(::places) ?: return false
            if (now == last && now != before) return true
            last = now
        }
        return last != before
    }

    /** Where each card is or, when none is known, where everything is. */
    private fun places(window: AccessibilityNodeInfo): List<Any> {
        val cards = cardsIn(window).map { it.video.id to it.bounds.top }
        if (cards.isNotEmpty()) return cards
        val tops = mutableListOf<Int>()
        visit(window) { node, _ -> tops.add(boundsOf(node).top) }
        return tops
    }

    /** What scrolls up and down, the list of videos first: it is tall, and inside the others. */
    private fun listsIn(window: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val half = boundsOf(window).height() / 2
        val lists = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        visit(window) { node, depth ->
            val sideways = isRow(node) || boundsOf(node).let { it.height() * 2 < it.width() }
            if (node.isScrollable && !sideways) lists += node to depth
            true
        }
        return lists.sortedWith(compareBy({ boundsOf(it.first).height() < half }, { -it.second })).map { it.first }
    }

    private fun isRow(node: AccessibilityNodeInfo): Boolean =
        node.collectionInfo?.let { it.columnCount > 1 && it.rowCount <= 1 } == true

    /** The pictures of a post or of an ad, open on the whole screen: one leafs through them sideways. */
    private fun showsPictures(window: AccessibilityNodeInfo): Boolean {
        val height = boundsOf(window).height()
        var pictures = false
        visit(window) { node, _ ->
            if (node.isScrollable && isRow(node) && boundsOf(node).height() * 4 >= height * 3) pictures = true
            !pictures
        }
        return pictures && listsIn(window).isEmpty()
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
            val video = if (large) textOf(node)?.let(Suggestions::read) else null
            if (video != null) cards += Card(node, bounds, video)
            video == null
        }
        return cards.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    }

    private fun textOf(node: AccessibilityNodeInfo): String? =
        (node.contentDescription ?: node.text)?.toString()?.takeIf { it.isNotBlank() }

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

    private fun boundsOf(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    /**
     * The 16:9 picture that takes the top of a card. The bottom of [list] may cut a little of it,
     * and then a smaller part with the same shape is taken; null when too much is missing.
     */
    private fun thumbnail(screen: Bitmap, card: Rect, list: Rect): String? {
        val height = card.width() * 9 / 16
        if (card.top <= list.top || card.left < 0 || card.right > screen.width) return null
        val shown = minOf(height, card.height(), screen.height - card.top)
        if (shown < height && (card.bottom < list.bottom || shown * 4 < height * 3)) return null
        val width = shown * 16 / 9
        val cut = Bitmap.createBitmap(screen, card.left + (card.width() - width) / 2, card.top, width, shown)
        val small = Bitmap.createScaledBitmap(cut, PICTURE_WIDTH, PICTURE_WIDTH * 9 / 16, true)
        return listOf(60, 45, 30).firstNotNullOfOrNull { quality ->
            val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            Base64.encodeToString(jpeg, Base64.NO_WRAP)
                .takeIf { it.length <= WatchRemoteProtocol.MAX_SUGGESTION_PICTURE_LENGTH }
        }
    }

    /** Every letter becomes an x and every digit a 0: enough to see how YouTube is built today. */
    private fun report(): String = buildString {
        steps.forEach { append(it).append('\n') }
        val window = YouTubeAccessService.current?.youTubeWindow()
        if (window == null) {
            append("YouTube is not on the screen")
            return@buildString
        }
        visit(window) { node, depth ->
            val name = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val text = textOf(node).orEmpty().take(120)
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
