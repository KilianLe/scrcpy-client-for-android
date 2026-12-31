package com.scrcpy.remote.companion

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.ReactionWords
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * Puts a reaction on a message in Messenger's own app, which has no other way for it: finds the
 * message by its text, holds it, and presses the reaction by its name. In doubt it does nothing.
 */
internal object ChatScreen {
    const val MESSENGER = "com.facebook.orca"

    /** With the time to open Messenger, less than the watch waits for an answer. */
    private const val ALL_MS = 9_000L
    private const val REACH_MS = 5_000L

    /** After that, a message that is not there is further up. */
    private const val LOADING_MS = 2_000L
    private const val MAX_SCROLLS = 3

    /** For the page to stop moving and show its messages, before it is scrolled again. */
    private const val SCROLLING_MS = 700L

    /** Messages above the wanted one that tell the page is already high enough. */
    private const val OLDER = 4
    private const val BAR_MS = 1_300L
    private const val CLOSING_MS = 1_500L
    private const val POLL_MS = 150L

    /** From a text up to the bubble that reacts to a long press. */
    private const val MAX_PARENTS = 5

    /** Fewer reactions than that in a row are not the ones to choose from. */
    private const val ENOUGH = 3

    private class Labelled(val node: AccessibilityNodeInfo, val text: String, val bounds: Rect)

    /** A bubble of the conversation, with all that it says. */
    private class Bubble(val node: AccessibilityNodeInfo, val texts: List<String>, val bounds: Rect) {
        fun shows(line: ChatLine) = texts.any { MessageFinder.shows(it, line.text, line.sender) }
    }

    private class Choice(val reaction: Reaction, val node: AccessibilityNodeInfo, val bounds: Rect)

    /** Shapes of what was on the screen when a reaction could not be put, with its texts masked. */
    @Volatile
    var lastFailure: String? = null
        private set

    /** [open] shows the conversation; [buttons] are those of its notification, for the report. */
    suspend fun react(
        line: ChatLine,
        lines: List<ChatLine>,
        reaction: Reaction,
        buttons: List<Int>,
        open: suspend () -> RemoteStatus,
    ): RemoteStatus {
        val service = YouTubeAccessService.current ?: return RemoteStatus.NO_SCREEN_ACCESS
        lastFailure = null
        val wasInFront = service.windowInFront(setOf(MESSENGER)) != null
        val opened = open()
        if (opened != RemoteStatus.OPENED) return opened
        val problem = withTimeoutOrNull(ALL_MS) { put(service, line, lines, reaction) } ?: "too slow"
        if (problem.isNotEmpty()) {
            lastFailure = "$problem\nbuttons of the notification: $buttons\n" +
                service.windowsOf(MESSENGER).joinToString("---\n") { window -> outlineOf(window) { noteOn(it, line) } }
            // Whatever is open over the conversation is not to be left there.
            if (choicesIn(service, emptySet()).isNotEmpty()) service.goBackIn(MESSENGER)
        }
        if (!wasInFront && service.windowInFront(setOf(MESSENGER)) != null) service.leaveOpened()
        return if (problem.isEmpty()) RemoteStatus.DONE else RemoteStatus.NO_REACTION
    }

    /** What the report says of a text, which it does not show. */
    private fun noteOn(text: String, line: ChatLine): String? = when {
        MessageFinder.shows(text, line.text, line.sender) -> "THE MESSAGE"
        MessageFinder.isAnswerTitle(text) -> "ANSWER"
        else -> ReactionWords.of(text)?.name
    }

