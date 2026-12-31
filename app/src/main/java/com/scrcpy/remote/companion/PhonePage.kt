package com.scrcpy.remote.companion

import android.app.KeyguardManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.scrcpy.remote.watch.ChatSearch
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.MessageRows
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.PictureCheck
import com.scrcpy.remote.watch.PictureNote
import com.scrcpy.remote.watch.ReactionWords
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.RowPlace
import com.scrcpy.remote.watch.ScreenMessages
import com.scrcpy.remote.watch.ShownRow
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.YouTubeWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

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
    private const val MIN_MESSAGE_HEIGHT = 28

    /** In dp. The pictures of people and the ones in the texts are smaller. */
    private const val MIN_PICTURE = 72

    /** In dp. An answer of a poll, with its votes. */
    private const val MAX_CHOICE_HEIGHT = 96
    private val boxNames = listOf("CheckBox", "Radio", "Switch")
    private const val PICTURE_TIMEOUT_MS = 2_000L

    /** Android refuses two pictures of the screen in a row, and one of a conversation may still be loading. */
    private const val PICTURE_AGAIN_MS = 500L
    private const val MAX_PICTURE_ROUNDS = 3

    /** In pixels. Less of a picture shows nothing. */
    private const val MIN_PART = 24

    /** In hundredths of the list. A row as wide as that is on the side where its text is. */
    private const val WHOLE_ROW = 95

    /** [pressed] is what reacts for it, when that is a part of it. */
    private class Shown(val row: ShownRow, val node: AccessibilityNodeInfo, val pressed: AccessibilityNodeInfo = node) {
        val kind get() = row.kind
        val text get() = row.text
    }

    /** The shapes of the last page the user asked to report, with its texts masked. */
    @Volatile
    var lastReport: String? = null
        private set

    /** How the last picture was obtained, or why it was not. */
    @Volatile
    private var lastPicture = "none"

    fun read(context: Context, requestId: String): RemoteReply = act(context, requestId) { rowsReply(requestId, shownIn(it)) }

    /** [isAtEnd]: there is nothing after the last of [rows]. */
    class Conversation(val rows: List<PageRow>, val isAtEnd: Boolean)

    /** What [app] shows, or null when it is not in front of an unlocked phone. */
    fun conversationIn(context: Context, app: String): Conversation? {
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return null
        val window = YouTubeAccessService.current?.windowInFront(setOf(app)) ?: return null
        return Conversation(rowsOf(shownIn(window)), isAtEnd = listOf(window)?.let(::hasMoreUnder) != true)
    }

    suspend fun scroll(context: Context, requestId: String, down: Boolean): RemoteReply = change(context, requestId) { window ->
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        // At its end a list does not move, and the page is sent as it is.
        listOf(window)?.performAction(action)
        true
    }

    /** NO_BUTTON when the page has changed since the watch received it. */
    suspend fun press(context: Context, requestId: String, row: String): RemoteReply = change(context, requestId) { window ->
        val shown = shownIn(window)
        val rows = rowsOf(shown)
        val index = rows.indexOfFirst { it.id == row && it.kind.reacts }
        index >= 0 && press(shown[shown.size - rows.size + index].pressed)
    }

    /**
     * What the screen shows of a picture: the apps give theirs to nobody. NOT_FOUND when it has moved
     * since, or when the app does not let it be seen, as for those to be looked at only once.
     */
    suspend fun picture(context: Context, requestId: String, row: String): RemoteReply {
        var window: AccessibilityNodeInfo? = null
        var node: AccessibilityNodeInfo? = null
        val found = act(context, requestId) { page ->
            window = page
            node = pictureIn(page, row)
            if (node == null) lastPicture = "the row has changed"
            RemoteReply(requestId, if (node != null) RemoteStatus.DONE else RemoteStatus.NOT_FOUND)
        }
        if (found.status != RemoteStatus.DONE) return found
        val picture = cut(window ?: return found, node ?: return found, row)?.let(MessagePictures::encode)
            ?: return RemoteReply(requestId, RemoteStatus.NOT_FOUND)
        return RemoteReply(requestId, RemoteStatus.ICON, icon = picture)
    }

    private fun pictureIn(page: AccessibilityNodeInfo, row: String): AccessibilityNodeInfo? {
        val shown = shownIn(page)
        val rows = rowsOf(shown)
        val index = rows.indexOfFirst { it.id == row && it.kind == PageRowKind.PICTURE }
        return if (index >= 0) shown[shown.size - rows.size + index].node else null
    }

    /**
     * The part of the screen where the picture is, once there is something in it. Like the messages, it is
     * only ever kept in memory. [row] finds it again when the app has built its page anew, as Messenger
     * does once the picture is loaded.
     */
    private suspend fun cut(window: AccessibilityNodeInfo, first: AccessibilityNodeInfo, row: String): Bitmap? {
        val notes = mutableListOf<String>()
        var node = first
        for (round in 0 until MAX_PICTURE_ROUNDS) {
            if (round > 0) {
                delay(PICTURE_AGAIN_MS)
                if (!node.refresh()) {
                    val again = if (window.refresh()) pictureIn(window, row) else null
                    if (again == null) {
                        notes += "gone"
                        break
                    }
                    node = again
                }
            }
            // Not every app lets its window be pictured alone: the whole screen is then tried too.
            val isWindow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && round % 2 == 0
            val screen = screenOf(window, isWindow)
            val part = screen?.let { partOf(it, window, node) }
            val problem = when {
                screen == null -> "error ${YouTubeAccessService.current?.pictureError ?: "timeout"}"
                part == null -> "outside of ${screen.width}x${screen.height}"
                PictureCheck.isEmpty(pointsOf(part)) -> "empty"
                else -> null
            }
            notes += "${if (isWindow) "window" else "screen"} ${problem ?: "ok"}"
            if (problem == null) {
                lastPicture = notes.joinToString()
                return part
            }
        }
        lastPicture = notes.joinToString()
        return null
    }

    private fun partOf(screen: Bitmap, window: AccessibilityNodeInfo, node: AccessibilityNodeInfo): Bitmap? {
        val part = boundsOf(node)
        val around = Rect()
        window.window?.getBoundsInScreen(around) ?: window.getBoundsInScreen(around)
        // The picture of a window that does not fill the screen starts at its corner.
        if (screen.width < around.right || screen.height < around.bottom) part.offset(-around.left, -around.top)
        if (!part.intersect(0, 0, screen.width, screen.height) || minOf(part.width(), part.height()) < MIN_PART) return null
        return Bitmap.createBitmap(screen, part.left, part.top, part.width(), part.height())
    }

    /** From all over [picture], but for its edges, which may be round. */
    private fun pointsOf(picture: Bitmap): IntArray {
        val side = PictureCheck.POINTS
        return IntArray(side * side) { index ->
            picture.getPixel(picture.width * (index % side + 1) / (side + 1), picture.height * (index / side + 1) / (side + 1))
        }
    }

    private suspend fun screenOf(window: AccessibilityNodeInfo, isWindow: Boolean): Bitmap? = withTimeoutOrNull(PICTURE_TIMEOUT_MS) {
        val service = YouTubeAccessService.current
        when {
            isWindow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> service?.pictureOf(window.windowId)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> service?.picture()
            else -> null
        }
    }

    suspend fun write(context: Context, requestId: String, text: String): RemoteReply = change(context, requestId) { window ->
        val fields = shownIn(window).filter { it.kind == PageRowKind.FIELD }.map { it.node }
        // The field to answer in is the last one: a search is at the top.
        val field = fields.firstOrNull { it.isFocused } ?: fields.maxByOrNull { boundsOf(it).bottom }
        field != null && write(field, text)
    }

    /** For the apps whose pages are not known yet: what is read of the page, then what is on the screen. */
    fun report(context: Context, requestId: String): RemoteReply = act(context, requestId) { window ->
        val rows = shownIn(window).joinToString("\n") { shown ->
            val text = YouTubeWords.masked(shown.text.take(MAX_REPORTED))
            "${shown.kind} ${shown.row.place}${if (shown.row.isSmall) " small" else ""} $text"
        }
        val note = { text: String ->
            when {
                MessageFinder.isAnswerTitle(text) -> "ANSWER"
                MessageRows.isMine(text) -> "MINE"
                MessageRows.isSaidByMe(text) -> "SAID BY ME"
                MessageRows.isVoice(text) -> "VOICE"
                else -> ReactionWords.of(text)?.name
            }
        }
        lastReport = "${window.packageName}\nlast picture: $lastPicture\n$rows\n---\n" + outlineOf(window, note)
        RemoteReply(requestId, RemoteStatus.DONE)
    }

    /** Leaves the conversation, which may still be opening, unless someone is using the phone. */
    suspend fun close(context: Context, requestId: String): RemoteReply {
        val service = YouTubeAccessService.current ?: return RemoteReply(requestId, RemoteStatus.NO_SCREEN_ACCESS)
        val apps = RemoteShortcutStore(context).readApps
        val end = SystemClock.elapsedRealtime() + SETTLE_MS
        while (service.windowInFront(apps) == null && SystemClock.elapsedRealtime() < end) delay(POLL_MS)
        if (service.windowInFront(apps) != null && !service.isTouched) service.leaveOpened()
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
        RemoteShortcutStore(context).readApps + StoredShortcuts.CLAUDE_PACKAGE

    private fun rowsReply(requestId: String, shown: List<Shown>): RemoteReply {
        val rows = rowsOf(shown)
        // An app that is still starting has nothing to show yet.
        val status = if (rows.isEmpty()) RemoteStatus.NO_PAGE else RemoteStatus.PAGE
        return RemoteReply(requestId, status, page = rows)
    }

    private fun isClaude(window: AccessibilityNodeInfo) = window.packageName?.toString() == StoredShortcuts.CLAUDE_PACKAGE

    /** What scrolls in the page, or in the menu that is open over it. */
    private fun listOf(window: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        if (isClaude(window)) drawerOf(window) ?: mainListOf(window) else conversationListOf(window)

    /** What Claude's app shows, or its menu when it is open. */
    fun rowsInClaude(window: AccessibilityNodeInfo): List<PageRow> = rowsOf(shownIn(window))

    /** One for each of the last of [shown]: only the beginning may be left out. */
    private fun rowsOf(shown: List<Shown>): List<PageRow> = PhonePages.rowsOf(shown.map { it.row })

    /** The buttons of a page that is no conversation, each with what reacts for it. */
    fun buttonsIn(window: AccessibilityNodeInfo): List<Pair<PageRow, AccessibilityNodeInfo>> {
        val reader = Reader(boundsOf(window).height() / 3, listOf(window)?.let(::boundsOf), isPlain = true)
        reader.read(window)
        val rows = rowsOf(reader.shown)
        return rows.zip(reader.shown.takeLast(rows.size)) { row, shown -> row to shown.pressed }
            .filter { (row, _) -> row.kind == PageRowKind.BUTTON }
    }

    private fun shownIn(window: AccessibilityNodeInfo): List<Shown> {
        val app = window.packageName?.toString()
        val isClaude = isClaude(window)
        val reader = Reader(boundsOf(window).height() / 3, listOf(window)?.let(::boundsOf), isClaude)
        // What is behind an open menu cannot be touched.
        reader.read((if (isClaude) drawerOf(window) else null) ?: window)
        if (isClaude) return reader.shown
        // Some lists of messages are built from the bottom up.
        val shown = reader.withoutRepeats().sortedBy { boundsOf(it.node).top }
        // The page of a poll, over the conversation: all its buttons are of use.
        if (shown.none { it.kind == PageRowKind.FIELD } && shown.any { it.kind.isChoice }) return shown
        val rows = shown.map { it.row }
        val names = if (app == ChatScreen.MESSENGER) {
            val title = ScreenMessages.titleAmong(rows.takeWhile { it.place == RowPlace.OUTSIDE }.map { it.text })
            MessageBook.names(app) + ChatFinder.names(app) + setOfNotNull(title)
        } else {
            null
        }
        return MessageRows.of(rows, names, isReadOut = app == ChatSearch.GOOGLE_MESSAGES)
            .mapIndexedNotNull { index, row -> row?.let { Shown(it, shown[index].node, shown[index].pressed) } }
    }

    /** Reads a page from its top to its bottom. [list] is the part of it that scrolls. [isPlain]: it only has texts and buttons. */
    private class Reader(private val maxButtonHeight: Int, private val list: Rect?, private val isPlain: Boolean) {
        val shown = mutableListOf<Shown>()
        private val density = Resources.getSystem().displayMetrics.density
        private val minMessageHeight = MIN_MESSAGE_HEIGHT * density
        private var seen = 0

        /** Where the choices are, with all that is said of each. */
        private val choices = mutableListOf<Rect>()

        /** The name of a choice may be beside its box, and the one of a picture around it: both are then read twice. */
        fun withoutRepeats(): List<Shown> {
            val pictures = shown.filter { it.kind == PageRowKind.PICTURE }.map { boundsOf(it.node) }
            return shown.filter { row ->
                val bounds = boundsOf(row.node)
                when (row.kind) {
                    PageRowKind.TEXT -> choices.none { it.contains(bounds) } &&
                        !(PhonePages.isPictureName(row.text) && pictures.any { bounds.contains(it) })
                    PageRowKind.BUTTON -> choices.none { it.contains(bounds) }
                    else -> true
                }
            }
        }

        private fun isInList(bounds: Rect) = list != null && list.contains(bounds.centerX(), bounds.centerY())

        private fun isPicture(node: AccessibilityNodeInfo): Boolean {
            val bounds = boundsOf(node)
            if (minOf(bounds.width(), bounds.height()) < MIN_PICTURE * density || !isInList(bounds)) return false
            // The background of the conversation is an image too.
            if (list == null || bounds.height() >= list.height()) return false
            if (node.className?.contains("Image") == true) return true
            val name = textOf(node).orEmpty()
            // A message may also be about a photo.
            if (MessageRows.isMine(name) || MessageRows.isVoice(name)) return false
            return ((node.isClickable || node.isLongClickable) && PhonePages.isPictureName(name)) ||
                (node.className?.endsWith("Button") == true && node.isLongClickable && ',' !in name && !hasTextInside(node))
        }

        /** Messenger draws a photo as a high button to be held, and its texts as something else. */
        private fun hasTextInside(node: AccessibilityNodeInfo): Boolean {
            var isFound = false
            visit(node) { inner, depth ->
                if (depth > 0 && textOf(inner) != null) isFound = true
                !isFound
            }
            return isFound
        }

        /** The ticks under a message, whose name is no message. */
        private fun isIcon(node: AccessibilityNodeInfo, bounds: Rect) = !isPlain && node.className?.contains("Image") == true &&
            bounds.height() < minMessageHeight && isInList(bounds)

        /** What a conversation has that is neither a text nor a button. */
        private fun isSpecial(node: AccessibilityNodeInfo) = !isPlain && (isPicture(node) || isBox(node))

        /** A message that can be ticked, to be deleted with others, is still a message. */
        private fun isBox(node: AccessibilityNodeInfo): Boolean {
            if (!node.isCheckable) return false
            val bounds = boundsOf(node)
            val isNamedSo = boxNames.any { node.className?.contains(it) == true }
            return isInList(bounds) && bounds.height() <= MAX_CHOICE_HEIGHT * density && (isNamedSo || !node.isLongClickable)
        }

        private fun addPicture(node: AccessibilityNodeInfo) {
            val bounds = boundsOf(node)
            add(PageRowKind.PICTURE, PictureNote(bounds.width(), bounds.height()).toString(), node)
        }

        private fun addChoice(box: AccessibilityNodeInfo) {
            var choice = box
            // All that is around this box and no other is about it.
            while (true) {
                val around = choice.parent?.takeIf { boundsOf(it).height() <= MAX_CHOICE_HEIGHT * density } ?: break
                if (boxesIn(around) != 1) break
                choice = around
            }
            val texts = mutableListOf<String>()
            visit(choice) { node, _ ->
                textOf(node)?.let { texts += it }
                true
            }
            val said = texts.distinct().filter { text -> texts.none { it != text && text in it } }
            val label = WatchRemoteProtocol.cleanMessage(said.joinToString(" \u00B7 ")).orEmpty()
            if (label.isEmpty()) return
            choices += boundsOf(choice)
            add(if (isTicked(box)) PageRowKind.CHOSEN else PageRowKind.CHOICE, label, choice, box)
        }

        // What replaces it only came with Android 16.
        @Suppress("DEPRECATION")
        private fun isTicked(box: AccessibilityNodeInfo) = box.isChecked

        private fun boxesIn(node: AccessibilityNodeInfo): Int {
            var boxes = 0
            visit(node) { inner, _ ->
                if (isBox(inner)) boxes++
                boxes < 2
            }
            return boxes
        }

        private fun add(kind: PageRowKind, text: String, node: AccessibilityNodeInfo, pressed: AccessibilityNodeInfo = node) {
            val bounds = boundsOf(node)
            val place = if (list == null || kind == PageRowKind.FIELD || !isInList(bounds)) {
                RowPlace.OUTSIDE
            } else {
                val isWhole = !isPlain && bounds.width() * 100 >= list.width() * WHOLE_ROW
                val said = (if (isWhole) textBoundsIn(node) else null) ?: bounds
                PhonePages.placeOf(said.left - list.left, list.right - said.right, list.width(), isPlain && kind == PageRowKind.BUTTON)
            }
            val row = ShownRow(kind, text, place, isSmall = bounds.height() < minMessageHeight, isHeld = node.isLongClickable)
            shown += Shown(row, node, pressed)
        }

        fun read(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser || node.isPassword || seen++ > MAX_NODES) return
            if (node.isEditable) {
                val text = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
                add(PageRowKind.FIELD, WatchRemoteProtocol.cleanMessage(text).orEmpty(), node)
                return
            }
            if (isSpecial(node)) {
                if (isBox(node)) addChoice(node) else addPicture(node)
                return
            }
            val inner = mutableListOf<AccessibilityNodeInfo>()
            // A message around a picture or a poll is not one button, and its name only repeats what it has.
            var isAround = false
            if (node.isClickable && boundsOf(node).height() < maxButtonHeight) {
                val texts = mutableListOf<String>()
                childrenOf(node).forEach { collect(it, texts, inner) }
                isAround = inner.any(::isSpecial)
                val label = WatchRemoteProtocol.cleanMessage(textOf(node) ?: texts.distinct().joinToString(" \u00B7 ")).orEmpty()
                if (!isAround && label.length in 1..MAX_BUTTON) {
                    add(PageRowKind.BUTTON, label, node)
                    inner.forEach(::read)
                    return
                }
            }
            textOf(node)?.takeUnless { isAround || isIcon(node, boundsOf(node)) }?.let(WatchRemoteProtocol::cleanMessage)?.let { text ->
                // Many texts are said once by the row and once more inside it.
                val again = shown.lastOrNull()?.let { text in it.text && boundsOf(it.node).contains(boundsOf(node)) } == true
                if (!again) add(PageRowKind.TEXT, text, node)
            }
            childrenOf(node).forEach(::read)
        }

        /** The texts of one button, without those of the buttons inside it. */
        private fun collect(node: AccessibilityNodeInfo, texts: MutableList<String>, inner: MutableList<AccessibilityNodeInfo>) {
            if (!node.isVisibleToUser || node.isPassword || seen++ > MAX_NODES) return
            if (node.isClickable || node.isEditable || isSpecial(node)) {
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
