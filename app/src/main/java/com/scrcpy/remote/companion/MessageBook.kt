package com.scrcpy.remote.companion

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.scrcpy.remote.watch.BeeperChats
import com.scrcpy.remote.watch.BeeperMessage
import com.scrcpy.remote.watch.BeeperNetwork
import com.scrcpy.remote.watch.BeeperRoom
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatKey
import com.scrcpy.remote.watch.ChatKeys
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.MirroredApps
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ScreenMessages
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The conversations of the apps the user chose, put together from their notifications, from what
 * those apps show while the phone is used and from Beeper when they are connected there. Kept in memory
 * only: nothing of it is ever written to the disk or to the log, and it is gone with the process.
 */
internal object MessageBook {
    private const val TAG = "MessageBook"
    private const val MAX_PICTURES = 6

    /** Beeper tells of several changes for one message. */
    private const val SETTLE_MS = 400L
    private const val REFRESH_MS = 2_500L

    /** The notification of the app itself comes first when it can: it knows what the user has muted there. */
    private const val NOTICE_MS = 3_000L

    /** What is older when Beeper tells it alerts nobody any more. */
    private const val NEWS_MS = 10 * 60_000L

    /** Beeper may be that late behind the app before it is taken for disconnected. */
    private const val LATE_MS = 60_000L

    /** For a watch out of reach when a message comes. */
    private val retriesMs = listOf(30_000L, 60_000L, 120_000L, 300_000L, 600_000L, 900_000L, 1_800_000L)

    private val notMessages = setOf(
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_TRANSPORT,
    )

    private class Answer(val intent: PendingIntent, val inputs: Array<RemoteInput>, val needsUnlock: Boolean)

    private class Known(val packageName: String, var chat: Chat) {
        /** Null once the notification is gone from the phone. */
        var notificationKey: String? = null

        /** What it was known by until now. */
        var key: ChatKey? = null
        var answer: Answer? = null
        var markRead: PendingIntent? = null
        var open: PendingIntent? = null

        /** What the buttons of the notification are for, by Android's own numbers. */
        var buttons: List<Int> = emptyList()

        /** The messages that no notification has told yet, by their ids. */
        val seen = mutableSetOf<String>()

        /** In Base64, by the id of the message. */
        val pictures = LinkedHashMap<String, String>()

        /** Where it is in Beeper, or null when it is not there. */
        var room: BeeperRoom? = null

        /** See [com.scrcpy.remote.watch.BlendedChat]. */
        var names = emptyMap<String, String>()
        var stands = emptySet<String>()

        /** The time of the last message Beeper has told. */
        var toldMs = 0L

        /** The last message the user has read, which Beeper may not know. */
        var readTo: String? = null

        /** New messages of Beeper that the watch has not been alerted of. */
        val quiet = mutableSetOf<String>()

        /** Beeper and the notifications have no message in common yet: they may be of two namesakes. */
        var isDoubtful = false

        /** Who the user talks with, when there is only one person. */
        val name: String? get() = chat.title.takeIf { room?.isOneToOne == true }

        fun setRead() {
            readTo = chat.lines.lastOrNull()?.id
            quiet.clear()
            chat = chat.copy(unread = 0)
        }
    }

    /** What a notification says, before it is put with what is known. */
    private class Told(val title: String, val lines: List<ChatLine>, val pictures: Map<String, String>)

    private val book = LinkedHashMap<String, Known>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // One at a time and in order: a notification may be gone right after it came.
    private val reading = Dispatchers.IO.limitedParallelism(1)
    private val mail = Dispatchers.IO.limitedParallelism(1)

    /** The conversations the watch has yet to be told about, and whether for a new message. */
    private val untold = LinkedHashMap<String, Boolean>()
    private var telling: Job? = null

    /** What Beeper last said of each of its conversations, to only read again those that have changed. */
    private val stamps = mutableMapOf<String, BeeperRoom>()

    /** Beeper has been read once: what comes from now on is news. */
    @Volatile
    private var isStarted = false

    @Volatile
    private var isRefreshing = false

    /** False until the user has allowed the access and chosen an app. */
    fun isReadable(context: Context): Boolean =
        MessageAccessService.isAllowed(context) && RemoteShortcutStore(context).messageApps.isNotEmpty()

