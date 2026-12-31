package com.scrcpy.remote.companion

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.ChatSearch
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Writes to somebody no notification has told about: looks for the name in the app itself, opens the
 * conversation that is chosen on the watch, and sends with the app's own button.
 */
internal object ChatFinder {
    /** With the time to open the app, less than the watch waits for an answer. */
    private const val ALL_MS = 10_000L

    /** For the app to be there, then for the page with the field. */
    private const val REACH_MS = 5_000L

    /** To find a conversation and to open it, with the time to write there before the watch stops waiting. */
    private const val REACH_ALL_MS = 9_500L
    private const val RESULTS_MS = 3_000L
    private const val OPENING_MS = 6_000L
    private const val BUTTON_MS = 2_000L
    private const val SENT_MS = 2_500L
    private const val POLL_MS = 250L

    /** For a page to close before the one under it is left too. */
    private const val BACK_MS = 700L

    /** For the messages to be there after the field. */
    private const val SETTLE_MS = 600L

    /** In hundredths of the window. What is higher is a search, and not the field to answer in. */
    private const val ANSWER_FROM = 30

    private class Asked(val app: String, val query: String)
    private class Found(val app: String, val name: String)

    @Volatile
    private var asked: Asked? = null

    /** The conversation that was opened last. Like the messages, it is only ever kept in memory. */
    @Volatile
    private var found: Found? = null

    /** The apps to look into. The watch only knows their names: what it sends back tells nothing about them. */
    fun apps(context: Context): List<RemoteShortcut> = packages(context).mapNotNull { (id, app) ->
        WatchRemoteProtocol.cleanLabel(MessageBook.appName(context, app))?.let { RemoteShortcut(id, ShortcutKind.APP, it) }
    }.sortedBy { it.label }.take(WatchRemoteProtocol.MAX_SHORTCUTS)

    fun packageOf(context: Context, id: String): String? = packages(context)[id]

    private fun packages(context: Context): Map<String, String> = RemoteShortcutStore(context).readApps
        .filter { context.packageManager.getLaunchIntentForPackage(it) != null }
        .associateBy { Chats.idOf(it) }

    /** Who writes in the conversation that was opened, for an app that signs the messages. */
    fun names(app: String): Set<String> = setOfNotNull(found?.takeIf { it.app == app }?.name)

    suspend fun find(context: Context, request: RemoteRequest, command: RemoteCommand.FindChat): RemoteReply {
        val app = packageOf(context, command.app) ?: return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
        val service = YouTubeAccessService.current ?: return RemoteReply(request.requestId, RemoteStatus.NO_SCREEN_ACCESS)
        found = null
        asked = Asked(app, command.name)
        val opened = WatchRemoteHandler.open(context, request)
        if (opened != RemoteStatus.OPENED) return RemoteReply(request.requestId, opened)
        var isWritten = false
        val rows = withTimeoutOrNull(ALL_MS) {
            var results = emptyList<PageRow>()
            for (door in ChatSearch.doorsOf(app)) {
                val field = enter(service, app, door) ?: continue
                if (!write(field, command.name)) continue
                isWritten = true
                results = resultsIn(service, app, command.name)
                if (results.isNotEmpty()) break
            }
            results
        }.orEmpty()
        return when {
            rows.isNotEmpty() -> RemoteReply(request.requestId, RemoteStatus.PAGE, page = rows)
            isWritten -> RemoteReply(request.requestId, RemoteStatus.NO_RESULTS)
            else -> RemoteReply(request.requestId, RemoteStatus.NO_BUTTON)
        }
    }

