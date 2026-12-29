package com.scrcpy.remote.companion

import android.app.KeyguardManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.MessageRows
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.ReactionWords
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.RowPlace
import com.scrcpy.remote.watch.ShownRow
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.YouTubeWords
import kotlinx.coroutines.delay

/**
 * What Claude's app, or one the user gets messages from, shows on this phone: its texts and its
 * buttons, which go through Bluetooth when a picture of the screen needs Wi-Fi.
 */
internal object PhonePage {
    private const val SETTLE_MS = 2_500L
    private const val POLL_MS = 250L
    private const val MAX_NODES = 1_500

    /** A longer text that reacts to a touch is something to read more than a button. */
    private const val MAX_BUTTON = 120
    private const val MAX_REPORTED = 60

    /** In dp. Messages are at least as high, and most of what is around them is not. */
    private const val MIN_MESSAGE_HEIGHT = 32

    private class Shown(val row: ShownRow, val node: AccessibilityNodeInfo) {
        val kind get() = row.kind
        val text get() = row.text
    }

    /** The shapes of the last page the user asked to report, with its texts masked. */
    @Volatile
    var lastReport: String? = null
        private set

    fun read(context: Context, requestId: String): RemoteReply = act(context, requestId) { rowsReply(requestId, shownIn(it)) }

    suspend fun scroll(context: Context, requestId: String, down: Boolean): RemoteReply = change(context, requestId) { window ->
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        // At its end a list does not move, and the page is sent as it is.
        mainListOf(window)?.performAction(action)
        true
    }

    /** NO_BUTTON when the page has changed since the watch received it. */
    suspend fun press(context: Context, requestId: String, row: String): RemoteReply = change(context, requestId) { window ->
        val shown = shownIn(window)
        val rows = rowsOf(shown)
        val index = rows.indexOfFirst { it.id == row && it.kind == PageRowKind.BUTTON }
        index >= 0 && press(shown[shown.size - rows.size + index].node)
    }

