package com.scrcpy.remote.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** The conversations the phone told about, by their ids. In memory only, as on the phone. */
internal object ChatBook {
    private val _chats = MutableStateFlow<Map<String, Chat>>(emptyMap())
    val chats: StateFlow<Map<String, Chat>> = _chats.asStateFlow()

    /** The conversation on the watch's screen, whose new messages need no notification. */
    @Volatile
    var shown: String? = null

    /** The last message of each conversation that was read here, which the phone may not have heard of yet. */
    private val readTo = ConcurrentHashMap<String, String>()

    fun isRead(chat: Chat): Boolean = chat.unread == 0 || chat.lines.lastOrNull()?.let { readTo[chat.id] == it.id } == true

    private fun asRead(chat: Chat): Chat = if (isRead(chat)) chat.copy(unread = 0) else chat

    /** The conversation as it is known from now on. */
    fun save(chat: Chat): Chat {
        val known = asRead(chat)
        if (chat.lines.isNotEmpty()) {
            val twins = _chats.value.values.filter { isTwin(it, chat) }.map { it.id }.toSet()
            gone += twins
            gone -= chat.id
            _chats.update { it - twins + (chat.id to known) }
        }
        return known
    }

    /** Those that turned out to be another one, under the id the phone gave it before it was started again. */
    @Volatile
    var gone: Set<String> = emptySet()
        private set

    private fun isTwin(one: Chat, other: Chat): Boolean = one.id != other.id && one.id != shown && one.app == other.app &&
        one.title == other.title && one.lines.any { line -> other.lines.any { it.id == line.id } }

    /** A list only has the start of the last message of each: what is known of the others stays. */
    fun saveList(list: List<Chat>) = _chats.update { known ->
        list.associate { chat ->
            chat.id to asRead(chat).copy(lines = Chats.merged(known[chat.id]?.lines.orEmpty(), chat.lines))
        }
    }

    fun markRead(id: String) {
        val chat = _chats.value[id] ?: return
        chat.lines.lastOrNull()?.let { readTo[id] = it.id }
        _chats.update { known -> known[id]?.let { known + (id to it.copy(unread = 0)) } ?: known }
    }

    fun reacted(id: String, line: String, reaction: Reaction) = _chats.update { known ->
        val chat = known[id] ?: return@update known
        known + (id to chat.copy(lines = chat.lines.map { if (it.id == line) it.copy(reaction = reaction) else it }))
    }
}

/**
 * Has the face and the tile say how many messages wait to be read, as soon as it changes. [isAll]:
 * the phone has just told of all its conversations, and those it did not name are gone.
 */
internal fun tellUnread(context: Context, isAll: Boolean = false) {
    val counts = ChatBook.gone.associateWith { 0 } + ChatBook.chats.value.mapValues { it.value.unread }
    val changed = UnreadStore(context).save(counts, isAll, quiet = MutedChats(context).all().keys)
    if (changed) RemoteComplicationService.refresh(context)
    RemoteTileService.onMessages(context)
}

/** The watch's own notifications for messages, in place of those the phone would have sent it. */
internal object ChatNotifier {
    private const val NOTIFICATION_ID = 201
    private const val MAX_LINES = 5
    private const val MAX_PICTURE_PX = 512
    const val KEY_ANSWER = "answer"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The last one that came, by the id of its message. In memory only, as the messages are. */
    @Volatile
    private var picture: Pair<String, Bitmap>? = null

    /** [new]: a message has just come. Otherwise a notification is only kept up to date, or taken away. */
    fun update(context: Context, chat: Chat, new: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val shown = manager.activeNotifications.any { it.tag == chat.id }
        when {
            chat.unread == 0 || ChatBook.shown == chat.id -> cancel(context, chat.id)
            chat.id in MutedChats(context).all() -> Unit
            new || shown -> {
                val choices = WatchSettings(context).load()
                manager.notify(chat.id, NOTIFICATION_ID, notificationOf(context, chat, choices, alerts = new))
                if (new && choices.loadsPictures) addPicture(context, chat)
            }
        }
    }

    /** The message is told at once, and its picture is added as soon as the phone has sent it. */
    private fun addPicture(context: Context, chat: Chat) {
        val line = chat.lines.last().takeIf { it.hasPicture } ?: return
        val app = context.applicationContext
        scope.launch {
            val outcome = WearRemoteClient.send(app, RemoteCommand.ChatPicture(chat.id, line.id))
            val icon = (outcome as? RemoteOutcome.Answered)?.reply?.icon ?: return@launch
            picture = line.id to (decode(icon) ?: return@launch)
            // It may have been read or followed by another one in the meantime.
            ChatBook.chats.value[chat.id]?.let { update(app, it, new = false) }
        }
    }