    /** Presses a row of the results, and answers with the conversation it opens. */
    suspend fun open(context: Context, requestId: String, row: String): RemoteReply {
        val search = asked ?: return RemoteReply(requestId, RemoteStatus.NOT_FOUND)
        val service = YouTubeAccessService.current ?: return RemoteReply(requestId, RemoteStatus.NO_SCREEN_ACCESS)
        if (isLocked(context)) return RemoteReply(requestId, RemoteStatus.LOCKED)
        val window = service.windowInFront(setOf(search.app)) ?: return RemoteReply(requestId, RemoteStatus.NO_PAGE)
        val (chosen, node) = PhonePage.buttonsIn(window).firstOrNull { (button, _) -> button.id == row }
            ?: return RemoteReply(requestId, RemoteStatus.NO_BUTTON)
        found = Found(search.app, ChatSearch.nameIn(chosen.text, search.query))
        if (!press(node)) return RemoteReply(requestId, RemoteStatus.NO_BUTTON)
        val field = poll(OPENING_MS) { service.windowInFront(setOf(search.app))?.let { answerFieldIn(it) } }
        if (field == null) {
            // It may still be a conversation that takes no answer, but not the search.
            val now = service.windowInFront(setOf(search.app))
            if (now == null || fieldsIn(now).isNotEmpty()) return RemoteReply(requestId, RemoteStatus.NO_PAGE)
        }
        delay(SETTLE_MS)
        return PhonePage.read(context, requestId)
    }

    /**
     * Shows the conversation called [title], which no notification leads to. NOT_FOUND unless only one
     * has that name: an answer must not go to somebody else.
     */
    suspend fun reach(context: Context, request: RemoteRequest, app: String, title: String): RemoteStatus {
        val service = YouTubeAccessService.current ?: return RemoteStatus.NO_SCREEN_ACCESS
        if (isShown(context, service, app, title)) {
            found = Found(app, title)
            service.onOpening(takesThePlace = true)
            return RemoteStatus.OPENED
        }
        val name = WatchRemoteProtocol.cleanQuery(title) ?: return RemoteStatus.NOT_FOUND
        val find = RemoteCommand.FindChat(Chats.idOf(app), name)
        val status = withTimeoutOrNull(REACH_ALL_MS) {
            val results = find(context, request.copy(command = find), find)
            if (results.status == RemoteStatus.NO_RESULTS) return@withTimeoutOrNull RemoteStatus.NOT_FOUND
            if (results.status != RemoteStatus.PAGE) return@withTimeoutOrNull results.status
            val row = results.page.filter { ChatSearch.isCalled(it.text, name) }.singleOrNull()
                ?: return@withTimeoutOrNull RemoteStatus.NOT_FOUND
            open(context, request.requestId, row.id)
            if (isShown(context, service, app, title)) RemoteStatus.OPENED else RemoteStatus.NO_PAGE
        }
        return status ?: RemoteStatus.NO_PAGE
    }

    private fun isShown(context: Context, service: YouTubeAccessService, app: String, title: String): Boolean {
        val rows = PhonePage.conversationIn(context, app)?.rows ?: return false
        return ChatSearch.isWith(rows, title) && fieldNow(service, app) != null
    }

    /** NO_PAGE when the phone does not show for sure the conversation that was chosen. */
    suspend fun send(context: Context, text: String): RemoteStatus {
        val to = found ?: return RemoteStatus.NO_PAGE
        val service = YouTubeAccessService.current ?: return RemoteStatus.NO_SCREEN_ACCESS
        if (isLocked(context)) return RemoteStatus.LOCKED
        // Whoever has used the app since may be in another conversation.
        val rows = PhonePage.conversationIn(context, to.app)?.rows.orEmpty()
        if (service.isTouched || !ChatSearch.isWith(rows, to.name)) return RemoteStatus.NO_PAGE
        val field = fieldNow(service, to.app) ?: return RemoteStatus.NO_PAGE
        val draft = textIn(field)
        if (!write(field, text)) return RemoteStatus.NOT_SENT
        val button = poll(BUTTON_MS) { service.windowInFront(setOf(to.app))?.let { sendButtonIn(it) } }
        val left = if (button != null && press(button)) {
            poll(SENT_MS) { fieldNow(service, to.app)?.takeIf { textIn(it) != text } }
        } else {
            null
        }
        // What the user was writing there comes back, and what could not be sent does not stay.
        if (draft.isNotEmpty() || left == null) fieldNow(service, to.app)?.let { write(it, draft) }
        return if (left != null) RemoteStatus.DONE else RemoteStatus.NOT_SENT
    }