    fun posted(context: Context, sbn: StatusBarNotification, alerts: Boolean) {
        if (sbn.packageName !in RemoteShortcutStore(context).messageApps || !isMessage(sbn)) return
        scope.launch(reading) {
            // It would tell once more what is read in Beeper itself.
            if (sbn.packageName != BeeperNetwork.BEEPER.packageName || !isStarted) read(context, sbn, alerts)
        }
    }

    fun removed(context: Context, sbn: StatusBarNotification) {
        scope.launch(reading) {
            val id = synchronized(book) {
                val (id, known) = book.entries.firstOrNull { it.value.notificationKey == sbn.key } ?: return@launch
                known.notificationKey = null
                known.setRead()
                known.chat = known.chat.copy(canMarkRead = false)
                id
            }
            tell(context, id, new = false)
        }
    }

    /**
     * Copies the conversation that [page] shows: what the user writes on the phone, which no notification
     * tells, what comes meanwhile and what was said before. In doubt about which one it is, it does nothing.
     */
    fun shown(context: Context, packageName: String, page: PhonePage.Conversation) {
        val rows = page.rows
        // Not while a notification is being put with what is known.
        scope.launch(reading) {
            val id = synchronized(book) {
                // Beeper tells it all, with the time of each message.
                if (book.values.any { it.packageName == packageName && it.room != null }) return@launch
                val chats = book.values.filter { it.packageName == packageName }.map { it.chat }
                val found = ScreenMessages.chatOf(rows, chats, page.isAtEnd)
                val known = (if (found != null) book[found.id] else newOf(context, packageName, rows, chats)) ?: return@launch
                val chat = known.chat
                // Messenger says who wrote each message.
                val isAlone = packageName != ChatScreen.MESSENGER && known.key?.isGroup != true && ScreenMessages.isAlone(rows, chat)
                val isAtEnd = page.isAtEnd || found == null
                val new = ScreenMessages.newIn(rows, chat, System.currentTimeMillis(), isAtEnd, isAlone)
                val room = Chats.MAX_LINES - chat.lines.size - new.size
                val older = ScreenMessages.olderIn(rows, chat, isAlone, room)
                val lines = (older + chat.lines + new).sortedBy { it.atMs }.takeLast(Chats.MAX_LINES)
                if (lines.isEmpty() || lines == chat.lines) return@launch
                known.seen += (older + new).map { it.id }
                known.seen.retainAll(lines.mapTo(mutableSetOf()) { it.id })
                // Who has answered has read what came before.
                known.chat = chat.copy(lines = lines, unread = if (lines.last().sender.isEmpty()) 0 else chat.unread)
                book[chat.id] = known
                keepLatest()
                chat.id
            }
            tell(context, id, new = false)
        }
    }

    /** A conversation the user writes in and that no notification has told about, or null in doubt. */
    private fun newOf(context: Context, packageName: String, rows: List<PageRow>, chats: List<Chat>): Known? {
        val title = titleOf(ScreenMessages.newTitleIn(rows))
        val app = appName(context, packageName)
        // It may be one of those that are known, on a part of it that is not.
        if (title.isEmpty() || title.equals(app, ignoreCase = true) || chats.any { it.title.equals(title, ignoreCase = true) }) return null
        val id = Chats.idOf("$packageName|screen|$title")
        return Known(packageName, Chat(id, app, title, 0, canReply = true, canReact = false, lines = emptyList())).apply {
            key = ChatKey(title, isGroup = null, shortcuts = emptySet(), notification = "")
        }
    }

    /** Those that are not read stay longer. */
    private fun keepLatest() {
        while (book.size > Chats.MAX_CHATS) {
            val byUse = compareBy<Map.Entry<String, Known>>({ it.value.chat.unread > 0 }, { it.value.chat.lines.last().atMs })
            val oldest = book.entries.minWithOrNull(byUse)?.key ?: return
            book.remove(oldest)
        }
    }

    /** The app and the name of a conversation that only the screen has told about, to be looked for there. */
    fun onlySeen(id: String): Pair<String, String>? = synchronized(book) {
        book[id]?.takeIf { it.open == null && it.answer == null }?.let { it.packageName to it.chat.title }
    }

    /** The app has sent [text] with its own button. */
    fun sent(context: Context, id: String, text: String) {
        change(id) { known ->
            val mine = listOfNotNull(Chats.lineOf(System.currentTimeMillis(), null, text, hasPicture = false))
            known.chat = known.chat.copy(lines = Chats.merged(known.chat.lines, mine))
            known.setRead()
        }
        tell(context, id, new = false)
    }