    private fun decode(icon: String): Bitmap? {
        val data = try {
            Base64.decode(icon, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        if (size.outWidth !in 1..MAX_PICTURE_PX || size.outHeight !in 1..MAX_PICTURE_PX) return null
        return BitmapFactory.decodeByteArray(data, 0, data.size)
    }

    fun cancel(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id, NOTIFICATION_ID)
    }

    /** [text] is not lost: a tap brings it back, ready to be sent again. */
    fun tellNotSent(context: Context, chat: Chat, text: String) {
        val open = activity(context, chat.id, "again") { putExtra(WearMainActivity.EXTRA_CHAT_TEXT, text) }
        val notification = builder(context, chat, WatchSettings(context).load().alertsOf(chat.app).buzz)
            .setContentTitle(chat.title)
            .setContentText(context.getString(R.string.remote_chat_unsent, text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.remote_chat_unsent, text)))
            .setContentIntent(open)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(chat.id, NOTIFICATION_ID, notification)
    }

    private fun notificationOf(context: Context, chat: Chat, choices: WatchChoices, alerts: Boolean): Notification {
        val wanted = choices.alertsOf(chat.app)
        val last = chat.lines.last()
        val builder = builder(context, chat, wanted.buzz)
            .setWhen(last.atMs)
            .setSilent(!alerts)
            .setContentIntent(activity(context, chat.id, "open"))
            .setDeleteIntent(broadcast(context, ChatActionReceiver.ACTION_SEEN, chat.id))
        val seen = picture?.takeIf { it.first == last.id }?.second
        if (seen == null) builder.setStyle(conversation(context, chat)) else showPicture(context, builder, chat, seen)
        for (button in ChatButton.entries) {
            if (button in wanted.buttons) actionOf(context, chat, choices, button)?.let { builder.addAction(it) }
        }
        return builder.build()
    }

