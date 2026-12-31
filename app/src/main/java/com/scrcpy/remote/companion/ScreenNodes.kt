package com.scrcpy.remote.companion

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.YouTubeWords

/** From the text of a button up to what reacts to a touch. */
private const val MAX_PARENTS = 5
private const val MAX_NODES = 1_500
private const val MAX_OUTLINE = 12_000

/** A list that is less than one part out of these of the window is not the one of the messages. */
private const val SHORT_LIST = 4
private val listNames = listOf("RecyclerView", "ListView")

internal fun boundsOf(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

/** What is read out for [node], which is its text for most. */
internal fun textOf(node: AccessibilityNodeInfo): String? =
    (node.contentDescription ?: node.text)?.toString()?.takeIf { it.isNotBlank() }

/** Goes through what is on the screen, and into a part of it only if [action] returns true. */
internal fun visit(window: AccessibilityNodeInfo, action: (AccessibilityNodeInfo, depth: Int) -> Boolean) {
    val waiting = ArrayDeque(listOf(window to 0))
    var seen = 0
    while (waiting.isNotEmpty() && seen++ < MAX_NODES) {
        val (node, depth) = waiting.removeLast()
        if (!node.isVisibleToUser || !action(node, depth)) continue
        for (index in node.childCount - 1 downTo 0) node.getChild(index)?.let { waiting.addLast(it to depth + 1) }
    }
}

/** The name of a button may be the one of the icon or of the text inside it. */
internal fun nameOf(node: AccessibilityNodeInfo): String {
    textOf(node)?.let { return it }
    var name = ""
    visit(node) { inner, _ ->
        if (name.isEmpty()) name = textOf(inner).orEmpty()
        name.isEmpty()
    }
    return name
}

/** Takes the place of what [field] has. */
internal fun write(field: AccessibilityNodeInfo, text: String): Boolean {
    val argument = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
    return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, argument)
}

internal fun press(node: AccessibilityNodeInfo): Boolean =
    generateSequence(node) { it.parent }.take(MAX_PARENTS)
        .any { it.isClickable && it.performAction(AccessibilityNodeInfo.ACTION_CLICK) } ||
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)

/** What scrolls most of [window] up and down. */
internal fun mainListOf(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    var list: AccessibilityNodeInfo? = null
    var tallest = 0
    visit(window) { node, _ ->
        val height = boundsOf(node).height()
        // Inside another one just as tall, the inner list is the one that moves.
        if (node.isScrollable && height >= tallest) {
            tallest = height
            list = node
        }
        true
    }
    return list
}

/** The same for a conversation, whose list does not scroll while it is short: what does may then only be a row of buttons. */
internal fun conversationListOf(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val main = mainListOf(window)
    if (main != null && boundsOf(main).height() * SHORT_LIST > boundsOf(window).height()) return main
    var list = main
    visit(window) { node, _ ->
        val isList = node.collectionInfo != null || listNames.any { node.className?.endsWith(it) == true }
        if (isList && boundsOf(node).height() > (list?.let { boundsOf(it).height() } ?: 0)) list = node
        true
    }
    return list
}

/** Whether [list] has more under what it shows. */
internal fun hasMoreUnder(list: AccessibilityNodeInfo): Boolean =
    list.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }

/** Where the texts inside of [node] are, or null when there is none. */
internal fun textBoundsIn(node: AccessibilityNodeInfo): Rect? {
    val around = Rect()
    visit(node) { inner, depth ->
        if (depth > 0 && textOf(inner) != null) around.union(boundsOf(inner))
        true
    }
    return around.takeUnless { it.isEmpty }
}

/** How wide a menu that slides over a page is, in hundredths of it. */
private val drawerWidths = 50..96

/** The list of the menu that is open over the page of [window], at its left. */
internal fun drawerOf(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val page = boundsOf(window)
    var drawer: AccessibilityNodeInfo? = null
    visit(window) { node, _ ->
        if (drawer == null && node.isScrollable) {
            val bounds = boundsOf(node)
            val isTall = bounds.height() * 2 > page.height()
            val isAtLeft = (bounds.left - page.left) * 20 < page.width()
            val right = (bounds.right - page.left) * 100 / page.width().coerceAtLeast(1)
            if (isTall && isAtLeft && right in drawerWidths) drawer = node
        }
        drawer == null
    }
    return drawer
}

/**
 * Shapes and names of what is on the screen, to see how an app is built today. Letters become x and
 * digits 0, but for the names of buttons and for what [note] says of a text.
 */
internal fun outlineOf(window: AccessibilityNodeInfo, note: (String) -> String? = { null }): String = buildString {
    visit(window) { node, depth ->
        val name = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val text = textOf(node).orEmpty()
        if (name.isNotEmpty() || text.isNotEmpty() || node.isScrollable) {
            val bounds = boundsOf(node)
            append(" ".repeat(depth)).append(node.className?.toString()?.substringAfterLast('.'))
            append(" #").append(name).append(' ').append(bounds.width()).append('x').append(bounds.height())
            append(" at ").append(bounds.left)
            if (node.isScrollable) append(" scrolls")
            if (node.isClickable) append(" clicks")
            if (node.isLongClickable) append(" holds")
            if (node.isCheckable) append(" ticks")
            append(" \"").append(YouTubeWords.masked(text.take(120))).append('"')
            note(text)?.let { append(" = ").append(it) }
            append('\n')
        }
        length < MAX_OUTLINE
    }
}