    /** The user has changed the [apps] whose messages go to the watch. */
    fun keepOnly(context: Context, apps: Set<String>) {
        val hasAll = BeeperNetwork.BEEPER.packageName in apps
        synchronized(book) { book.values.removeAll { it.packageName !in apps && !(hasAll && it.room != null) } }
        follow(context, isAnew = true)
    }

    /** Has Beeper tell what changes there, and reads what it has. Does nothing until the user has allowed it. */
    fun follow(context: Context, isAnew: Boolean = false) {
        if (!BeeperSource.canRead(context)) return
        val app = context.applicationContext
        BeeperSource.follow(app) {
            if (!isRefreshing) {
                isRefreshing = true
                scope.launch {
                    delay(SETTLE_MS)
                    isRefreshing = false
                    launch(reading) { readBeeper(app) }
                }
            }
        }
        scope.launch(reading) {
            if (isAnew) stamps.clear()
            if (isAnew || !isStarted) readBeeper(app)
        }
    }

    /** Asks Beeper what it has now, in all of its conversations or in [id] whatever it said before. */
    suspend fun refresh(context: Context, id: String? = null) {
        val isThere = synchronized(book) { if (id == null) isStarted else book[id]?.room != null }
        if (!isThere) return
        val app = context.applicationContext
        val job = scope.launch(reading) { readBeeper(app, id) }
        // What is known already is better than no answer.
        withTimeoutOrNull(REFRESH_MS) { job.join() }
    }

    private fun readBeeper(context: Context, id: String? = null) {
        val rooms = if (BeeperSource.canRead(context)) BeeperSource.rooms(context) else null
        if (rooms == null) {
            leaveBeeper()
            return
        }
        val apps = RemoteShortcutStore(context).messageApps
        val asked = synchronized(book) { book[id]?.room?.id }
        val manager = context.getSystemService(NotificationManager::class.java)
        // As with the notifications, the watch is as quiet as the phone is.
        val isQuiet = manager?.currentInterruptionFilter.let {
            it == NotificationManager.INTERRUPTION_FILTER_PRIORITY || it == NotificationManager.INTERRUPTION_FILTER_ALARMS ||
                it == NotificationManager.INTERRUPTION_FILTER_NONE
        }
        for (room in rooms) {
            // The user who adds Beeper itself wants all that it has.
            if (room.network.packageName !in apps && BeeperNetwork.BEEPER.packageName !in apps) continue
            if (stamps[room.id] == room && room.id != asked) continue
            val told = BeeperSource.messages(context, room) ?: continue
            stamps[room.id] = room
            val namesakes = rooms.filter { it.network == room.network }
            put(context, room, namesakes, told, alerts = isStarted && !isQuiet && !room.isMuted)
        }
        isStarted = true
    }

    /** Beeper is not there any more: its conversations go on with the notifications and the screen, as the others. */
    private fun leaveBeeper() {
        stamps.clear()
        isStarted = false
        synchronized(book) {
            for (known in book.values) {
                known.room = null
                known.chat = known.chat.copy(isWhole = false)
            }
        }
    }