    private fun isLocked(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** Goes through [door] from wherever the app is, and gives the field that is behind it. */
    private suspend fun enter(service: YouTubeAccessService, app: String, door: ChatSearch.Door): AccessibilityNodeInfo? {
        var isPressed = false
        var backAt = 0L
        return poll(REACH_MS) {
            val window = service.windowInFront(setOf(app)) ?: return@poll null
            val field = fieldsIn(window).minByOrNull { boundsOf(it).top }
            if (isPressed) return@poll field
            val button = doorIn(window, door)
            if (button != null) {
                isPressed = press(button)
            } else if (field != null && SystemClock.elapsedRealtime() - backAt > BACK_MS) {
                // The home page of these apps has no field: this one is a conversation, or another search.
                backAt = SystemClock.elapsedRealtime()
                service.goBackIn(app)
            }
            null
        }
    }

    /** What the app has found, once it has stopped finding more. */
    private suspend fun resultsIn(service: YouTubeAccessService, app: String, name: String): List<PageRow> {
        var last = emptyList<PageRow>()
        val settled = poll(RESULTS_MS) {
            val buttons = service.windowInFront(setOf(app))?.let { PhonePage.buttonsIn(it) }.orEmpty()
            val rows = ChatSearch.resultsIn(buttons.map { it.first }, name)
            val isSame = rows.isNotEmpty() && rows == last
            last = rows
            rows.takeIf { isSame }
        }
        return settled ?: last
    }

    /** What [look] gives as soon as it gives something, or null after that time. */
    private suspend fun <T : Any> poll(forMs: Long, look: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + forMs
        while (SystemClock.elapsedRealtime() < end) {
            delay(POLL_MS)
            look()?.let { return it }
        }
        return null
    }

    /** The search is at the top of a page, and a new conversation mostly at its bottom. */
    private fun doorIn(window: AccessibilityNodeInfo, door: ChatSearch.Door): AccessibilityNodeInfo? {
        val doors = nodesIn(window) { node ->
            (node.isClickable || node.isEditable) &&
                ChatSearch.isDoor(nameOf(node).ifEmpty { node.hintText?.toString().orEmpty() }, door)
        }
        return if (door == ChatSearch.Door.SEARCH) doors.minByOrNull { boundsOf(it).top } else doors.maxByOrNull { boundsOf(it).top }
    }

    /** The one at the right end of the field, if there are more. */
    private fun sendButtonIn(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val field = answerFieldIn(window) ?: return null
        val top = boundsOf(field).top
        return nodesIn(window) { it.isClickable && it.isEnabled && boundsOf(it).bottom > top && ChatSearch.isSend(nameOf(it)) }
            .maxByOrNull { boundsOf(it).right }
    }

    private fun fieldNow(service: YouTubeAccessService, app: String): AccessibilityNodeInfo? =
        service.windowInFront(setOf(app))?.let { answerFieldIn(it) }

    private fun answerFieldIn(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val page = boundsOf(window)
        return fieldsIn(window).filter { (boundsOf(it).top - page.top) * 100 > page.height() * ANSWER_FROM }
            .maxByOrNull { boundsOf(it).bottom }
    }

    private fun fieldsIn(window: AccessibilityNodeInfo) = nodesIn(window) { it.isEditable && !it.isPassword }

    private fun textIn(field: AccessibilityNodeInfo): String =
        if (field.isShowingHintText) "" else field.text?.toString().orEmpty()

    private fun nodesIn(window: AccessibilityNodeInfo, isWanted: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        visit(window) { node, _ ->
            if (isWanted(node)) nodes += node
            true
        }
        return nodes
    }
}
