package com.scrcpy.remote.companion

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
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
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatKey
import com.scrcpy.remote.watch.ChatKeys
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.Chats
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

/**
 * The conversations of the apps the user chose, put together from their notifications and from what
 * those apps show while the phone is used. Kept in memory
 * only: nothing of it is ever written to the disk or to the log, and it is gone with the process.
 */
internal object MessageBook {
    private const val TAG = "MessageBook"
    private const val MAX_PICTURES = 6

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

    /** False until the user has allowed the access and chosen an app. */
    fun isReadable(context: Context): Boolean =
        MessageAccessService.isAllowed(context) && RemoteShortcutStore(context).messageApps.isNotEmpty()

    fun posted(context: Context, sbn: StatusBarNotification, alerts: Boolean) {
        if (sbn.packageName !in RemoteShortcutStore(context).messageApps || !isMessage(sbn)) return
        scope.launch(reading) { read(context, sbn, alerts) }
    }

    fun removed(context: Context, sbn: StatusBarNotification) {
        scope.launch(reading) {
            val id = synchronized(book) {
                val (id, known) = book.entries.firstOrNull { it.value.notificationKey == sbn.key } ?: return@launch
                known.notificationKey = null
                known.chat = known.chat.copy(unread = 0, canMarkRead = false)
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
        change(id) { chat ->
            val mine = listOfNotNull(Chats.lineOf(System.currentTimeMillis(), null, text, hasPicture = false))
            chat.copy(lines = Chats.merged(chat.lines, mine), unread = 0)
        }
        tell(context, id, new = false)
    }

    /** The user no longer wants an app on the watch. */
    fun forget(packageName: String) = synchronized(book) {
        book.values.removeAll { it.packageName == packageName }
        Unit
    }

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

    /** Answers as the notification's own field does, so the app itself sends the message. */
    fun reply(context: Context, id: String, text: String): RemoteStatus {
        val answer = synchronized(book) { book[id]?.answer } ?: return RemoteStatus.NOT_FOUND
        val locked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
        if (answer.needsUnlock && locked) return RemoteStatus.LOCKED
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
        change(id) { it.copy(unread = 0) }
        tell(context, id, new = false)
        return RemoteStatus.DONE
    }

    fun reacted(context: Context, id: String, line: String, reaction: Reaction) {
        change(id) { chat ->
            chat.copy(lines = chat.lines.map { if (it.id == line) it.copy(reaction = reaction) else it })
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

    private fun change(id: String, action: (Chat) -> Chat) = synchronized(book) {
        book[id]?.let { it.chat = action(it.chat) }
        Unit
    }

    private fun isMessage(sbn: StatusBarNotification): Boolean =
        !sbn.isOngoing && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            sbn.notification.category !in notMessages

    private fun read(context: Context, sbn: StatusBarNotification, alerts: Boolean) {
        val notification = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val key = keyOf(sbn, style)
        val (id, before) = synchronized(book) {
            val known = book.filterValues { it.packageName == sbn.packageName }
                .mapNotNull { (id, known) -> known.key?.let { id to it.copy(lines = known.chat.lines.mapTo(mutableSetOf()) { it.id }) } }
            val id = ChatKeys.find(key, known.toMap()) ?: newId(sbn, key)
            id to book[id]
        }
        val known = before?.pictures.orEmpty().toMap()
        val told = if (style != null) {
            conversation(context, notification, style, known)
        } else {
            plain(context, sbn, before?.chat?.lines?.lastOrNull(), known)
        }
        val shown = before?.chat?.lines.orEmpty()
        val old = ScreenMessages.settled(shown, before?.seen.orEmpty(), told.lines)
        val lines = Chats.merged(old, told.lines)
        if (lines.isEmpty()) return
        val new = Chats.countNew(old, told.lines)
        val actions = actionsOf(notification)
        synchronized(book) {
            val entry = book.getOrPut(id) {
                Known(sbn.packageName, Chat(id, appName(context, sbn.packageName), "", 0, false, false, emptyList()))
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
            entry.pictures += told.pictures
            entry.pictures.keys.retainAll(lines.filter { it.hasPicture }.map { it.id }.takeLast(MAX_PICTURES).toSet())
            entry.chat = entry.chat.copy(
                title = told.title.ifEmpty { entry.chat.title }.ifEmpty { entry.chat.app },
                unread = entry.chat.unread + new,
                canReply = entry.answer != null,
                canReact = sbn.packageName == ChatScreen.MESSENGER,
                canMarkRead = entry.markRead != null,
                lines = lines.map { it.copy(hasPicture = it.id in entry.pictures) },
            )
            keepLatest()
        }
        if (new > 0 || lines != shown) tell(context, id, new = alerts && new > 0)
    }

    private fun keyOf(sbn: StatusBarNotification, style: NotificationCompat.MessagingStyle?): ChatKey {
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
            lines = style?.messages.orEmpty().mapNotNullTo(mutableSetOf()) { message ->
                Chats.lineOf(message.timestamp, style?.let { senderOf(message, it) }, message.text?.toString(), hasPicture = false)?.id
            },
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
        val sender = title.ifEmpty { appName(context, sbn.packageName) }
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

    fun appName(context: Context, packageName: String): String {
        val name = try {
            context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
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