    /** Puts what Beeper has [told] of [room] with what the notifications have said of it. */
    private fun put(context: Context, room: BeeperRoom, namesakes: List<BeeperRoom>, told: List<BeeperMessage>, alerts: Boolean) {
        val app = room.network.packageName
        val (id, isNews) = synchronized(book) {
            val free = book.values.filter { it.packageName == app && it.room == null }
                .map { BeeperChats.Candidate(it.chat, it.key?.isGroup) }
            val known = book.values.firstOrNull { it.room?.id == room.id }
                ?: BeeperChats.chatOf(room, told, namesakes, free)?.let { book[it] }
                ?: newIn(context, room)
            val before = known.chat
            val isFirst = known.room == null
            // The name it has in its own app is the one to look for there.
            val title = before.title.takeIf { known.answer != null }.orEmpty().ifEmpty { room.title }.ifEmpty { before.app }
            known.room = room
            known.chat = before.copy(title = title, isWhole = true, canReply = true, canReact = app == ChatScreen.MESSENGER)
            known.key = (known.key ?: ChatKey(title, null, emptySet(), "")).copy(isGroup = !room.isOneToOne)
            val blend = BeeperChats.withBeeper(before.lines, told, known.names, known.seen, known.name)
            if (blend.lines.isEmpty()) return
            if (blend.isShared) known.isDoubtful = false else if (isFirst && known.answer != null) known.isDoubtful = true
            known.names = blend.names
            known.stands = blend.stands
            known.seen.clear()
            known.toldMs = told.maxOf { it.atMs }
            val received = blend.lines.takeLastWhile { it.sender.isNotEmpty() }
            val counted = BeeperChats.unreadOf(blend.lines, room.unread, known.toldMs, known.readTo)
            // While its notification is there, the app itself says that it is not read.
            val unread = if (known.notificationKey != null) maxOf(counted, minOf(before.unread, received.size)) else counted
            known.chat = known.chat.copy(lines = blend.lines, unread = unread)
            val since = System.currentTimeMillis() - NEWS_MS
            if (alerts) known.quiet += received.filter { it.id in blend.new && it.atMs > since }.map { it.id }
            known.quiet.retainAll(received.mapTo(mutableSetOf()) { it.id })
            book[before.id] = known
            keepLatest()
            if (before.id !in book || (known.chat == before && known.quiet.isEmpty())) return
            // At the start, the watch only needs to hear of what is to be read.
            if (!isStarted && unread == 0 && before.lines.isEmpty()) return
            before.id to known.quiet.isNotEmpty()
        }
        tell(context, id, new = false)
        if (isNews) {
            scope.launch {
                delay(NOTICE_MS)
                launch(reading) { alert(context, id) }
            }
        }
    }

    private fun newIn(context: Context, room: BeeperRoom): Known {
        val app = room.network.packageName
        val id = Chats.idOf("beeper|" + room.id)
        val name = appName(context, app, otherwise = room.network.label)
        return Known(app, Chat(id, name, "", 0, canReply = true, canReact = false, lines = emptyList()))
    }

    /** For the messages of Beeper that no notification has told in the meantime. */
    private fun alert(context: Context, id: String) {
        synchronized(book) {
            val known = book[id] ?: return
            // Beeper may count a message after it has told it.
            if (known.quiet.isEmpty() || known.chat.unread == 0) return
            known.quiet.clear()
        }
        tell(context, id, new = true)
    }

    /** Whether an answer goes through Beeper, and not through the app's own notification. */
    private fun goesByBeeper(context: Context, known: Known): Boolean {
        if (known.room == null || !BeeperSource.canSend(context)) return false
        val answer = known.answer ?: return true
        if (known.isDoubtful) return false
        if (known.notificationKey != null) return answer.needsUnlock && isLocked(context)
        // Beeper has lost the app when messages come that it does not have.
        val late = known.toldMs + LATE_MS..System.currentTimeMillis() - LATE_MS
        return known.chat.lines.none { it.sender.isNotEmpty() && it.atMs in late }
    }

    /** Whether the conversation can be answered without its app being shown. */
    fun isInBeeper(context: Context, id: String): Boolean =
        synchronized(book) { book[id]?.let { goesByBeeper(context, it) } == true }

