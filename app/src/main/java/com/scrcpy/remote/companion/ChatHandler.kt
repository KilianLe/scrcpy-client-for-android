package com.scrcpy.remote.companion

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Answers what the watch asks about conversations, and about the page of the app in front. */
internal object ChatHandler {
    /** The user may touch the screen, or the watch ask again, while a reaction is being put. */
    private val screen = Mutex()

    /** Null for a command that is not about any of that. */
    suspend fun handle(context: Context, request: RemoteRequest): RemoteReply? {
        val id = request.requestId
        return when (val command = request.command) {
            RemoteCommand.ListChats -> {
                MessageAccessService.keepGoing(context)
                if (!MessageBook.isReadable(context)) return RemoteReply(id, RemoteStatus.NO_MESSAGE_ACCESS)
                MessageBook.refresh(context)
                RemoteReply(id, RemoteStatus.CHATS, chats = MessageBook.chats())
            }
            is RemoteCommand.GetChat -> {
                MessageBook.refresh(context, command.id)
                MessageBook.chat(command.id)?.let { RemoteReply(id, RemoteStatus.CHAT, chat = it) }
                    ?: RemoteReply(id, RemoteStatus.NOT_FOUND)
            }
            is RemoteCommand.ChatPicture ->
                MessageBook.picture(command.id, command.line)?.let { RemoteReply(id, RemoteStatus.ICON, icon = it) }
                    ?: RemoteReply(id, RemoteStatus.NOT_FOUND)
            is RemoteCommand.ReplyToChat -> RemoteReply(id, reply(context, request, command))
            is RemoteCommand.OpenChat -> {
                // Null: its notification leads to it.
                val (app, title) = MessageBook.onlySeen(command.id) ?: return null
                RemoteReply(id, screen.withLock { acting { ChatFinder.reach(context, request, app, title) } })
            }
            is RemoteCommand.ChatSeen -> RemoteReply(id, MessageBook.seen(context, command.id, command.read))
            is RemoteCommand.React -> {
                val status = if (command.later) wait(context, request, command) else react(context, request, command)
                RemoteReply(id, status)
            }
            RemoteCommand.ReadPage -> PhonePage.read(context, id)
            is RemoteCommand.ScrollPage -> acting { PhonePage.scroll(context, id, command.down) }
            is RemoteCommand.PressOnPage -> acting { PhonePage.press(context, id, command.row) }
            is RemoteCommand.PagePicture -> PhonePage.picture(context, id, command.row)
            is RemoteCommand.WriteOnPage -> acting { PhonePage.write(context, id, command.text) }
            // Not in the middle of a reaction that is being put.
            RemoteCommand.ClosePage -> screen.withLock { PhonePage.close(context, id) }
            RemoteCommand.ReportPage -> PhonePage.report(context, id)
            RemoteCommand.ListChatApps -> {
                val apps = ChatFinder.apps(context)
                if (apps.isEmpty()) return RemoteReply(id, RemoteStatus.NO_MESSAGE_ACCESS)
                RemoteReply(id, RemoteStatus.SHORTCUTS, apps)
            }
            is RemoteCommand.FindChat -> screen.withLock { acting { ChatFinder.find(context, request, command) } }
            is RemoteCommand.OpenFound -> screen.withLock { acting { ChatFinder.open(context, id, command.row) } }
            is RemoteCommand.SendToFound -> screen.withLock { acting { RemoteReply(id, ChatFinder.send(context, command.text)) } }
            else -> null
        }
    }

    private suspend fun reply(context: Context, request: RemoteRequest, command: RemoteCommand.ReplyToChat): RemoteStatus {
        val seen = MessageBook.onlySeen(command.id)?.takeUnless { MessageBook.isInBeeper(context, command.id) }
        // Another app may take its time to answer.
        val (app, title) = seen ?: return withContext(Dispatchers.IO) { MessageBook.reply(context, command.id, command.text) }
        return screen.withLock {
            acting {
                val status = ChatFinder.reach(context, request, app, title)
                if (status != RemoteStatus.OPENED) return@acting status
                ChatFinder.send(context, command.text).also {
                    if (it == RemoteStatus.DONE) MessageBook.sent(context, command.id, command.text)
                }
            }
        }
    }

    private suspend fun react(context: Context, request: RemoteRequest, command: RemoteCommand.React): RemoteStatus {
        val chat = MessageBook.chat(command.id) ?: return RemoteStatus.NOT_FOUND
        val line = chat.lines.firstOrNull { it.id == command.line } ?: return RemoteStatus.NOT_FOUND
        if (!chat.canReact || line.text.isEmpty()) return RemoteStatus.NO_REACTION
        if (YouTubeAccessService.current == null) return RemoteStatus.NO_SCREEN_ACCESS
        // Said at once, without turning the screen on for nothing: the watch then offers to wait.
        if (context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) return RemoteStatus.LOCKED
        return screen.withLock {
            val status = acting {
                ChatScreen.react(line, chat.lines, command.reaction, MessageBook.buttonsOf(command.id)) {
                    MessageBook.onlySeen(command.id)?.let { (app, title) -> ChatFinder.reach(context, request, app, title) }
                        ?: WatchRemoteHandler.open(context, request.copy(command = RemoteCommand.OpenChat(command.id)))
                }
            }
            if (status == RemoteStatus.DONE) MessageBook.reacted(context, command.id, command.line, command.reaction)
            status
        }
    }

    private suspend fun <T> acting(action: suspend () -> T): T =
        YouTubeAccessService.current?.acting(action) ?: action()

    private class Waiting(val request: RemoteRequest, val command: RemoteCommand.React, val untilMs: Long)

    private const val MAX_WAITING = 5
    private const val WAIT_MS = 60 * 60_000L

    /** For the phone to have left its lock screen. */
    private const val UNLOCKING_MS = 700L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val waiting = ArrayDeque<Waiting>()
    private var unlocked: BroadcastReceiver? = null

    /** Puts the reaction as soon as the user unlocks the phone, within the hour. */
    private fun wait(context: Context, request: RemoteRequest, command: RemoteCommand.React): RemoteStatus {
        if (MessageBook.chat(command.id) == null) return RemoteStatus.NOT_FOUND
        synchronized(waiting) {
            // One reaction per message: the last one chosen.
            waiting.removeAll { it.command.id == command.id && it.command.line == command.line }
            while (waiting.size >= MAX_WAITING) waiting.removeFirst()
            waiting += Waiting(request, command, SystemClock.elapsedRealtime() + WAIT_MS)
            if (unlocked == null) unlocked = listen(context.applicationContext)
        }
        return RemoteStatus.WAITING
    }

    private fun listen(context: Context): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val now = SystemClock.elapsedRealtime()
                val due = synchronized(waiting) {
                    unlocked = null
                    waiting.filter { it.untilMs > now }.also { waiting.clear() }
                }
                context.unregisterReceiver(this)
                scope.launch {
                    delay(UNLOCKING_MS)
                    due.forEach { react(context, it.request, it.command) }
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return receiver
    }
}