    private fun showPicture(context: Context, builder: NotificationCompat.Builder, chat: Chat, picture: Bitmap) {
        val last = chat.lines.last()
        val text = last.text.ifEmpty { context.getString(R.string.remote_chat_picture) }
        val said = if (isGroup(chat)) context.getString(R.string.remote_chat_from, last.sender, text) else text
        builder.setContentTitle(chat.title).setContentText(said)
            .setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).setSummaryText(said))
    }

    private fun conversation(context: Context, chat: Chat): NotificationCompat.MessagingStyle {
        val me = Person.Builder().setName(context.getString(R.string.remote_chat_me)).build()
        val style = NotificationCompat.MessagingStyle(me)
        chat.lines.takeLast(MAX_LINES).forEach { line ->
            val sender = line.sender.ifEmpty { null }?.let { Person.Builder().setName(it).build() }
            style.addMessage(line.text.ifEmpty { context.getString(R.string.remote_chat_picture) }, line.atMs, sender)
        }
        if (isGroup(chat)) style.setConversationTitle(chat.title).setGroupConversation(true)
        return style
    }

    /** Null when the app the conversation comes from does not allow it. */
    private fun actionOf(context: Context, chat: Chat, choices: WatchChoices, button: ChatButton): NotificationCompat.Action? {
        val last = chat.lines.last()
        val name = context.getString(button.label)
        return when (button) {
            ChatButton.REACT -> if (chat.canReact && last.text.isNotEmpty() && last.sender.isNotEmpty()) {
                val react = activity(context, chat.id, "react") { putExtra(WearMainActivity.EXTRA_REACT, last.id) }
                NotificationCompat.Action.Builder(R.drawable.ic_face_react, name, react).build()
            } else {
                null
            }
            ChatButton.REPLY -> if (chat.canReply) replyAction(context, chat, choices, name) else null
            ChatButton.READ -> if (chat.canMarkRead) {
                NotificationCompat.Action.Builder(
                    R.drawable.ic_face_read, name, broadcast(context, ChatActionReceiver.ACTION_READ, chat.id),
                ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).build()
            } else {
                null
            }
            ChatButton.MUTE -> NotificationCompat.Action.Builder(
                R.drawable.ic_face_mute, name, broadcast(context, ChatActionReceiver.ACTION_MUTE, chat.id),
            ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MUTE).build()
        }
    }

    private fun replyAction(context: Context, chat: Chat, choices: WatchChoices, name: String): NotificationCompat.Action {
        val input = RemoteInput.Builder(KEY_ANSWER)
            .setLabel(name)
            .setChoices(choices.answers(context).toTypedArray())
            .build()
        // Android writes the answer in this intent, which names its receiver and can go nowhere else.
        val reply = PendingIntent.getBroadcast(
            context,
            0,
            toReceiver(context, ChatActionReceiver.ACTION_REPLY, chat.id),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_face_reply, name, reply)
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()
    }

    private fun channelOf(context: Context, buzz: Buzz): NotificationChannel {
        val messages = context.getString(R.string.remote_messages)
        val label = context.getString(buzz.label)
        val name = if (buzz == Buzz.NORMAL) messages else context.getString(R.string.remote_buzz_channel, messages, label)
        return NotificationChannel(buzz.channel, name, NotificationManager.IMPORTANCE_HIGH).apply {
            val pattern = buzz.pattern ?: return@apply
            enableVibration(pattern.isNotEmpty())
            if (pattern.isEmpty()) setSound(null, null) else vibrationPattern = pattern.toLongArray()
        }
    }

    private fun builder(context: Context, chat: Chat, buzz: Buzz): NotificationCompat.Builder {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channelOf(context, buzz))
        return NotificationCompat.Builder(context, buzz.channel)
            .setSmallIcon(R.drawable.ic_face_chat)
            .setSubText(chat.app)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setLocalOnly(true)
    }

    // Two intents that only differ by their extras are one and the same to Android, hence the identifier.
    private fun activity(context: Context, id: String, use: String, extras: Intent.() -> Unit = {}): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, WearMainActivity::class.java)
                .setIdentifier("$id $use")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(WearMainActivity.EXTRA_CHAT, id)
                .apply(extras),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun broadcast(context: Context, action: String, id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        toReceiver(context, action, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun toReceiver(context: Context, action: String, id: String): Intent =
        Intent(context, ChatActionReceiver::class.java).setAction(action).setIdentifier(id)
            .putExtra(ChatActionReceiver.EXTRA_CHAT, id)
}

/** Whether the name of who speaks says more than the title of the conversation. */
internal fun isGroup(chat: Chat): Boolean = chat.lines.any { it.sender.isNotEmpty() && it.sender != chat.title }

/** Whether a conversation read here may be opened on the phone too: the messages and the snaps of Snapchat go away once seen. */
internal fun opensByItself(chat: Chat): Boolean = chat.app != "Snapchat"

/** The answer given in a notification, its other buttons, and the notifications swiped away. */
class ChatActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_CHAT)?.takeIf(Chats::isValidId) ?: return
        val answer = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ChatNotifier.KEY_ANSWER)
            ?.toString()?.let(WatchRemoteProtocol::cleanPrompt)
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when {
                    // Only the button asks the app to tell the others.
                    intent.action == ACTION_SEEN || intent.action == ACTION_READ -> {
                        ChatNotifier.cancel(app, id)
                        ChatBook.markRead(id)
                        tellUnread(app)
                        ask(app, RemoteCommand.ChatSeen(id, read = intent.action == ACTION_READ))
                    }
                    intent.action == ACTION_MUTE -> {
                        MutedChats(app).mute(id)
                        ChatNotifier.cancel(app, id)
                    }
                    answer != null -> reply(app, id, answer)
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** Android ends a receiver that takes much longer. */
    private suspend fun ask(context: Context, command: RemoteCommand): RemoteStatus? =
        (withTimeoutOrNull(MAX_MS) { WearRemoteClient.send(context, command) } as? RemoteOutcome.Answered)?.reply?.status

    private suspend fun reply(context: Context, id: String, text: String) {
        val sent = ask(context, RemoteCommand.ReplyToChat(id, text)) == RemoteStatus.DONE
        // This process may have been started for the answer only, and then knows nothing of the conversation.
        val chat = ChatBook.chats.value[id]
            ?: Chat(id, "", context.getString(R.string.remote_messages), 1, canReply = true, canReact = false, lines = emptyList())
        if (sent) {
            ChatNotifier.cancel(context, id)
            ChatBook.markRead(id)
            tellUnread(context)
        } else {
            ChatNotifier.tellNotSent(context, chat, text)
        }
    }

    internal companion object {
        const val ACTION_REPLY = "com.scrcpy.remote.wear.REPLY"
        const val ACTION_SEEN = "com.scrcpy.remote.wear.SEEN"
        const val ACTION_READ = "com.scrcpy.remote.wear.READ"
        const val ACTION_MUTE = "com.scrcpy.remote.wear.MUTE"
        const val EXTRA_CHAT = "chat"
        private const val MAX_MS = 9_000L
    }
}