    private fun isLocked(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true

    /** The latest first, each with its last message only. */
    fun chats(): List<Chat> = synchronized(book) {
        book.values.map { it.chat }.sortedByDescending { it.lines.last().atMs }.take(Chats.MAX_CHATS)
            .map { it.copy(lines = it.lines.takeLast(1)) }
    }

    fun chat(id: String): Chat? = synchronized(book) { book[id]?.chat }

    /** Those who wrote in the conversations of an app. */
    fun names(packageName: String): Set<String> = synchronized(book) {
        book.values.filter { it.packageName == packageName }.flatMap { known -> known.chat.lines.map { it.sender } + known.chat.title }
            .filterTo(mutableSetOf()) { it.isNotEmpty() }
    }

    fun picture(id: String, line: String): String? = synchronized(book) { book[id]?.pictures?.get(line) }

    fun packageOf(id: String): String? = synchronized(book) { book[id]?.packageName }

    fun buttonsOf(id: String): List<Int> = synchronized(book) { book[id]?.buttons.orEmpty() }

    /**
     * Answers as the notification's own field does, so the app itself sends the message, or through Beeper.
     * What one of them does not send is never tried with the other: it could then be sent twice.
     */
    fun reply(context: Context, id: String, text: String): RemoteStatus {
        val known = synchronized(book) { book[id] } ?: return RemoteStatus.NOT_FOUND
        val room = known.room
        if (room != null && goesByBeeper(context, known)) {
            if (!BeeperSource.send(context, room, text)) return RemoteStatus.NOT_SENT
            sent(context, id, text)
            return RemoteStatus.DONE
        }
        val answer = known.answer ?: return RemoteStatus.NOT_FOUND
        if (answer.needsUnlock && isLocked(context)) return RemoteStatus.LOCKED
        val results = Bundle().apply { answer.inputs.forEach { putCharSequence(it.resultKey, text) } }
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(answer.inputs, intent, results)
        RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
        try {
            answer.intent.send(context, 0, intent)
        } catch (_: PendingIntent.CanceledException) {
            Log.w(TAG, "The app takes no answer any more")
            return RemoteStatus.NOT_SENT
        }
        sent(context, id, text)
        return RemoteStatus.DONE
    }

    /** Clears the notification. [read] has the app mark the conversation as read, when it has a button for that. */
    fun seen(context: Context, id: String, read: Boolean): RemoteStatus {
        val known = synchronized(book) { book[id] } ?: return RemoteStatus.NOT_FOUND
        val key = known.notificationKey
        if (key != null) {
            val marked = try {
                known.markRead?.takeIf { read }?.send() != null
            } catch (_: PendingIntent.CanceledException) {
                false
            }
            if (!marked) MessageAccessService.current?.cancelNotification(key)
        }
        change(id) { it.setRead() }
        tell(context, id, new = false)
        return RemoteStatus.DONE
    }

    fun reacted(context: Context, id: String, line: String, reaction: Reaction) {
        change(id) { known ->
            val lines = known.chat.lines.map { if (it.id == line) it.copy(reaction = reaction) else it }
            known.chat = known.chat.copy(lines = lines)
        }
        tell(context, id, new = false)
    }

    /** Opens the conversation as a tap on its notification does. False when there is nothing to open it with. */
    // What replaces the deprecated constant only came with Android 16.
    @Suppress("DEPRECATION")
    fun open(activity: Activity, id: String): Boolean {
        val intent = synchronized(book) { book[id]?.open } ?: return false
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else {
            null
        }
        return try {
            intent.send(activity, 0, null, null, null, null, options)
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        }
    }

    private fun change(id: String, action: (Known) -> Unit) = synchronized(book) {
        book[id]?.let(action)
        Unit
    }

    private fun isMessage(sbn: StatusBarNotification): Boolean =
        !sbn.isOngoing && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            sbn.notification.category !in notMessages

    private fun read(context: Context, sbn: StatusBarNotification, alerts: Boolean) {
        val notification = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val app = nameOf(context, sbn)
        val texts = style?.let(::linesOf).orEmpty()
        val key = keyOf(sbn, style, texts)
        val (id, before) = synchronized(book) {
            // Those of two apps of the other phone may have the same name.
            val same = book.filterValues { it.packageName == sbn.packageName && it.chat.app == app }
            val known = same.mapNotNull { (id, known) ->
                known.key?.let { id to it.copy(lines = known.chat.lines.mapTo(mutableSetOf()) { it.id } + known.names.keys) }
            }
            val id = ChatKeys.find(key, known.toMap())
                ?: BeeperChats.sharing(texts, same.values.filter { it.room != null && it.answer == null }.map { it.chat })
                ?: newId(sbn, key)
            id to book[id]
        }
        // By the ids of the notification too, for the same ones not to be read again.
        val known = before?.run {
            pictures + names.filterValues { it in pictures }.mapValues { (_, line) -> pictures.getValue(line) }
        }.orEmpty()
        val told = if (style != null) {
            conversation(context, notification, style, known)
        } else {
            plain(context, sbn, before?.chat?.lines?.lastOrNull(), known)
        }
        val was = before?.chat
        val shown = was?.lines.orEmpty()
        val blend = before?.takeIf { it.room != null }
            ?.let { BeeperChats.withNotice(shown, told.lines, it.names, it.stands, it.name) }
        val old = if (blend == null) ScreenMessages.settled(shown, before?.seen.orEmpty(), told.lines) else shown
        val lines = blend?.lines ?: Chats.merged(old, told.lines)
        if (lines.isEmpty()) return
        val received = lines.takeLastWhile { it.sender.isNotEmpty() }
        val new = if (blend == null) Chats.countNew(old, told.lines) else received.count { it.id in blend.new }
        // Beeper was faster, and the watch has not been alerted yet.
        val waiting = received.count { it.id in before?.quiet.orEmpty() }
        val actions = actionsOf(notification)
        val isChanged = synchronized(book) {
            val entry = book.getOrPut(id) {
                Known(sbn.packageName, Chat(id, app, "", 0, false, false, emptyList()))
            }
            if (blend != null) {
                if (blend.isShared) entry.isDoubtful = false else if (entry.answer == null) entry.isDoubtful = true
                entry.names = blend.names
                entry.stands = blend.stands
                // It is up to this notification to alert, as quiet as it may be.
                entry.quiet.clear()
            }
            entry.notificationKey = sbn.key
            entry.key = key.copy(
                shortcuts = key.shortcuts + entry.key?.shortcuts.orEmpty(),
                isGroup = key.isGroup ?: entry.key?.isGroup,
                lines = emptySet(),
            )
            // An app may leave its answer out of an update, as while it sends one: the old one still works.
            answerIn(actions)?.let { entry.answer = it }
            entry.markRead = actions
                .firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ }?.actionIntent
            entry.open = notification.contentIntent ?: entry.open
            entry.buttons = actions.map { it.semanticAction }
            entry.pictures += told.pictures.mapKeys { (line, _) -> blend?.names?.get(line) ?: line }
            entry.pictures.keys.retainAll(lines.filter { it.hasPicture }.map { it.id }.takeLast(MAX_PICTURES).toSet())
            entry.chat = entry.chat.copy(
                title = entry.chat.title.takeIf { entry.room != null }.orEmpty()
                    .ifEmpty { told.title }.ifEmpty { entry.chat.title }.ifEmpty { entry.chat.app },
                unread = maxOf(entry.chat.unread, waiting) + new,
                canReply = entry.answer != null || entry.room != null,
                canReact = sbn.packageName == ChatScreen.MESSENGER,
                canMarkRead = entry.markRead != null,
                lines = lines.map { it.copy(hasPicture = it.id in entry.pictures) },
            )
            keepLatest()
            entry.chat != was
        }
        val isNews = new + waiting > 0
        if (isNews || isChanged) tell(context, id, new = alerts && isNews)
    }