    /** Empty once done, otherwise what went wrong. */
    private suspend fun put(
        service: YouTubeAccessService,
        line: ChatLine,
        lines: List<ChatLine>,
        reaction: Reaction,
    ): String {
        val message = reach(service, line, lines)
            ?: return "the message is there ${bubblesIn(service).count { it.shows(line) }} times, " +
                "and known ${lines.count { it.text == line.text }} times"
        val before = labelsOf(service)
        generateSequence(message) { it.parent }.take(MAX_PARENTS)
            .any { it.isLongClickable && it.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) }
        var choices = waitForChoices(service, before)
        if (choices.isEmpty()) {
            // The page may have moved: a finger only goes down where the message is now.
            val now = placeIn(bubblesIn(service), line, lines) ?: return "the message is gone"
            val bounds = boundsOf(now)
            if (!service.hold(bounds.exactCenterX(), bounds.exactCenterY())) return "the touch was refused"
            choices = waitForChoices(service, before)
        }
        if (choices.isEmpty()) return "no reactions to choose from"
        val choice = choices.firstOrNull { it.reaction == reaction } ?: return "not among ${choices.map { it.reaction }}"
        // Messenger's own are no buttons, and what is around them does something else: only a finger chooses one.
        if (choice.node.isClickable) choice.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) else tap(service, choice)
        if (isClosed(service, before)) return ""
        val left = choicesIn(service, before).firstOrNull { it.reaction == reaction } ?: return ""
        if (choice.node.isClickable) tap(service, left) else left.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return if (isClosed(service, before)) "" else "the reactions stay open"
    }

    private suspend fun tap(service: YouTubeAccessService, choice: Choice): Boolean =
        service.tap(choice.bounds.exactCenterX(), choice.bounds.exactCenterY())

    private suspend fun isClosed(service: YouTubeAccessService, before: Set<Pair<String, Rect>>): Boolean {
        val end = SystemClock.elapsedRealtime() + CLOSING_MS
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            if (choicesIn(service, before).isEmpty()) return true
        }
        return false
    }

    /** Waits for the message to be there and to stop moving. */
    private suspend fun reach(service: YouTubeAccessService, line: ChatLine, lines: List<ChatLine>): AccessibilityNodeInfo? {
        val start = SystemClock.elapsedRealtime()
        val older = lines.takeWhile { it.id != line.id }.takeLast(OLDER)
        var last: Rect? = null
        var scrolls = 0
        var nextScroll = start + LOADING_MS
        while (SystemClock.elapsedRealtime() - start < REACH_MS) {
            val bubbles = bubblesIn(service)
            val place = placeIn(bubbles, line, lines)
            val bounds = place?.let(::boundsOf)
            if (place != null && bounds == last) return place
            last = bounds
            // Once an older message shows, the wanted one is not further up.
            val isHighEnough = bubbles.any { bubble -> older.any(bubble::shows) }
            if (place == null && !isHighEnough && scrolls < MAX_SCROLLS && SystemClock.elapsedRealtime() > nextScroll) {
                scrolls++
                conversationIn(service)?.let(::mainListOf)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                nextScroll = SystemClock.elapsedRealtime() + SCROLLING_MS
            }
            delay(POLL_MS)
        }
        return null
    }

    private fun placeIn(bubbles: List<Bubble>, line: ChatLine, lines: List<ChatLine>): AccessibilityNodeInfo? {
        val shown = mutableListOf<Bubble>()
        for (bubble in bubbles.filter { it.shows(line) }) {
            // A bubble may say again what the text inside it says: the innermost one is kept.
            shown.removeAll { it.bounds.contains(bubble.bounds) }
            shown += bubble
        }
        shown.sortBy { it.bounds.top }
        return MessageFinder.placeOf(line, lines, shown.size)?.let { shown[it].node }
    }

    /** What the conversation shows, without the messages shown again above their answers. */
    private fun bubblesIn(service: YouTubeAccessService): List<Bubble> {
        val window = conversationIn(service) ?: return emptyList()
        val list = mainListOf(window)?.let(::boundsOf) ?: boundsOf(window)
        val all = mutableListOf<Bubble>()
        visit(window) { node, _ ->
            val texts = listOfNotNull(node.contentDescription, node.text).map { it.toString() }.filter { it.isNotBlank() }
            val bounds = boundsOf(node)
            if (texts.isNotEmpty() && !node.isEditable && list.contains(bounds.centerX(), bounds.centerY())) {
                all += Bubble(node, texts, bounds)
            }
            true
        }
        val (titles, others) = all.partition { bubble -> bubble.texts.any(MessageFinder::isAnswerTitle) }
        val repeated = titles.mapNotNull { title ->
            others.filter { it.bounds.top >= title.bounds.centerY() }.minByOrNull { it.bounds.top }?.bounds
        }
        return others.filter { bubble -> repeated.none { it.contains(bubble.bounds) || bubble.bounds.contains(it) } }
    }

    /**
     * Messenger's window when it shows a conversation: only that page has a field at its bottom. In
     * the list of conversations, a long press on the same text would open quite another menu.
     */
    private fun conversationIn(service: YouTubeAccessService): AccessibilityNodeInfo? {
        val window = service.windowInFront(setOf(MESSENGER)) ?: return null
        val bounds = boundsOf(window)
        var composer = false
        visit(window) { node, _ ->
            if (node.isEditable && boundsOf(node).top > bounds.top + bounds.height() * 2 / 5) composer = true
            !composer
        }
        return window.takeIf { composer }
    }

    private suspend fun waitForChoices(service: YouTubeAccessService, before: Set<Pair<String, Rect>>): List<Choice> {
        val end = SystemClock.elapsedRealtime() + BAR_MS
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            val choices = choicesIn(service, before)
            // They come in with an animation: pressed on their way, one could be taken for another.
            if (choices.isNotEmpty()) {
                delay(POLL_MS)
                return choicesIn(service, before).ifEmpty { choices }
            }
        }
        return emptyList()
    }

    /** Several reactions side by side, that were not there [before]. */
    private fun choicesIn(service: YouTubeAccessService, before: Set<Pair<String, Rect>>): List<Choice> {
        val all = labelledIn(service).filter { (it.text to it.bounds) !in before }
            .mapNotNull { label -> ReactionWords.of(label.text)?.let { Choice(it, label.node, label.bounds) } }
        return all.map { one -> all.filter { abs(it.bounds.centerY() - one.bounds.centerY()) * 2 < one.bounds.height() } }
            .map { row -> row.distinctBy { it.reaction } }
            .filter { it.size >= ENOUGH }
            .maxByOrNull { it.size }.orEmpty()
    }

    private fun labelsOf(service: YouTubeAccessService): Set<Pair<String, Rect>> =
        labelledIn(service).mapTo(mutableSetOf()) { it.text to it.bounds }

    private fun labelledIn(service: YouTubeAccessService): List<Labelled> {
        val found = mutableListOf<Labelled>()
        service.windowsOf(MESSENGER).forEach { window ->
            visit(window) { node, _ ->
                textOf(node)?.let { found += Labelled(node, it, boundsOf(node)) }
                true
            }
        }
        return found
    }
}
