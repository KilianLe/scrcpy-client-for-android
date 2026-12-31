package com.scrcpy.remote.companion

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.ClaudeList
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.StoredShortcuts
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Goes to the list of the conversations in Claude's app as a finger would, with the buttons that lead there. */
internal object ClaudeScreen {
    /** With the time to open the app, less than the watch waits for an answer. */
    private const val ALL_MS = 9_000L

    /** For a page to be there and to stop changing. */
    private const val SETTLE_MS = 3_000L
    private const val POLL_MS = 300L

    /** The menu, then the page of the conversations, and one more in case the app was left on another page. */
    private const val MAX_STEPS = 4

    /** The page stays where it is when nothing there leads to the list. */
    suspend fun showList(page: ClaudePage) {
        val service = YouTubeAccessService.current ?: return
        withTimeoutOrNull(ALL_MS) {
            service.acting {
                val tried = mutableSetOf<ClaudeList.Spot>()
                for (step in 1..MAX_STEPS) {
                    val (window, rows) = settled(service) ?: break
                    if (ClaudeList.isList(rows, page)) break
                    val spots = spotsIn(window)
                    val next = ClaudeList.wayIn(spots.keys.toList(), page, tried) ?: break
                    tried += next
                    if (!press(spots.getValue(next))) break
                }
            }
        }
    }

    /** Null when Claude is not in front. */
    private suspend fun settled(service: YouTubeAccessService): Pair<AccessibilityNodeInfo, List<PageRow>>? {
        val end = SystemClock.elapsedRealtime() + SETTLE_MS
        var last: Pair<AccessibilityNodeInfo, List<PageRow>>? = null
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            val window = service.windowInFront(setOf(StoredShortcuts.CLAUDE_PACKAGE)) ?: continue
            val now = window to PhonePage.rowsInClaude(window)
            if (now.second.isNotEmpty() && now.second == last?.second) return now
            last = now
        }
        return last
    }

    private fun spotsIn(window: AccessibilityNodeInfo): Map<ClaudeList.Spot, AccessibilityNodeInfo> {
        val page = boundsOf(window)
        val width = page.width().coerceAtLeast(1)
        val height = page.height().coerceAtLeast(1)
        val found = linkedMapOf<ClaudeList.Spot, AccessibilityNodeInfo>()
        visit(drawerOf(window)?.parent ?: window) { node, _ ->
            if (node.isClickable && !node.isEditable) {
                val bounds = boundsOf(node)
                val spot = ClaudeList.Spot(
                    name = nameOf(node),
                    left = (bounds.left - page.left) * 100 / width,
                    top = (bounds.top - page.top) * 100 / height,
                    width = bounds.width() * 100 / width,
                    height = bounds.height() * 100 / height,
                )
                found.putIfAbsent(spot, node)
            }
            true
        }
        return found
    }

    /** The name of a button may be the one of the icon or of the text inside it. */
    private fun nameOf(node: AccessibilityNodeInfo): String {
        textOf(node)?.let { return it }
        var name = ""
        visit(node) { inner, _ ->
            if (name.isEmpty()) name = textOf(inner).orEmpty()
            name.isEmpty()
        }
        return name
    }
}