    /** Without their pictures, which take longer to read. */
    private fun linesOf(style: NotificationCompat.MessagingStyle): List<ChatLine> = style.messages.mapNotNull { message ->
        Chats.lineOf(message.timestamp, senderOf(message, style), message.text?.toString(), hasPicture = false)
    }

    /** The app a notification comes from, which may be on another phone. */
    private fun nameOf(context: Context, sbn: StatusBarNotification): String {
        val under = sbn.notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        return MirroredApps.nameOf(sbn.packageName, under) ?: appName(context, sbn.packageName)
    }

    private fun keyOf(sbn: StatusBarNotification, style: NotificationCompat.MessagingStyle?, lines: List<ChatLine>): ChatKey {
        val title = style?.conversationTitle ?: when {
            style == null -> sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)
            style.isGroupConversation -> null
            else -> style.messages.mapNotNull { senderOf(it, style) }.lastOrNull()
        }
        return ChatKey(
            title = titleOf(title),
            isGroup = when {
                style == null -> null
                style.isGroupConversation -> true
                // Some apps name in the same way the conversation with only one person.
                style.conversationTitle != null -> null
                else -> false
            },
            shortcuts = setOfNotNull(sbn.notification.shortcutId),
            notification = sbn.key,
            lines = lines.mapTo(mutableSetOf()) { it.id },
        )
    }

    private fun newId(sbn: StatusBarNotification, key: ChatKey): String {
        val id = Chats.idOf(sbn.packageName + "|" + (key.shortcuts.firstOrNull() ?: sbn.key))
        // An app may use one notification for its conversations in turn.
        return if (id in book) Chats.idOf(sbn.packageName + "|" + sbn.key + "|" + key.title) else id
    }

    private fun titleOf(title: CharSequence?): String = ChatKeys.titleOf(WatchRemoteProtocol.cleanMediaText(title?.toString()))

    /** Null for the user. */
    private fun senderOf(message: NotificationCompat.MessagingStyle.Message, style: NotificationCompat.MessagingStyle): String? =
        message.person?.takeUnless { isUser(it, style.user) }?.let { it.name?.toString() ?: "?" }

    private fun conversation(
        context: Context,
        notification: Notification,
        style: NotificationCompat.MessagingStyle,
        known: Map<String, String>,
    ): Told {
        val pictures = mutableMapOf<String, String>()
        val lines = (style.historicMessages + style.messages).takeLast(Chats.MAX_LINES).mapNotNull { message ->
            val uri = message.dataUri?.takeIf { message.dataMimeType?.startsWith("image/") == true }
            val sender = senderOf(message, style)
            val line = Chats.lineOf(message.timestamp, sender, message.text?.toString(), hasPicture = uri != null)
            // Android lets this app read it only while the notification is there.
            if (line != null && uri != null && line.id !in known) {
                MessagePictures.read(context, uri)?.let { pictures[line.id] = it }
            }
            line?.copy(hasPicture = line.id in known || line.id in pictures)
        }.filter { it.text.isNotEmpty() || it.hasPicture }.toMutableList()
        val last = lines.lastOrNull()
        if (last != null && last.sender.isNotEmpty() && !last.hasPicture) {
            MessagePictures.of(context, notification)?.let {
                pictures[last.id] = it
                lines[lines.lastIndex] = last.copy(hasPicture = true)
            }
        }
        val title = style.conversationTitle?.toString()
            ?: lines.lastOrNull { it.sender.isNotEmpty() }?.sender
            ?: notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        return Told(titleOf(title), lines, pictures)
    }

    private fun isUser(person: Person, user: Person): Boolean =
        if (person.key != null && user.key != null) person.key == user.key else person.name?.toString() == user.name?.toString()

    /** Any other notification: its title and its text, unless they only say [last] again. */
    private fun plain(context: Context, sbn: StatusBarNotification, last: ChatLine?, known: Map<String, String>): Told {
        val extras = sbn.notification.extras
        val title = titleOf(extras.getCharSequence(Notification.EXTRA_TITLE))
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()
        val sender = title.ifEmpty { nameOf(context, sbn) }
        val picture = MessagePictures.of(context, sbn.notification)
        val line = Chats.lineOf(sbn.postTime, sender, text, hasPicture = picture != null)
            ?: return Told(title, emptyList(), emptyMap())
        if (last != null && last.sender == line.sender && last.text == line.text) return Told(title, emptyList(), known)
        return Told(title, listOf(line), if (picture != null) mapOf(line.id to picture) else emptyMap())
    }

    /** Those of the phone, then those an app adds for watches only. */
    private fun actionsOf(notification: Notification): List<NotificationCompat.Action> =
        (0 until NotificationCompat.getActionCount(notification)).mapNotNull { NotificationCompat.getAction(notification, it) } +
            NotificationCompat.WearableExtender(notification).actions

    private fun answerIn(actions: List<NotificationCompat.Action>): Answer? {
        val found = actions.filter { action ->
            action.actionIntent != null && action.remoteInputs?.any { it.allowFreeFormInput } == true
        }
        val action = found.firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY }
            ?: found.firstOrNull() ?: return null
        val inputs = action.remoteInputs.orEmpty().filter { it.allowFreeFormInput }.toTypedArray()
        return Answer(action.actionIntent ?: return null, inputs, action.isAuthenticationRequired)
    }

    /** [otherwise] is for an app that is not on the phone. */
    fun appName(context: Context, packageName: String, otherwise: String = packageName): String {
        val name = try {
            context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
        } catch (_: PackageManager.NameNotFoundException) {
            otherwise
        }
        return WatchRemoteProtocol.cleanMediaText(name)
    }

    private fun tell(context: Context, id: String, new: Boolean) {
        synchronized(untold) {
            untold[id] = new || untold[id] == true
            telling?.cancel()
            telling = scope.launch(mail) {
                for (wait in retriesMs) {
                    if (tellAll(context)) return@launch
                    delay(wait)
                }
                tellAll(context)
            }
        }
    }

    /** False when the watch is out of reach. */
    private fun tellAll(context: Context): Boolean {
        while (true) {
            val (id, new) = synchronized(untold) {
                val next = untold.entries.firstOrNull()?.toPair() ?: return true
                untold.remove(next.first)
                next
            }
            val chat = chat(id) ?: continue
            // A message read on the phone in the meantime is no news any more.
            val path = if (new && chat.unread > 0) WatchRemoteProtocol.PATH_CHAT_NEW else WatchRemoteProtocol.PATH_CHAT_CHANGED
            val reply = RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.CHAT, chat = chat)
            if (!WatchMail.send(context, path, WatchRemoteProtocol.encodeReply(reply))) {
                synchronized(untold) { untold[id] = new || untold[id] == true }
                return false
            }
        }
    }
}
