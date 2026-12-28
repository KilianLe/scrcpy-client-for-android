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
import com.scrcpy.remote.watch.VideoAction
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.YouTubeWords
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

    private val likeButtons = listOf("like_button")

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

    /** For the page of the video to be there, scrolled back to its top. */
    private const val REACH_MS = 3_000L
    private const val MAX_ROW_SCROLLS = 3

    /** For YouTube to show its lists, then to close them. */
    private const val SAVE_MS = 4_000L

    /** Where the button of a card's own menu is, across the card. */
    private const val MENU_FROM = 0.8f

    /** A [node] together with what YouTube says it is. */
    private class Labelled(val node: AccessibilityNodeInfo, val text: String)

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

    /** Shapes and names of what was on the screen when videos were missing, with its texts masked. */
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

    /** Presses a video of [suggestions]. */
    suspend fun play(id: String): Boolean {
        val card = reach(id) ?: return false
        // YouTube may obey and still say that it did not.
        left = press(card.node) || run { delay(SCROLL_MS); cardOf(id) == null }
        return left
    }

    /** Looks for a video of [suggestions] back up the list, then further down. */
    private suspend fun reach(id: String): Card? {
        for (direction in listOf(
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        )) {
            for (scroll in 0..MAX_SCROLLS) {
                cardOf(id)?.let { return it }
                if (!scrollPage(direction)) break
            }
        }
        return null
    }

    /** Whether YouTube shows a video with its buttons, and not only in a corner of another page. */
    suspend fun showsVideo(): Boolean = reachLikeButton() != null

    /** Presses a button under the video that YouTube shows. False when it was not found. */
    suspend fun onCurrentVideo(action: VideoAction): Boolean {
        val like = reachLikeButton() ?: return failed("no page of a video")
        if (action == VideoAction.LIKE) return isOn(like) || press(like.node)
        val row = boundsOf(like.node)
        for (scroll in 0..MAX_ROW_SCROLLS) {
            val window = YouTubeAccessService.current?.youTubeWindow() ?: break
            val save = labelledIn(window)
                .firstOrNull { YouTubeWords.isSave(it.text) && boundsOf(it.node).centerY() in row.top..row.bottom }
            if (save != null) {
                val before = textsIn(window)
                return press(save.node) && settle(before, savePressed = true)
            }
            // The buttons are in a row that may go on beyond the edge of the screen.
            if (rowAt(window, row)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != true) break
            delay(SCROLL_MS)
        }
        return failed("no button to save")
    }

    /** Keeps a video of [suggestions] for later, through the menu of its card. */
    suspend fun saveForLater(id: String): Boolean {
        for (attempt in 1..2) {
            val card = reach(id) ?: return failed("the video is gone")
            val window = YouTubeAccessService.current?.youTubeWindow() ?: return false
            val menu = menuOf(window, card)
            if (menu != null) {
                val before = textsIn(window)
                return press(menu) && settle(before, savePressed = false)
            }
            // The bottom of the screen may hide it.
            if (!scrollPage(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
        }
        return failed("no menu on the card")
    }

    /** The first button under a video, which tells that its page is on the screen. */
    private suspend fun reachLikeButton(): Labelled? {
        val end = SystemClock.elapsedRealtime() + REACH_MS
        var turned = false
        while (SystemClock.elapsedRealtime() < end) {
            val window = YouTubeAccessService.current?.youTubeWindow()
            if (window != null) {
                find(window, likeButtons)?.let { return Labelled(it, textOf(it).orEmpty()) }
                labelledIn(window).firstOrNull { YouTubeWords.isLike(it.text) }?.let { return it }
                val bounds = boundsOf(window)
                if (bounds.width() > bounds.height() && !turned) {
                    // A video on the whole of a phone held sideways has no button of its own.
                    turned = true
                    YouTubeAccessService.current?.goBack()
                } else if (scrollPage(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                    continue
                }
            }
            delay(POLL_MS)
        }
        return null
    }

    /**
     * Follows what YouTube shows once a button was pressed: a message that all is done, or its
     * lists to choose from. [before]: what could be read until then.
     */
    private suspend fun settle(before: Set<String>, savePressed: Boolean): Boolean {
        var saving = savePressed
        var changing = false
        var chosen = false
        val end = SystemClock.elapsedRealtime() + SAVE_MS
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            val window = YouTubeAccessService.current?.youTubeWindow() ?: continue
            val new = labelledIn(window, small = false).filter { it.text !in before }
            if (new.any { YouTubeWords.isSavedForLater(it.text) }) return true
            val later = new.firstOrNull { YouTubeWords.isWatchLater(it.text) }
            if (later == null) {
                // The list closes by itself once it has been chosen.
                if (chosen) return true
                val save = new.firstOrNull { !saving && YouTubeWords.isSave(it.text) }
                val change = new.firstOrNull { !changing && YouTubeWords.isChange(it.text) }
                if (save != null) saving = press(save.node) else if (change != null) changing = press(change.node)
            } else if (YouTubeWords.isRemoval(later.text) || isOn(later)) {
                YouTubeAccessService.current?.goBack()
                return true
            } else if (!chosen) {
                chosen = press(later.node)
            }
        }
        if (!chosen) failed("nothing to choose")
        // Whatever still covers the page is not to be left there.
        val window = YouTubeAccessService.current?.youTubeWindow()
        if (window != null && textsIn(window).none { it in before }) YouTubeAccessService.current?.goBack()
        return chosen
    }

    private fun failed(reason: String): Boolean {
        steps.clear()
        steps += reason
        lastFailure = report()
        return false
    }

    private fun isOn(button: Labelled): Boolean =
        button.node.isChecked || button.node.isSelected || YouTubeWords.isOn(button.text)

    private fun textsIn(window: AccessibilityNodeInfo): Set<String> =
        labelledIn(window, small = false).mapTo(mutableSetOf()) { it.text }

    /** [small] leaves out what is too wide to be one button among others. */
    private fun labelledIn(window: AccessibilityNodeInfo, small: Boolean = true): List<Labelled> {
        val width = boundsOf(window).width()
        val found = mutableListOf<Labelled>()
        visit(window) { node, _ ->
            val text = textOf(node)
            if (text != null && (!small || boundsOf(node).width() * 2 < width)) found += Labelled(node, text)
            true
        }
        return found
    }

    /** What scrolls sideways through the middle of [place]. */
    private fun rowAt(window: AccessibilityNodeInfo, place: Rect): AccessibilityNodeInfo? {
        var row: AccessibilityNodeInfo? = null
        visit(window) { node, _ ->
            val bounds = boundsOf(node)
            if (node.isScrollable && bounds.contains(bounds.centerX(), place.centerY()) &&
                (isRow(node) || bounds.height() * 2 < bounds.width())
            ) {
                row = node
            }
            true
        }
        return row
    }

    /** A small button at the end of the card, named or not. */
    private fun menuOf(window: AccessibilityNodeInfo, card: Card): AccessibilityNodeInfo? {
        val found = mutableListOf<AccessibilityNodeInfo>()
        visit(window) { node, _ ->
            val bounds = boundsOf(node)
            val atEnd = bounds.centerX() > card.bounds.left + card.bounds.width() * MENU_FROM
            if (node.isClickable && atEnd && bounds.width() * 4 < card.bounds.width() &&
                card.bounds.contains(bounds.centerX(), bounds.centerY())
            ) {
                found += node
            }
            true
        }
        // The picture may have buttons of its own, above.
        return found.maxByOrNull { boundsOf(it).centerY() }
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

    /** Letters become x and digits 0, but for the names of buttons: enough to see how YouTube is built today. */
    private fun report(): String = buildString {
        steps.forEach { append(it).append('\n') }
        val window = YouTubeAccessService.current?.youTubeWindow()
        if (window == null) {
            append("YouTube is not on the screen")
            return@buildString
        }
        visit(window) { node, depth ->
            val name = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val text = YouTubeWords.masked(textOf(node).orEmpty().take(120))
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