    suspend fun write(context: Context, requestId: String, text: String): RemoteReply = change(context, requestId) { window ->
        val fields = shownIn(window).filter { it.kind == PageRowKind.FIELD }.map { it.node }
        // The field to answer in is the last one: a search is at the top.
        val field = fields.firstOrNull { it.isFocused } ?: fields.maxByOrNull { boundsOf(it).bottom }
        val argument = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        field?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, argument) == true
    }

    /** For the apps whose pages are not known yet: what is read of the page, then what is on the screen. */
    fun report(context: Context, requestId: String): RemoteReply = act(context, requestId) { window ->
        val rows = shownIn(window).joinToString("\n") { shown ->
            val text = YouTubeWords.masked(shown.text.take(MAX_REPORTED))
            "${shown.kind} ${shown.row.place}${if (shown.row.isSmall) " small" else ""} $text"
        }
        val note = { text: String -> if (MessageFinder.isAnswerTitle(text)) "ANSWER" else ReactionWords.of(text)?.name }
        lastReport = "${window.packageName}\n$rows\n---\n" + outlineOf(window, note)
        RemoteReply(requestId, RemoteStatus.DONE)
    }

    /** Leaves the conversation, which may still be opening, unless someone is using the phone. */
    suspend fun close(context: Context, requestId: String): RemoteReply {
        val service = YouTubeAccessService.current ?: return RemoteReply(requestId, RemoteStatus.NO_SCREEN_ACCESS)
        val apps = RemoteShortcutStore(context).messageApps
        val end = SystemClock.elapsedRealtime() + SETTLE_MS
        while (service.windowInFront(apps) == null && SystemClock.elapsedRealtime() < end) delay(POLL_MS)
        if (service.windowInFront(apps) != null && !service.isTouched) service.leaveApp()
        return RemoteReply(requestId, RemoteStatus.DONE)
    }

    private inline fun act(context: Context, requestId: String, action: (AccessibilityNodeInfo) -> RemoteReply): RemoteReply {
        val service = YouTubeAccessService.current ?: return RemoteReply(requestId, RemoteStatus.NO_SCREEN_ACCESS)
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) {
            return RemoteReply(requestId, RemoteStatus.LOCKED)
        }
        val window = service.windowInFront(packages(context)) ?: return RemoteReply(requestId, RemoteStatus.NO_PAGE)
        return action(window)
    }

    /** Answers with the page as it is once it has stopped changing. */
    private suspend fun change(
        context: Context,
        requestId: String,
        action: (AccessibilityNodeInfo) -> Boolean,
    ): RemoteReply {
        val done = act(context, requestId) { window ->
            RemoteReply(requestId, if (action(window)) RemoteStatus.DONE else RemoteStatus.NO_BUTTON)
        }
        if (done.status != RemoteStatus.DONE) return done
        val end = SystemClock.elapsedRealtime() + SETTLE_MS
        var last: RemoteReply? = null
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            val now = read(context, requestId)
            if (now == last) return now
            last = now
        }
        return last ?: read(context, requestId)
    }

    private fun packages(context: Context): Set<String> =
        RemoteShortcutStore(context).messageApps + StoredShortcuts.CLAUDE_PACKAGE

    private fun rowsReply(requestId: String, shown: List<Shown>): RemoteReply {
        val rows = rowsOf(shown)
        // An app that is still starting has nothing to show yet.
        val status = if (rows.isEmpty()) RemoteStatus.NO_PAGE else RemoteStatus.PAGE
        return RemoteReply(requestId, status, page = rows)
    }

    /** One for each of the last of [shown]: only the beginning may be left out. */
    private fun rowsOf(shown: List<Shown>): List<PageRow> = PhonePages.rowsOf(shown.map { it.row })

    private fun shownIn(window: AccessibilityNodeInfo): List<Shown> {
        val app = window.packageName?.toString()
        val isClaude = app == StoredShortcuts.CLAUDE_PACKAGE
        val reader = Reader(boundsOf(window).height() / 3, mainListOf(window)?.let(::boundsOf), canBeWide = isClaude)
        reader.read(window)
        if (isClaude) return reader.shown
        // Some lists of messages are built from the bottom up.
        val shown = reader.shown.sortedBy { boundsOf(it.node).top }
        val names = if (app == ChatScreen.MESSENGER) MessageBook.names(app) else null
        return MessageRows.of(shown.map { it.row }, names)
            .mapIndexedNotNull { index, row -> row?.let { Shown(it, shown[index].node) } }
    }

    /** Reads a page from its top to its bottom. [list] is the part of it that scrolls. */
    private class Reader(private val maxButtonHeight: Int, private val list: Rect?, private val canBeWide: Boolean) {
        val shown = mutableListOf<Shown>()
        private val minMessageHeight = MIN_MESSAGE_HEIGHT * Resources.getSystem().displayMetrics.density
        private var seen = 0

        private fun add(kind: PageRowKind, text: String, node: AccessibilityNodeInfo) {
            val bounds = boundsOf(node)
            val place = if (list == null || kind == PageRowKind.FIELD || !list.contains(bounds.centerX(), bounds.centerY())) {
                RowPlace.OUTSIDE
            } else {
                PhonePages.placeOf(
                    bounds.left - list.left, list.right - bounds.right, list.width(), canBeWide && kind == PageRowKind.BUTTON,
                )
            }
            val row = ShownRow(kind, text, place, isSmall = bounds.height() < minMessageHeight, isHeld = node.isLongClickable)
            shown += Shown(row, node)
        }

        fun read(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser || node.isPassword || seen++ > MAX_NODES) return
            if (node.isEditable) {
                val text = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
                add(PageRowKind.FIELD, WatchRemoteProtocol.cleanMessage(text).orEmpty(), node)
                return
            }
            if (node.isClickable && boundsOf(node).height() < maxButtonHeight) {
                val inner = mutableListOf<AccessibilityNodeInfo>()
                val texts = mutableListOf<String>()
                childrenOf(node).forEach { collect(it, texts, inner) }
                val label = WatchRemoteProtocol.cleanMessage(textOf(node) ?: texts.distinct().joinToString(" \u00B7 ")).orEmpty()
                if (label.length in 1..MAX_BUTTON) {
                    add(PageRowKind.BUTTON, label, node)
                    inner.forEach(::read)
                    return
                }
            }
            textOf(node)?.let(WatchRemoteProtocol::cleanMessage)?.let { text ->
                // Many texts are said once by the row and once more inside it.
                val again = shown.lastOrNull()?.let { text in it.text && boundsOf(it.node).contains(boundsOf(node)) } == true
                if (!again) add(PageRowKind.TEXT, text, node)
            }
            childrenOf(node).forEach(::read)
        }

        /** The texts of one button, without those of the buttons inside it. */
        private fun collect(node: AccessibilityNodeInfo, texts: MutableList<String>, inner: MutableList<AccessibilityNodeInfo>) {
            if (!node.isVisibleToUser || node.isPassword || seen++ > MAX_NODES) return
            if (node.isClickable || node.isEditable) {
                inner += node
                return
            }
            textOf(node)?.let { texts += it }
            childrenOf(node).forEach { collect(it, texts, inner) }
        }

        private fun childrenOf(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
            (0 until node.childCount).mapNotNull { node.getChild(it) }
    }
}
