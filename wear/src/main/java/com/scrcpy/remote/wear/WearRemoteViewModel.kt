package com.scrcpy.remote.wear

import android.app.Application
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.wear.tiles.TileService
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.ChatSearch
import com.scrcpy.remote.watch.ClaudeList
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.Lyrics
import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.PhoneRelay
import com.scrcpy.remote.watch.PhoneSetting
import com.scrcpy.remote.watch.PictureNote
import com.scrcpy.remote.watch.QueueItem
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.RowPlace
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.Talk
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.Tickets
import com.scrcpy.remote.watch.VideoAction
import com.scrcpy.remote.watch.VideoPage
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import kotlin.math.abs

/** What the watch says about a command; [done] ones close by themselves. */
internal enum class RemoteMessage(@param:StringRes val text: Int, val done: Boolean = false) {
    OPENED(R.string.remote_opened, done = true),
    NEEDS_TAP(R.string.remote_needs_tap),
    NO_PERMISSION(R.string.remote_no_permission),
    LOCKED(R.string.remote_locked),
    NOT_FOUND(R.string.remote_not_found),
    FAILED(R.string.remote_failed),
    UNREACHABLE(R.string.remote_unreachable),
    NO_ANSWER(R.string.remote_no_answer),
    NO_DICTATION(R.string.remote_no_dictation),
    NO_MEDIA(R.string.remote_no_media),
    NO_MEDIA_ACCESS(R.string.remote_no_media_access),
    NO_RESULTS(R.string.remote_no_results),
    NO_QUEUE(R.string.remote_no_queue),
    NO_CHAPTERS(R.string.remote_no_chapters),
    DEBUGGING_OFF(R.string.remote_debugging_off),
    NO_WIFI(R.string.remote_no_wifi),
    DONE(R.string.remote_done, done = true),
    NO_BUTTON(R.string.remote_no_button),
    NO_MESSAGE_ACCESS(R.string.remote_no_message_access),
    CHAT_GONE(R.string.remote_chat_gone),
    NOT_SENT(R.string.remote_not_sent),
    NO_REACTION(R.string.remote_no_reaction),
    WAITING(R.string.remote_waiting),
    NO_SCREEN_ACCESS(R.string.remote_no_screen_access),
    NO_PAGE(R.string.remote_no_page),
    REPORTED(R.string.remote_reported),
    NO_SEARCH(R.string.remote_find_failed),
    MAYBE_NOT_SENT(R.string.remote_find_not_sent),
    ;

    companion object {
        fun of(outcome: RemoteOutcome): RemoteMessage = when (outcome) {
            RemoteOutcome.Unreachable -> UNREACHABLE
            RemoteOutcome.NoAnswer -> NO_ANSWER
            is RemoteOutcome.Answered -> when (outcome.reply.status) {
                RemoteStatus.OPENED -> OPENED
                RemoteStatus.NEEDS_TAP -> NEEDS_TAP
                RemoteStatus.NO_PERMISSION -> NO_PERMISSION
                RemoteStatus.LOCKED -> LOCKED
                RemoteStatus.NOT_FOUND -> NOT_FOUND
                RemoteStatus.NO_MEDIA, RemoteStatus.LAST_VIDEO -> NO_MEDIA
                RemoteStatus.NO_MEDIA_ACCESS -> NO_MEDIA_ACCESS
                RemoteStatus.NO_RESULTS -> NO_RESULTS
                RemoteStatus.NO_QUEUE -> NO_QUEUE
                RemoteStatus.NO_CHAPTERS -> NO_CHAPTERS
                RemoteStatus.DEBUGGING_OFF -> DEBUGGING_OFF
                RemoteStatus.NO_WIFI -> NO_WIFI
                RemoteStatus.DONE -> DONE
                RemoteStatus.NO_BUTTON -> NO_BUTTON
                RemoteStatus.NO_MESSAGE_ACCESS -> NO_MESSAGE_ACCESS
                RemoteStatus.NOT_SENT -> NOT_SENT
                RemoteStatus.NO_REACTION -> NO_REACTION
                RemoteStatus.WAITING -> WAITING
                RemoteStatus.NO_SCREEN_ACCESS -> NO_SCREEN_ACCESS
                RemoteStatus.NO_PAGE -> NO_PAGE
                RemoteStatus.INVALID, RemoteStatus.ERROR,
                RemoteStatus.SHORTCUTS, RemoteStatus.ICON, RemoteStatus.MEDIA, RemoteStatus.RESULTS,
                RemoteStatus.LYRICS, RemoteStatus.LYRICS_LOADING, RemoteStatus.NO_LYRICS,
                RemoteStatus.QUEUE, RemoteStatus.SCREEN, RemoteStatus.CHAPTERS, RemoteStatus.LINK,
                RemoteStatus.TICKETS, RemoteStatus.RELAY, RemoteStatus.CHATS, RemoteStatus.CHAT, RemoteStatus.PAGE,
                RemoteStatus.WAY, RemoteStatus.SETTINGS,
                -> FAILED
            }
        }
    }
}

internal sealed interface RemoteUiState {
    data object Home : RemoteUiState

    /** What has no place around the time. */
    data object More : RemoteUiState

    /** Null is for the list of the sections. */
    data class Settings(val section: SettingsSection? = null) : RemoteUiState

    /** For the notifications of one app. */
    data class AppSettings(val app: String) : RemoteUiState

    /** The user's own answers, ready to send. */
    data object Answers : RemoteUiState

    /** An app's page: its controls while it plays, or else what it can do. Null is for whatever plays. */
    data class App(val shortcut: RemoteShortcut?) : RemoteUiState

    /** Text dictated for no app in particular, read back so that one can be chosen. */
    data class Confirm(val query: String) : RemoteUiState
    data object Sending : RemoteUiState

    /** [loading]: more of them are on their way. [page] stays the same while they are added. */
    data class Results(
        val title: String,
        val items: List<ResultItem>,
        val artistPage: Boolean,
        val loading: Boolean = false,
        /** What was searched, when the phone can show the search itself. */
        val phoneSearch: String? = null,
        /** For the videos read from one of YouTube's pages. */
        val videoPage: VideoPage? = null,
        val page: Any = Any(),
    ) : RemoteUiState

    data object Moods : RemoteUiState
    data class Queue(val shortcut: RemoteShortcut?, val items: List<QueueItem>) : RemoteUiState

    /** [current]: the one that was playing when the list was asked for, or -1. */
    data class Chapters(val items: List<LyricLine>, val current: Int) : RemoteUiState

    /** What the player of YouTube has no room for. */
    data object VideoOptions : RemoteUiState

    data object Claude : RemoteUiState

    /** Read back before it goes to Claude. */
    data class AskClaude(val prompt: String) : RemoteUiState
    data object TicketList : RemoteUiState
    data class TicketShown(val ticket: Ticket) : RemoteUiState

    data object ChatList : RemoteUiState
    data class ChatShown(val id: String) : RemoteUiState

    /** The reactions to choose from for [line]. */
    data class React(val id: String, val line: ChatLine) : RemoteUiState

    /** The phone is locked: the reaction can wait, or be sent as a message. */
    data class LockedReaction(val id: String, val line: ChatLine, val reaction: Reaction) : RemoteUiState
    data class ChatReply(val id: String) : RemoteUiState

    /** Read back before it is sent. */
    data class ChatConfirm(val id: String, val text: String) : RemoteUiState
    data class ChatPicture(val picture: ImageBitmap) : RemoteUiState

    /** What a conversation has no room for. */
    data class ChatOptions(val id: String) : RemoteUiState

    /** Where to look for somebody to write to. [app] is null until it is chosen. */
    data class FindChat(val apps: List<RemoteShortcut>, val app: RemoteShortcut? = null) : RemoteUiState

    /** Those called [query]: the conversations that are here already, and what the app itself has found. */
    data class FoundChats(
        val app: RemoteShortcut,
        val query: String,
        val known: List<Chat> = emptyList(),
        /** Null when it was not asked to look. */
        val rows: List<PageRow>? = null,
        /** The phone shows something else since. */
        val isLeft: Boolean = false,
    ) : RemoteUiState

    data class FoundReply(val to: FoundChat) : RemoteUiState

    /** Read back before it is sent. */
    data class FoundConfirm(val to: FoundChat, val text: String) : RemoteUiState

    /** What an app shows on the phone, as texts and buttons. */
    data class PhoneText(
        /** Opens it again, once the phone shows something else. */
        val from: RemoteCommand,
        val rows: List<PageRow> = emptyList(),
        /** A command is on its way. */
        val busy: Boolean = false,
        /** Why the page is not followed any more. */
        val problem: RemoteMessage? = null,
        /** What could not be written on the phone. */
        val unwritten: String? = null,
        /** Changes when another part of the page, or another page, is shown. */
        val turn: Int = 0,
        /** What was read of it so far, when it is a conversation. */
        val talk: Talk = Talk(),
        /** The user wants to see everything, as it is on the phone. */
        val asList: Boolean = false,
        /** The user wants all of Claude's sessions, and not only the latest ones. */
        val allSessions: Boolean = false,
        /** The phone shows something else since: it has to be opened again. */
        val isLeft: Boolean = false,
        /** Whose conversation it is, when it was searched for. */
        val found: FoundChat? = null,
    ) : RemoteUiState {
        private val isLaidOut = !asList && from is RemoteCommand.OpenClaude

        /** Claude's sessions, when the page is their list. */
        val sessions: List<PageRow> = if (isLaidOut) ClaudeList.conversationsIn(rows).takeIf { it.size > 1 }.orEmpty() else emptyList()
        val latestSessions: List<PageRow> = if (sessions.isEmpty() || allSessions) sessions else PhonePages.latestIn(rows)
        val isTalk: Boolean = isLaidOut && sessions.isEmpty() && talk.rows.isNotEmpty() && PhonePages.isConversation(rows)
    }

    /** [phoneSearch]: what was searched, when the phone can show the search itself. */
    data class Result(val message: RemoteMessage, val phoneSearch: String? = null) : RemoteUiState
}

/** A conversation that was searched for, which only the phone's screen knows. */
internal data class FoundChat(val app: String, val name: String)

/** The whole of a conversation, as its app shows it on the phone. */
internal data class WholeChat(
    val id: String,
    val talk: Talk = Talk(),
    /** The messages that were not read yet when it was opened, as the notifications told them. */
    val news: List<ChatLine> = emptyList(),
    /** The number of the row to open it on; null is for the last one. */
    val startAt: Int? = null,
    /** What was seen of its pictures, by the numbers of their rows. */
    val pictures: Map<Int, WholePicture> = emptyMap(),
    /** Those the phone could not show, until the user asks for them again. */
    val missed: Set<Int> = emptySet(),
    /** Those the user has asked for, or null when all of them come by themselves. */
    val wanted: Set<Int>? = null,
    /** The number of the row that is being pressed on the phone. */
    val pressed: Int? = null,
    val isLoading: Boolean = true,
    /** Why it is not followed any more. */
    val problem: RemoteMessage? = null,
    /** When the phone last showed it. */
    val readAtMs: Long = 0L,
)

/** [height]: how much of it the phone's screen showed. */
internal class WholePicture(val height: Int, val picture: ImageBitmap)

/** A row of a search with its picture ready to draw. */
internal class ResultItem(val result: RemoteResult, val picture: ImageBitmap?)

/** Whether a video of a list has been kept for later. */
internal enum class Keeping { UNDER_WAY, KEPT, FAILED }

internal sealed interface MediaView {
    data object Loading : MediaView

    /** [receivedAt] is on the clock of [SystemClock.elapsedRealtime]. */
    data class Playing(val media: MediaState, val receivedAt: Long) : MediaView

    /** [last] is the video that YouTube was left on, if there is one. */
    data class Unavailable(val message: RemoteMessage, val last: MediaState? = null) : MediaView
}

internal class WearRemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val store = WearRemoteStore(application)
    private val ticketStore = TicketStore(application)
    private val promptStore = PromptStore(application)
    private val settings = WatchSettings(application)

    private val _choices = MutableStateFlow(settings.load())
    val choices: StateFlow<WatchChoices> = _choices.asStateFlow()

    private val mutedChats = MutedChats(application)
    private val _muted = MutableStateFlow(mutedChats.all())

    /** Until when each of these conversations comes without a notification. */
    val muted: StateFlow<Map<String, Long>> = _muted.asStateFlow()

    private val _phoneChoices = MutableStateFlow(PhoneChoices())
    val phoneChoices: StateFlow<PhoneChoices> = _phoneChoices.asStateFlow()

    private val _state = MutableStateFlow<RemoteUiState>(RemoteUiState.Home)
    val state: StateFlow<RemoteUiState> = _state.asStateFlow()

    private val _shortcuts = MutableStateFlow(store.shortcuts())
    val shortcuts: StateFlow<List<RemoteShortcut>> = _shortcuts.asStateFlow()

    private val _icons = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val icons: StateFlow<Map<String, ImageBitmap>> = _icons.asStateFlow()

    private val _media = MutableStateFlow<MediaView>(MediaView.Loading)
    val media: StateFlow<MediaView> = _media.asStateFlow()

    /** What YouTube was left on, as the phone last said. */
    private var lastVideo: MediaState? = null

    private val _lyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val lyrics: StateFlow<List<LyricLine>> = _lyrics.asStateFlow()

    /** As the settings say each time the player is opened from the home page, then as the user wants. */
    private val _lyricsOn = MutableStateFlow(_choices.value.lyricsFirst)
    val lyricsOn: StateFlow<Boolean> = _lyricsOn.asStateFlow()

    /** Today's and the next ones. */
    private val _tickets = MutableStateFlow<List<Ticket>>(emptyList())
    val tickets: StateFlow<List<Ticket>> = _tickets.asStateFlow()

    private val _prompts = MutableStateFlow(promptStore.load())
    val prompts: StateFlow<List<String>> = _prompts.asStateFlow()

    val chats: StateFlow<Map<String, Chat>> = ChatBook.chats

    private val _hasMessages = MutableStateFlow(store.hasMessages)
    val hasMessages: StateFlow<Boolean> = _hasMessages.asStateFlow()

    /** By the ids of the messages they came with. */
    private val _chatPictures = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val chatPictures: StateFlow<Map<String, ImageBitmap>> = _chatPictures.asStateFlow()

    private val _openedHere = MutableStateFlow<String?>(null)

    /** A conversation that is read without the phone's screen, and that the user wants from there all the same. */
    val openedHere: StateFlow<String?> = _openedHere.asStateFlow()

    private val _whole = MutableStateFlow<WholeChat?>(null)

    /** The last conversation that was opened. Like the others, it is only kept in memory. */
    val whole: StateFlow<WholeChat?> = _whole.asStateFlow()

    /** By the ids of the videos. */
    private val _keeping = MutableStateFlow<Map<String, Keeping>>(emptyMap())
    val keeping: StateFlow<Map<String, Keeping>> = _keeping.asStateFlow()

    private val _crash = MutableStateFlow(LastCrash.take(application))

    /** Why the app closed by itself last time, until the user has seen it. */
    val crash: StateFlow<String?> = _crash.asStateFlow()

    /** The pages to come back to, the latest last. */
    private val pages = ArrayDeque<RemoteUiState>()

    private var visible = false
    private var refreshJob: Job? = null
    private var sendJob: Job? = null
    private var mediaJob: Job? = null
    private var chatJob: Job? = null
    private var pageJob: Job? = null
    private var wholeJob: Job? = null

    /** The last conversations that were read, for when the phone is locked. In memory only, as [whole] is. */
    private val keptWholes = LinkedHashMap<String, WholeChat>()
    private var closeJob: Job? = null

    /** The conversation was opened on the phone, which may still show it. */
    private var wholeOpen = false

    /** What the user wants to see next of it: true for older messages, and false for the latest ones. */
    private var wholeAsked: Boolean? = null
    private val wholeWakeUp = Channel<Unit>(Channel.CONFLATED)

    /** A row to press on the phone, once it shows it. [opens]: something else than the conversation comes next. */
    private class WholePress(val row: Int, val turn: Int, val opens: Boolean)
    private var wholePress: WholePress? = null

    /** How many times each picture was asked for. */
    private val pictureTries = mutableMapOf<Int, Int>()

    /** How many times the phone was scrolled towards each of them. */
    private val pictureSteps = mutableMapOf<Int, Int>()

    /** The row in the middle of the conversation on the watch, or null at its end. */
    private var readingAt: Int? = null

    private val pending = ArrayDeque<RemoteCommand>()
    private var pendingVolume = 0

    /** Until then, an app that was just opened may not have started to play. */
    private var openingUntil = 0L
    private var lyricsSong: Pair<String, String>? = null
    private var lyricsPending = false
    private val mediaWakeUp = Channel<Unit>(Channel.CONFLATED)

    /** What this page could not show by itself, and the phone's screen can. */
    val screenRequests = Channel<MirrorView>(Channel.CONFLATED)

    /** The Wi-Fi settings of the watch are wanted. */
    val wifiRequests = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch { loadIcons() }
    }

    fun onCrashSeen() {
        _crash.value = null
    }

    fun onVisible() {
        visible = true
        viewModelScope.launch { loadTickets() }
        refreshShortcuts()
        if (followsMedia(_state.value)) followMedia()
        // Back from dictating, the conversation that was searched for is still wanted.
        if (isAboutFound(_state.value)) closeJob?.cancel()
        if (_state.value is RemoteUiState.PhoneText) followPage()
        (_state.value as? RemoteUiState.ChatShown)?.let { showChat(it.id) }
    }

    /** Playback is not followed while the app is off screen. */
    fun onHidden() {
        visible = false
        leaveMedia()
        leaveChat()
        // Also the time to dictate, on a page of the watch itself.
        closeWhole(if (isAboutFound(_state.value)) FOUND_CLOSE_MS else HIDDEN_CLOSE_MS)
    }

    /** The last known list and icons stay on screen when the phone does not answer. */
    private fun refreshShortcuts() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            refreshTickets()
            refreshChats()
            val shortcutsBefore = store.shortcuts()
            val iconsBefore = store.iconsVersion()
            val reply = ask(RemoteCommand.ListShortcuts) ?: return@launch
            if (reply.status != RemoteStatus.SHORTCUTS) return@launch
            withContext(Dispatchers.IO) { store.saveShortcuts(reply) }
            _shortcuts.value = reply.shortcuts
            for (shortcut in reply.shortcuts) {
                if (!store.needsIcon(shortcut.id)) continue
                val icon = ask(RemoteCommand.ShortcutIcon(shortcut.id))?.icon ?: continue
                val saved = withContext(Dispatchers.IO) { store.saveIcon(shortcut.id, icon) }
                if (saved) loadIcons()
            }
            if (shortcutsBefore != reply.shortcuts || iconsBefore != store.iconsVersion()) {
                TileService.getUpdater(getApplication<Application>()).requestUpdate(RemoteTileService::class.java)
            }
        }
    }

    private suspend fun loadTickets() {
        _tickets.value = Tickets.toCome(withContext(Dispatchers.IO) { ticketStore.load() }, LocalDateTime.now())
    }

    /** The phone sends them when they change, but the watch may have been out of its reach. */
    private suspend fun refreshTickets() {
        val reply = ask(RemoteCommand.ListTickets)?.takeIf { it.status == RemoteStatus.TICKETS } ?: return
        withContext(Dispatchers.IO) { ticketStore.save(reply.tickets) }
        loadTickets()
    }

    private suspend fun ask(command: RemoteCommand): RemoteReply? =
        (WearRemoteClient.send(getApplication(), command) as? RemoteOutcome.Answered)?.reply

    private suspend fun loadIcons() {
        val ids = _shortcuts.value.map { it.id }
        _icons.value = withContext(Dispatchers.IO) {
            ids.mapNotNull { id ->
                val png = store.icon(id) ?: return@mapNotNull null
                BitmapFactory.decodeByteArray(png, 0, png.size)?.let { id to it.asImageBitmap() }
            }.toMap()
        }
    }

    /** The home page shows which app plays, and an app's page depends on whether it does. */
    private fun followsMedia(state: RemoteUiState) = state is RemoteUiState.Home || state is RemoteUiState.App

    private fun moveTo(state: RemoteUiState) {
        leaveMedia()
        leaveChat()
        if (state is RemoteUiState.Home) _lyricsOn.value = _choices.value.lyricsFirst
        if (state is RemoteUiState.App) {
            // What is known of another app would only flash by.
            val known = (_media.value as? MediaView.Playing)?.media?.shortcut
            if (known == null || (state.shortcut != null && known != state.shortcut.id)) _media.value = MediaView.Loading
        }
        _state.value = state
        if (visible && followsMedia(state)) followMedia()
        if (!isAboutChat(state)) closeWhole()
        if (state is RemoteUiState.PhoneText) {
            if (state.isLeft) reopenPage() else followPage()
        }
        if (state is RemoteUiState.ChatShown) showChat(state.id)
    }

    /** The pages a conversation leads to, where it stays open on the phone. */
    private fun isAboutChat(state: RemoteUiState): Boolean = when (state) {
        is RemoteUiState.ChatShown, is RemoteUiState.ChatOptions, is RemoteUiState.ChatPicture, is RemoteUiState.React,
        is RemoteUiState.LockedReaction, is RemoteUiState.ChatReply, is RemoteUiState.ChatConfirm,
        RemoteUiState.Sending, is RemoteUiState.Result,
        -> true
        else -> isAboutFound(state)
    }

    private fun isAboutFound(state: RemoteUiState): Boolean = when (state) {
        is RemoteUiState.FindChat, is RemoteUiState.FoundChats, is RemoteUiState.FoundReply, is RemoteUiState.FoundConfirm -> true
        is RemoteUiState.PhoneText -> state.found != null
        else -> false
    }

    /** Remembers the page being left, unless it is one that only passes by. */
    private fun keepPage() {
        when (val page = _state.value) {
            RemoteUiState.Home, RemoteUiState.Sending, is RemoteUiState.Result -> Unit
            is RemoteUiState.Results -> pages.addLast(page.copy(loading = false))
            else -> pages.addLast(page)
        }
    }

    fun goBack() {
        sendJob?.cancel()
        moveTo(pages.removeLastOrNull() ?: RemoteUiState.Home)
    }

    fun goHome() {
        pages.clear()
        goBack()
    }

    /** Text dictated on an app's page is for that app, and its results tell what was understood. */
    fun onDictated(text: String?) {
        val page = _state.value
        val isSessions = page is RemoteUiState.PhoneText && page.sessions.isNotEmpty()
        if (page is RemoteUiState.Claude || page is RemoteUiState.AskClaude || isSessions) {
            text?.let(WatchRemoteProtocol::cleanPrompt)?.let(::askClaude)
            return
        }
        val isMessage = page is RemoteUiState.ChatReply || page is RemoteUiState.ChatConfirm || isAboutFound(page)
        if (isMessage || page is RemoteUiState.PhoneText || page is RemoteUiState.Answers) {
            text?.let(WatchRemoteProtocol::cleanPrompt)?.let(::onWritten)
            return
        }
        val query = text?.let(WatchRemoteProtocol::cleanQuery) ?: return
        val search = when ((page as? RemoteUiState.App)?.shortcut?.kind) {
            ShortcutKind.YOUTUBE -> RemoteCommand.SearchYouTube(query)
            ShortcutKind.DEEZER -> RemoteCommand.SearchDeezer(query)
            ShortcutKind.WEB -> RemoteCommand.SearchWeb(query)
            else -> null
        }
        if (search != null) {
            send(search)
            return
        }
        // Dictating again replaces the text instead of adding a page.
        if (page !is RemoteUiState.Confirm) keepPage()
        moveTo(RemoteUiState.Confirm(query))
    }

    fun askClaude(prompt: String) {
        // Dictating again replaces the text instead of adding a page.
        if (_state.value !is RemoteUiState.AskClaude) keepPage()
        moveTo(RemoteUiState.AskClaude(prompt))
    }

    fun sendToClaude(page: ClaudePage, prompt: String) {
        _prompts.value = promptStore.add(prompt)
        send(RemoteCommand.AskClaude(page, prompt))
    }

    private suspend fun refreshChats() {
        val reply = ask(RemoteCommand.ListChats) ?: return
        if (reply.status != RemoteStatus.CHATS && reply.status != RemoteStatus.NO_MESSAGE_ACCESS) return
        ChatBook.saveList(reply.chats)
        store.hasMessages = reply.status == RemoteStatus.CHATS
        _hasMessages.value = reply.status == RemoteStatus.CHATS
        tellUnread(getApplication(), isAll = true)
        // Read here while the phone was out of reach.
        for (chat in reply.chats) if (chat.unread > 0 && ChatBook.isRead(chat)) ask(seenCommand(chat))
    }

    /** When only one conversation has something new, it is the one that is wanted: back leads to the others. */
    fun openChats() {
        keepPage()
        val unread = ChatBook.chats.value.values.filter { it.unread > 0 }
        if (unread.size == 1) {
            pages.addLast(RemoteUiState.ChatList)
            readingAt = null
            moveTo(RemoteUiState.ChatShown(unread.single().id))
        } else {
            moveTo(RemoteUiState.ChatList)
        }
        viewModelScope.launch { refreshChats() }
    }

    fun openChat(id: String) {
        keepPage()
        readingAt = null
        _openedHere.value = null
        moveTo(RemoteUiState.ChatShown(id))
    }

    /** From a notification: on the message [line] to react to, or with an answer to send again. */
    fun openChat(id: String, line: String?, text: String?) {
        pages.addLast(RemoteUiState.ChatList)
        readingAt = null
        _openedHere.value = null
        moveTo(RemoteUiState.ChatShown(id))
        val message = ChatBook.chats.value[id]?.lines?.firstOrNull { it.id == line }
        val answer = text?.let(WatchRemoteProtocol::cleanPrompt)
        if (message != null) chooseReaction(id, message) else if (answer != null) confirmReply(id, answer)
    }

    /** Called each time the page of a conversation comes back on the screen. */
    private fun showChat(id: String) {
        ChatBook.shown = id
        val known = ChatBook.chats.value[id]
        if (known != null) openWholeOf(known)
        ChatNotifier.cancel(getApplication(), id)
        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            val reply = ask(RemoteCommand.GetChat(id))
            val chat = reply?.chat
            if (chat != null) {
                ChatBook.save(chat)
                if (known == null) openWholeOf(chat)
                // The list only had the last message, and the count may be gone since the phone has opened it.
                val news = newsIn(chat, known?.unread ?: chat.unread)
                if (news.isNotEmpty()) showWhole(id) { if (it.talk.rows.isEmpty()) it.copy(news = news) else it }
            } else if (id !in ChatBook.chats.value) {
                // Nothing to show: both the phone and this app have been started again since.
                moveTo(RemoteUiState.Result(if (reply == null) RemoteMessage.NO_ANSWER else RemoteMessage.CHAT_GONE))
                return@launch
            }
            // Also those of the messages that come while it is read.
            ChatBook.chats.map { it[id]?.lines.orEmpty() }.distinctUntilChanged()
                .collect { if (_choices.value.loadsPictures) loadPictures(id, it) }
        }
    }

    private fun leaveChat() {
        chatJob?.cancel()
        pageJob?.cancel()
        wholeJob?.cancel()
        ChatBook.shown = null
    }

    private fun openWholeOf(chat: Chat) =
        if (_choices.value.opens(chat) || _openedHere.value == chat.id) followWhole(chat.id) else closeWhole()

    /** Shows what only the app on the phone has: the pictures, the polls and the voice messages. */
    fun openHere(id: String) {
        _openedHere.value = id
        followWhole(id)
    }

    /** For an app that is only opened when the user asks for it. */
    fun openOnPhone(id: String) {
        if (_state.value == RemoteUiState.Sending) return
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            moveTo(RemoteUiState.Result(chatMessage(WearRemoteClient.send(getApplication(), RemoteCommand.OpenChat(id)))))
        }
    }

    /** Opens the conversation on the phone, then reads it there every few seconds. */
    private fun followWhole(id: String) {
        closeJob?.cancel()
        wholeJob?.cancel()
        val shown = _whole.value
        if (shown != null && shown.talk.rows.isNotEmpty()) {
            keptWholes.remove(shown.id)
            keptWholes[shown.id] = shown
            if (keptWholes.size > MAX_KEPT_WHOLES) keptWholes.remove(keptWholes.keys.first())
        }
        val before = if (shown?.id == id) shown else keptWholes[id]
        val chat = ChatBook.chats.value[id]
        val news = chat?.let { newsIn(it, it.unread) }.orEmpty()
        val isKept = news.isEmpty() || readingAt != null
        val isLoadingAll = _choices.value.loadsPictures
        if (before != null && isKept) {
            _whole.value = before.copy(
                isLoading = true, problem = null, startAt = readingAt, pressed = null, missed = emptySet(),
                wanted = if (isLoadingAll) null else before.wanted.orEmpty(),
            )
        } else {
            _whole.value = WholeChat(id, news = news, wanted = if (isLoadingAll) null else emptySet())
        }
        if (shown?.id != id) wholeOpen = false
        wholePress = null
        wholeAsked = null
        forgetTries()
        wholeJob = viewModelScope.launch { followOnPhone(id) }
    }

    private fun newsIn(chat: Chat, unread: Int): List<ChatLine> = chat.lines.filter { it.sender.isNotEmpty() }.takeLast(unread)

    private suspend fun followOnPhone(id: String) {
        var openedAt = if (wholeOpen) SystemClock.elapsedRealtime() else null
        var openedHere = false
        var isFound = false
        var steps = 0
        // What is read before the first message to show has been found.
        var draft: Talk? = null
        var pulls = 0
        while (true) {
            if (openedAt == null) {
                val problem = openWhole(id)
                if (problem != null) {
                    showWhole(id) { now ->
                        // What was read of it before, with its pictures, is better than the notifications alone.
                        val kept = keptWholes[id]?.takeIf { now.talk.rows.isEmpty() }
                        val talk = kept?.talk
                        (kept?.copy(news = now.news, startAt = talk?.let { it.first + it.rows.size - 1 }, pressed = null) ?: now)
                            .copy(isLoading = false, problem = problem)
                    }
                    // It opens as soon as the user unlocks the phone, unless there is already something to read.
                    if (problem != RemoteMessage.LOCKED || _whole.value?.talk?.rows?.isNotEmpty() == true) return
                    delay(PAGE_REFRESH_MS)
                    continue
                }
                openedAt = SystemClock.elapsedRealtime()
                openedHere = true
            }
            val whole = _whole.value?.takeIf { it.id == id } ?: return
            val press = wholePress?.takeIf { it.turn == whole.talk.turn && steps < MAX_PRESS_STEPS }
            if (press == null) {
                steps = 0
                forgetPress(id)
            }
            val isDrafting = draft != null
            // Until then, where the phone is in the conversation is not known.
            val canMove = isFound && !isDrafting
            val wanted = if (canMove && press == null) wholeAsked.also { wholeAsked = null } else null
            val picture = if (canMove && press == null && wanted == null) pictureToReach(whole) else null
            if (picture != null && (pictureSteps.merge(picture, 1, Int::plus) ?: 0) >= MAX_PICTURE_STEPS) missPicture(id, picture)
            // What is to be pressed or seen has to be on the phone's screen first.
            val goal = if (canMove) press?.row ?: picture else null
            val older = when {
                isDrafting -> true
                goal == null -> wanted
                goal < whole.talk.shownFrom -> true
                goal >= whole.talk.shownTo -> false
                else -> null
            }
            val pressing = press?.takeIf { canMove && older == null }
            val command = when {
                pressing != null -> RemoteCommand.PressOnPage(whole.talk.rows[pressing.row - whole.talk.first].id)
                older == null -> RemoteCommand.ReadPage
                else -> RemoteCommand.ScrollPage(down = !older)
            }
            val outcome = WearRemoteClient.send(getApplication(), command)
            val reply = (outcome as? RemoteOutcome.Answered)?.reply
            if (pressing != null) forgetPress(id) else if (press != null && canMove) steps++
            val page = reply?.takeIf { it.status == RemoteStatus.PAGE }?.page
            if (pressing?.opens == true && page != null) {
                // What it leads to is read as any page of the phone.
                keepWhole()
                keepPage()
                moveTo(RemoteUiState.PhoneText(RemoteCommand.OpenChat(id)))
                return
            }
            val age = SystemClock.elapsedRealtime() - openedAt
            if (page != null && isWhole(id, page, age)) isFound = true
            val isPhoneThere = page != null || reply?.status == RemoteStatus.NO_PAGE
            when {
                page != null && isFound -> {
                    val talk = (draft ?: whole.talk).plus(page, above = older == true, below = older == false)
                    val isOpening = whole.talk.rows.isEmpty()
                    val start = if (isOpening) talk.firstUnread(whole.news) else whole.startAt
                    if (isOpening && start == null && whole.news.isNotEmpty() && talk.hasOlder && pulls < MAX_PULLS) {
                        pulls++
                        draft = talk
                        continue
                    }
                    draft = null
                    showPages(id, talk, start ?: talk.first.takeIf { isOpening && whole.news.isNotEmpty() })
                }
                // The row has changed since: it is only to be read again.
                pressing != null && reply?.status == RemoteStatus.NO_BUTTON -> Unit
                isPhoneThere && !openedHere -> {
                    // The phone has done something else since, such as putting a reaction.
                    openedAt = null
                    isFound = false
                    continue
                }
                isPhoneThere && age < PAGE_STARTING_MS -> Unit
                else -> {
                    wholeOpen = false
                    val problem = if (page != null) RemoteMessage.NO_PAGE else RemoteMessage.of(outcome)
                    showWhole(id) { it.copy(isLoading = false, problem = problem, pressed = null) }
                    return
                }
            }
            // What the user asks for goes before the next picture.
            if (isFound && (wholePress != null || wholeAsked != null || readPictures(id))) continue
            val pause = when {
                _whole.value?.isLoading == true -> PAGE_SOON_MS
                // The app may still be loading it.
                isFound && _whole.value?.let(::pictureShown) != null -> PICTURE_AGAIN_MS
                else -> PAGE_REFRESH_MS
            }
            withTimeoutOrNull(pause) { wholeWakeUp.receive() }
        }
    }

    private fun showPages(id: String, talk: Talk, startAt: Int?) = showWhole(id) {
        val isOther = talk.turn != it.talk.turn
        if (isOther) forgetTries()
        it.copy(
            talk = talk,
            // The numbers of the rows are not the same any more.
            startAt = startAt.takeIf { _ -> !isOther || it.talk.rows.isEmpty() },
            pictures = if (isOther) emptyMap() else it.pictures,
            missed = if (isOther) emptySet() else it.missed,
            wanted = if (isOther && it.wanted != null) emptySet() else it.wanted,
            isLoading = false,
            problem = null,
            readAtMs = System.currentTimeMillis(),
        )
    }

    /** Whether the row [number] is a picture that is still to be seen. */
    private fun isMissing(whole: WholeChat, number: Int): Boolean {
        val row = whole.talk.rows.getOrNull(number - whole.talk.first)?.takeIf { it.kind == PageRowKind.PICTURE } ?: return false
        if ((pictureTries[number] ?: 0) >= MAX_PICTURE_TRIES || whole.wanted?.contains(number) == false) return false
        val seen = whole.pictures[number] ?: return true
        // One that was cut by the edge of the screen is asked for again once there is more of it.
        return number in whole.talk.shownFrom until whole.talk.shownTo && heightOf(row) > seen.height
    }

    private fun heightOf(row: PageRow): Int = PictureNote.of(row.text)?.height ?: 0

    /** A picture around what the user reads, which the phone went past. */
    private fun pictureToReach(whole: WholeChat): Int? {
        val talk = whole.talk
        val middle = readingAt ?: (talk.first + talk.rows.size - 1)
        return (middle - PICTURES_AROUND..middle + PICTURES_AROUND)
            .filter { it !in talk.shownFrom until talk.shownTo && isMissing(whole, it) }
            .filter { (pictureSteps[it] ?: 0) < MAX_PICTURE_STEPS }
            .minByOrNull { abs(it - middle) }
    }

    /** The next picture to ask for among those the phone shows now: one that fails does not hold up the others. */
    private fun pictureShown(whole: WholeChat): Int? = (whole.talk.shownFrom until whole.talk.shownTo).reversed()
        .filter { isMissing(whole, it) }.minByOrNull { pictureTries[it] ?: 0 }

    /** All those the phone shows, one after the other, without reading its page again in between. True when any has come. */
    private suspend fun readPictures(id: String): Boolean {
        var count = 0
        while (count < MAX_PICTURES_IN_A_ROW && wholePress == null && wholeAsked == null && readPicture(id)) count++
        return count > 0
    }

    /** Asks for one of the pictures that the phone shows now, from the last one. True when it has come. */
    private suspend fun readPicture(id: String): Boolean {
        val whole = _whole.value?.takeIf { it.id == id } ?: return false
        val talk = whole.talk
        val number = pictureShown(whole) ?: return false
        val row = talk.rows[number - talk.first]
        val tries = pictureTries.merge(number, 1, Int::plus) ?: 0
        val icon = ask(RemoteCommand.PagePicture(row.id))?.icon
        val picture = withContext(Dispatchers.Default) { decodePicture(icon, MAX_CHAT_PICTURE_PX) }
        if (picture == null) {
            if (tries >= MAX_PICTURE_TRIES) missPicture(id, number)
            return false
        }
        showWhole(id) { now ->
            if (now.talk.turn != talk.turn) return@showWhole now
            val pictures = now.pictures - number + (number to WholePicture(heightOf(row), picture))
            now.copy(
                pictures = pictures.entries.toList().takeLast(MAX_WHOLE_PICTURES).associate { it.key to it.value },
                missed = now.missed - number,
            )
        }
        return true
    }

    private fun missPicture(id: String, number: Int) = showWhole(id) {
        if (number in it.pictures) it else it.copy(missed = it.missed + number)
    }

    private fun forgetTries() {
        pictureTries.clear()
        pictureSteps.clear()
    }

    /** Asks for a picture that did not come, or that was waiting for the user. */
    fun retryPicture(number: Int) {
        val whole = _whole.value ?: return
        if (whole.problem != null) {
            followWhole(whole.id)
            return
        }
        pictureTries.remove(number)
        pictureSteps.remove(number)
        _whole.value = whole.copy(missed = whole.missed - number, wanted = whole.wanted?.plus(number))
        wholeWakeUp.trySend(Unit)
    }

    /** Votes in a poll, or opens its page when it [opens] one. */
    fun pressWhole(row: Int, opens: Boolean) {
        val whole = _whole.value ?: return
        if (whole.pressed != null || whole.problem != null) return
        wholePress = WholePress(row, whole.talk.turn, opens)
        _whole.value = whole.copy(pressed = row)
        wholeWakeUp.trySend(Unit)
    }

    private fun forgetPress(id: String) {
        wholePress = null
        if (_whole.value?.pressed != null) showWhole(id) { it.copy(pressed = null) }
    }

    /** Where the user is in the conversation, to come back to it from a picture or a reaction. */
    fun onReadingAt(row: Int?) {
        if (row == readingAt) return
        readingAt = row
        if (_whole.value?.let(::pictureToReach) != null) wholeWakeUp.trySend(Unit)
    }

    /** Null when the phone shows it. A phone that is locked is left asleep. */
    private suspend fun openWhole(id: String): RemoteMessage? {
        val now = WearRemoteClient.send(getApplication(), RemoteCommand.ReadPage)
        val status = (now as? RemoteOutcome.Answered)?.reply?.status
        if (status != RemoteStatus.PAGE && status != RemoteStatus.NO_PAGE) return RemoteMessage.of(now)
        wholeOpen = true
        val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.OpenChat(id))
        if ((outcome as? RemoteOutcome.Answered)?.reply?.status == RemoteStatus.OPENED) return null
        wholeOpen = false
        return chatMessage(outcome)
    }

    /** Whether [rows] is that conversation: its app may show another page, or another one, for a moment. */
    private fun isWhole(id: String, rows: List<PageRow>, ageMs: Long): Boolean {
        val shown = rows.filter { it.place != RowPlace.OUTSIDE }
        if (shown.isEmpty()) return false
        val known = ChatBook.chats.value[id]?.lines.orEmpty().filter { it.text.isNotEmpty() }
        val isKnown = known.any { line -> shown.any { MessageFinder.shows(it.text, line.text) } }
        return ageMs > PAGE_UNKNOWN_MS || (PhonePages.isConversation(rows) && (isKnown || ageMs > PAGE_OTHER_MS))
    }

    private fun showWhole(id: String, change: (WholeChat) -> WholeChat) {
        _whole.value?.takeIf { it.id == id }?.let { _whole.value = change(it) }
    }

    /** What comes before the first message, or after the last one, is wanted. */
    fun readWhole(older: Boolean) {
        wholeAsked = older
        wholeWakeUp.trySend(Unit)
    }

    fun openAgain(id: String) {
        wholeOpen = false
        readingAt = null
        followWhole(id)
    }

    /** From the options of the conversation, which it takes the place of. */
    fun refreshWhole() {
        wholeOpen = false
        goBack()
    }

    /** The phone goes back to its home page, so that the next messages are not taken for read. */
    private fun closeWhole(afterMs: Long = 0L) {
        if (!wholeOpen) return
        closeJob?.cancel()
        closeJob = viewModelScope.launch {
            delay(afterMs)
            wholeOpen = false
            ask(RemoteCommand.ClosePage)
        }
    }

    /** The conversation stays on the phone, where it is wanted. */
    private fun keepWhole() {
        closeJob?.cancel()
        wholeOpen = false
    }

    fun openChatOptions(id: String) {
        _muted.value = mutedChats.all()
        keepPage()
        moveTo(RemoteUiState.ChatOptions(id))
    }

    fun openChatAsList(id: String) {
        keepWhole()
        send(RemoteCommand.OpenChat(id))
    }

    /** [view] is of what the phone shows now. */
    fun openPageScreen(view: MirrorView) {
        keepWhole()
        screenRequests.trySend(view)
    }

    fun reportPage() {
        if (_state.value == RemoteUiState.Sending) return
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.ReportPage)
            val isDone = (outcome as? RemoteOutcome.Answered)?.reply?.status == RemoteStatus.DONE
            moveTo(RemoteUiState.Result(if (isDone) RemoteMessage.REPORTED else RemoteMessage.of(outcome)))
        }
    }

    private suspend fun loadPictures(id: String, lines: List<ChatLine>) {
        for (line in lines.filter { it.hasPicture }.takeLast(MAX_CHAT_PICTURES).asReversed()) loadPicture(id, line)
    }

    private suspend fun loadPicture(id: String, line: ChatLine) {
        if (line.id in _chatPictures.value) return
        val icon = ask(RemoteCommand.ChatPicture(id, line.id))?.icon ?: return
        val picture = withContext(Dispatchers.Default) { decodePicture(icon, MAX_CHAT_PICTURE_PX) } ?: return
        _chatPictures.value = (_chatPictures.value + (line.id to picture)).entries.toList()
            .takeLast(MAX_KNOWN_PICTURES).associate { it.key to it.value }
    }

    /** The user wants the picture of a message, which do not come by themselves. */
    fun askPicture(id: String, line: ChatLine) {
        viewModelScope.launch { loadPicture(id, line) }
    }

    fun showPicture(picture: ImageBitmap) {
        keepPage()
        moveTo(RemoteUiState.ChatPicture(picture))
    }

    fun chooseReaction(id: String, line: ChatLine) {
        keepPage()
        moveTo(RemoteUiState.React(id, line))
    }

    fun react(id: String, line: ChatLine, reaction: Reaction, later: Boolean = false) {
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.React(id, line.id, reaction, later))
            when ((outcome as? RemoteOutcome.Answered)?.reply?.status) {
                RemoteStatus.DONE -> {
                    ChatBook.reacted(id, line.id, reaction)
                    backToChat()
                }
                RemoteStatus.LOCKED -> moveTo(RemoteUiState.LockedReaction(id, line, reaction))
                else -> moveTo(RemoteUiState.Result(chatMessage(outcome)))
            }
        }
    }

    /** To write to somebody whose conversation is not here. */
    fun openFind() {
        if (_state.value == RemoteUiState.Sending) return
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.ListChatApps)
            val apps = (outcome as? RemoteOutcome.Answered)?.reply?.shortcuts.orEmpty()
            val page = if (apps.isEmpty()) {
                RemoteUiState.Result(RemoteMessage.of(outcome))
            } else {
                RemoteUiState.FindChat(apps, apps.singleOrNull())
            }
            moveTo(page)
        }
    }

    fun findIn(app: RemoteShortcut) {
        val page = _state.value as? RemoteUiState.FindChat ?: return
        keepPage()
        moveTo(page.copy(app = app))
    }

    /** Those that are here already are shown at once, and then the app is only asked [onPhone] if the user wants. */
    fun findChats(query: String, onPhone: Boolean = false) {
        val page = _state.value
        val app = (page as? RemoteUiState.FindChat)?.app ?: (page as? RemoteUiState.FoundChats)?.app ?: return
        // Dictating again replaces what was found instead of adding a page.
        if (page is RemoteUiState.FindChat || onPhone) keepPage()
        val known = if (onPhone) {
            emptyList()
        } else {
            ChatBook.chats.value.values.filter { it.app == app.label && ChatSearch.matches(it.title, query) }
        }
        if (known.isNotEmpty()) {
            moveTo(RemoteUiState.FoundChats(app, query, known.sortedByDescending { it.lines.last().atMs }))
            return
        }
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = askToFind(app, query)
            val reply = (outcome as? RemoteOutcome.Answered)?.reply
            val isFound = reply?.status == RemoteStatus.PAGE
            if (isFound || reply?.status == RemoteStatus.NO_RESULTS) {
                moveTo(RemoteUiState.FoundChats(app, query, rows = reply?.page.orEmpty()))
            } else {
                moveTo(RemoteUiState.Result(foundMessage(outcome)))
            }
        }
    }

    private suspend fun askToFind(app: RemoteShortcut, query: String): RemoteOutcome {
        closeJob?.cancel()
        // From now on, the app is on the phone's screen, to be left once it is not needed any more.
        wholeOpen = true
        return WearRemoteClient.send(getApplication(), RemoteCommand.FindChat(app.id, query))
    }

    fun openFound(row: PageRow) {
        val page = _state.value as? RemoteUiState.FoundChats ?: return
        // Once the phone shows another page, the search is to be made again.
        val isThere = wholeOpen && !page.isLeft
        pages.addLast(page.copy(isLeft = true))
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            if (!isThere) {
                val again = askToFind(page.app, page.query)
                if ((again as? RemoteOutcome.Answered)?.reply?.status != RemoteStatus.PAGE) {
                    moveTo(RemoteUiState.Result(foundMessage(again)))
                    return@launch
                }
            }
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.OpenFound(row.id))
            val reply = (outcome as? RemoteOutcome.Answered)?.reply
            if (reply?.status != RemoteStatus.PAGE) {
                moveTo(RemoteUiState.Result(foundMessage(outcome)))
                return@launch
            }
            val found = FoundChat(page.app.label, ChatSearch.nameIn(row.text, page.query))
            val from = RemoteCommand.FindChat(page.app.id, page.query)
            moveTo(RemoteUiState.PhoneText(from, rows = reply.page, talk = Talk().plus(reply.page), found = found))
        }
    }

    fun replyToFound() {
        val found = (_state.value as? RemoteUiState.PhoneText)?.found ?: return
        keepPage()
        moveTo(RemoteUiState.FoundReply(found))
    }

    fun confirmFound(text: String) {
        val page = _state.value
        val to = (page as? RemoteUiState.FoundReply)?.to ?: (page as? RemoteUiState.FoundConfirm)?.to ?: return
        // Dictating again replaces the text instead of adding a page.
        if (page is RemoteUiState.FoundReply) keepPage()
        moveTo(RemoteUiState.FoundConfirm(to, text))
    }

    fun sendToFound(text: String) {
        // Kept until the phone has said that it was sent.
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.SendToFound(text))
            if ((outcome as? RemoteOutcome.Answered)?.reply?.status == RemoteStatus.DONE) {
                pages.removeAll { it is RemoteUiState.FoundReply || it is RemoteUiState.FoundConfirm }
                moveTo(pages.removeLastOrNull() ?: RemoteUiState.Home)
            } else {
                moveTo(RemoteUiState.Result(foundMessage(outcome)))
            }
        }
    }

    private fun foundMessage(outcome: RemoteOutcome): RemoteMessage = when (val message = RemoteMessage.of(outcome)) {
        RemoteMessage.NO_BUTTON, RemoteMessage.NOT_FOUND -> RemoteMessage.NO_SEARCH
        RemoteMessage.NOT_SENT -> RemoteMessage.MAYBE_NOT_SENT
        else -> message
    }

    fun openReply(id: String) {
        keepPage()
        moveTo(RemoteUiState.ChatReply(id))
    }

    fun confirmReply(id: String, text: String) {
        // Dictating again replaces the text instead of adding a page.
        if (_state.value !is RemoteUiState.ChatConfirm) keepPage()
        moveTo(RemoteUiState.ChatConfirm(id, text))
    }

    /** Text dictated or typed for the page that is shown. */
    fun onWritten(text: String) {
        when (val page = _state.value) {
            is RemoteUiState.ChatReply -> confirmReply(page.id, text)
            is RemoteUiState.ChatConfirm -> confirmReply(page.id, text)
            is RemoteUiState.PhoneText -> onPage(RemoteCommand.WriteOnPage(text))
            is RemoteUiState.FindChat, is RemoteUiState.FoundChats ->
                WatchRemoteProtocol.cleanQuery(text)?.let { findChats(it) }
            is RemoteUiState.FoundReply -> confirmFound(text)
            is RemoteUiState.FoundConfirm -> confirmFound(text)
            RemoteUiState.Answers -> changeAnswers { (it + text).distinct().take(MAX_ANSWERS) }
            else -> Unit
        }
    }

    fun sendReply(id: String, text: String) {
        // Kept until the phone has said that it was sent.
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.ReplyToChat(id, text))
            if ((outcome as? RemoteOutcome.Answered)?.reply?.status == RemoteStatus.DONE) {
                // The answer is at the end.
                readingAt = null
                markRead(id)
                backToChat()
            } else {
                moveTo(RemoteUiState.Result(chatMessage(outcome)))
            }
        }
    }

    /** The user has seen the last message. */
    fun markRead(id: String) {
        val chat = ChatBook.chats.value[id]?.takeIf { it.unread > 0 } ?: return
        ChatBook.markRead(id)
        tellUnread(getApplication())
        viewModelScope.launch { ask(seenCommand(chat)) }
    }

    /** The others are only told where opening the conversation on the phone would tell them too, and if the user agrees. */
    private fun seenCommand(chat: Chat) =
        RemoteCommand.ChatSeen(chat.id, read = opensByItself(chat) && _choices.value.tellsRead)

    private fun backToChat() {
        pages.removeAll {
            it is RemoteUiState.ChatConfirm || it is RemoteUiState.ChatReply || it is RemoteUiState.React ||
                it is RemoteUiState.LockedReaction
        }
        moveTo(pages.removeLastOrNull() ?: RemoteUiState.Home)
    }

    private fun chatMessage(outcome: RemoteOutcome): RemoteMessage =
        RemoteMessage.of(outcome).let { if (it == RemoteMessage.NOT_FOUND) RemoteMessage.CHAT_GONE else it }

    /** Reads what the phone shows every few seconds, for as long as it shows it. */
    private fun followPage() {
        pageJob?.cancel()
        pageJob = viewModelScope.launch {
            val opened = SystemClock.elapsedRealtime()
            while ((_state.value as? RemoteUiState.PhoneText)?.problem == null) {
                val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.ReadPage)
                val starting = SystemClock.elapsedRealtime() - opened < PAGE_STARTING_MS
                if (!showPage(outcome, starting)) return@launch
                val empty = (_state.value as? RemoteUiState.PhoneText)?.rows.isNullOrEmpty()
                delay(if (empty) PAGE_SOON_MS else PAGE_REFRESH_MS)
            }
        }
    }

    /** False when there is nothing to follow any more. [starting]: the app may have nothing to show yet. */
    private fun showPage(outcome: RemoteOutcome, starting: Boolean, above: Boolean = false): Boolean {
        val shown = _state.value as? RemoteUiState.PhoneText ?: return false
        val reply = (outcome as? RemoteOutcome.Answered)?.reply
        if (reply?.status == RemoteStatus.PAGE) {
            _state.value = shown.copy(rows = reply.page, busy = false, problem = null, talk = shown.talk.plus(reply.page, above))
            return true
        }
        if (reply?.status == RemoteStatus.NO_PAGE && starting) return true
        if (reply?.status == RemoteStatus.NO_SCREEN_ACCESS && shown.from is RemoteCommand.OpenClaude) {
            // Without that access, a picture of the screen is the only way left to see it.
            moveTo(RemoteUiState.Result(RemoteMessage.OPENED))
            screenRequests.trySend(MirrorView.CLAUDE)
            return false
        }
        _state.value = shown.copy(busy = false, problem = RemoteMessage.of(outcome))
        return false
    }

    /** Something to do on the page of the phone, which answers with the page that follows. */
    fun onPage(command: RemoteCommand) {
        val shown = _state.value as? RemoteUiState.PhoneText ?: return
        val text = (command as? RemoteCommand.WriteOnPage)?.text
        // What was dictated is never lost, even while another command is on its way.
        if (shown.busy) {
            if (text != null) _state.value = shown.copy(unwritten = text)
            return
        }
        _state.value = shown.copy(busy = true, problem = null, unwritten = text ?: shown.unwritten)
        pageJob?.cancel()
        pageJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), command)
            val status = (outcome as? RemoteOutcome.Answered)?.reply?.status
            val now = _state.value as? RemoteUiState.PhoneText ?: return@launch
            if (status == RemoteStatus.PAGE) {
                _state.value = now.copy(unwritten = now.unwritten.takeIf { it != text }, turn = now.turn + 1)
            }
            // What was pressed is not there any more: the page is only to be read again.
            if (status == RemoteStatus.NO_BUTTON) _state.value = now.copy(busy = false)
            val above = command == RemoteCommand.ScrollPage(down = false)
            if (status == RemoteStatus.NO_BUTTON || showPage(outcome, starting = false, above)) followPage()
        }
    }

    /** Back leads to the sessions, which the phone does not show any more. */
    fun openSession(row: PageRow) {
        val shown = _state.value as? RemoteUiState.PhoneText ?: return
        if (shown.busy) return
        pages.addLast(shown.copy(rows = emptyList(), talk = Talk(), isLeft = true))
        // From now on, what is to be opened again is the one that was chosen.
        (shown.from as? RemoteCommand.OpenClaude)?.let { _state.value = shown.copy(from = it.copy(list = false)) }
        onPage(RemoteCommand.PressOnPage(row.id))
    }

    fun showAllSessions() {
        (_state.value as? RemoteUiState.PhoneText)?.let { _state.value = it.copy(allSessions = true, turn = it.turn + 1) }
    }

    fun showAsList() {
        (_state.value as? RemoteUiState.PhoneText)?.let { _state.value = it.copy(asList = true) }
    }

    fun reopenPage() {
        val shown = (_state.value as? RemoteUiState.PhoneText ?: return).copy(isLeft = false)
        if (shown.found != null) {
            // Back to what was found: it is chosen there again.
            goBack()
            return
        }
        _state.value = shown.copy(rows = emptyList(), talk = Talk(), problem = null, busy = false)
        pageJob?.cancel()
        pageJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), shown.from)
            val opened = (outcome as? RemoteOutcome.Answered)?.reply?.status == RemoteStatus.OPENED
            if (opened) followPage() else _state.value = shown.copy(busy = false, problem = RemoteMessage.of(outcome))
        }
    }

    fun forgetPrompts() {
        promptStore.clear()
        _prompts.value = emptyList()
    }

    fun onDictationUnavailable() {
        keepPage()
        moveTo(RemoteUiState.Result(RemoteMessage.NO_DICTATION))
    }

    fun openMore() {
        keepPage()
        moveTo(RemoteUiState.More)
    }

    fun openSettings(section: SettingsSection? = null) {
        keepPage()
        moveTo(RemoteUiState.Settings(section))
        if (section == SettingsSection.PLAYER) viewModelScope.launch { showPhoneChoices(ask(RemoteCommand.ListSettings)) }
    }

    private fun showPhoneChoices(reply: RemoteReply?) {
        val told = reply?.takeIf { it.status == RemoteStatus.SETTINGS }?.settings
        _phoneChoices.value = PhoneChoices(told ?: _phoneChoices.value.known, isOutOfReach = told == null)
    }

    fun change(choice: (WatchChoices) -> WatchChoices) {
        val before = _choices.value
        val now = choice(before)
        _choices.value = now
        settings.save(now)
        if (now.faceFirst != before.faceFirst) RemoteComplicationService.refresh(getApplication())
    }

    /** Shown at once, then as the phone has taken it. */
    fun changeOnPhone(setting: PhoneSetting, on: Boolean) {
        val before = _phoneChoices.value
        _phoneChoices.value = before.copy(known = before.known.orEmpty() + (setting to on))
        viewModelScope.launch {
            val reply = ask(RemoteCommand.ChangeSetting(setting, on))
            if (reply?.status != RemoteStatus.SETTINGS) _phoneChoices.value = before
            showPhoneChoices(reply)
        }
    }

    fun openAppSettings(app: String) {
        keepPage()
        moveTo(RemoteUiState.AppSettings(app))
    }

    fun openAnswers() {
        keepPage()
        moveTo(RemoteUiState.Answers)
    }

    private fun changeAnswers(edit: (List<String>) -> List<String>) =
        change { it.copy(answers = edit(it.answers(getApplication<Application>()))) }

    fun removeAnswer(text: String) = changeAnswers { it - text }

    fun resetAnswers() = change { it.copy(answers = null) }

    fun mute(id: String, on: Boolean) {
        if (on) mutedChats.mute(id) else mutedChats.unmute(id)
        _muted.value = mutedChats.all()
    }

    /** The watch only joins by itself a Wi-Fi that it knows: the hotspot is turned on for the user to choose it once. */
    fun saveHotspot() {
        if (_state.value == RemoteUiState.Sending) return
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            // Without the relay it stays off, and the user can still turn it on from the phone.
            ask(RemoteCommand.OpenWay(hotspot = true))
            moveTo(pages.removeLastOrNull() ?: RemoteUiState.Home)
            wifiRequests.trySend(Unit)
        }
    }

    fun openScreen() {
        screenRequests.trySend(MirrorView.PHONE)
    }

    /** For a shortcut chosen on the tile. */
    fun openShortcut(id: String) {
        val shortcut = _shortcuts.value.firstOrNull { it.id == id }
        if (shortcut != null) openShortcut(shortcut)
    }

    /** Apps with something to offer here, or that are playing, have a page; the others open on the phone at once. */
    fun openShortcut(shortcut: RemoteShortcut) {
        if (shortcut.kind == ShortcutKind.SNCF) {
            openTickets()
            return
        }
        if (shortcut.kind == ShortcutKind.CLAUDE) {
            // The page chosen in the settings opens at once, and back leads from it to what else there is.
            keepPage()
            moveTo(RemoteUiState.Claude)
            send(RemoteCommand.OpenClaude(_choices.value.claudeFirst, list = true))
            return
        }
        val known = (_media.value as? MediaView.Playing)?.media?.takeIf { it.shortcut == shortcut.id }
        if (known != null || shortcut.kind in kindsWithPage) {
            openMedia(shortcut)
            // YouTube has nothing to offer while the phone sleeps.
            if (shortcut.kind == ShortcutKind.YOUTUBE && known?.playing != true) enqueue(RemoteCommand.Wake(shortcut.id))
        } else {
            openApp(shortcut)
        }
    }

    fun openApp(shortcut: RemoteShortcut) = send(RemoteCommand.OpenShortcut(shortcut.id))

    /** The page of [shortcut], or of whatever plays. */
    fun openMedia(shortcut: RemoteShortcut? = null) {
        sendJob?.cancel()
        keepPage()
        openingUntil = 0L
        moveTo(RemoteUiState.App(shortcut))
    }

    /** On the platform there is no time to choose: the only ticket of the day opens at once. */
    fun openTickets() {
        keepPage()
        val now = LocalDateTime.now()
        val today = _tickets.value.filter { Tickets.isToday(it, now) }
        if (today.size == 1) {
            pages.addLast(RemoteUiState.TicketList)
            moveTo(RemoteUiState.TicketShown(today.single()))
        } else {
            moveTo(RemoteUiState.TicketList)
        }
    }

    fun showTicket(ticket: Ticket) {
        keepPage()
        moveTo(RemoteUiState.TicketShown(ticket))
    }

    fun openMoods() {
        keepPage()
        moveTo(RemoteUiState.Moods)
    }

    fun openQueue() = send(RemoteCommand.GetQueue(currentApp()?.id))

    fun openVideoOptions() {
        keepPage()
        moveTo(RemoteUiState.VideoOptions)
    }

    /** For the video that plays. The options are not kept: back leads to the player. */
    fun onVideo(action: VideoAction) {
        if (_state.value == RemoteUiState.Sending) return
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.OnVideo(action))
            moveTo(RemoteUiState.Result(RemoteMessage.of(outcome)))
        }
    }

    /** For a video of the list, which stays on the screen meanwhile. */
    fun keepForLater(item: ResultItem) {
        val id = item.result.id
        if (_keeping.value[id].let { it == Keeping.UNDER_WAY || it == Keeping.KEPT }) return
        _keeping.value += id to Keeping.UNDER_WAY
        viewModelScope.launch {
            val kept = ask(RemoteCommand.OnVideo(VideoAction.WATCH_LATER, id))?.status == RemoteStatus.DONE
            _keeping.value += id to if (kept) Keeping.KEPT else Keeping.FAILED
        }
    }

    fun openChapters() = send(RemoteCommand.GetChapters(currentApp()?.id))

    fun playChapter(chapter: LyricLine) {
        goBack()
        onSeek(chapter.atMs)
    }

    fun playQueueItem(item: QueueItem) {
        val shortcut = (_state.value as? RemoteUiState.Queue)?.shortcut
        goBack()
        enqueue(RemoteCommand.PlayQueueItem(item.id, shortcut?.id))
    }

    fun pick(item: ResultItem) {
        val page = _state.value as? RemoteUiState.Results ?: return
        if (item.result.kind == ResultKind.ARTIST && !page.artistPage) {
            send(RemoteCommand.ArtistPage(item.result.id), artist = item)
        } else {
            send(RemoteCommand.OpenResult(item.result.kind, item.result.id))
        }
    }

    /** YouTube's own cards, or its mirrored screen when the phone cannot read them. */
    fun openSuggestions(page: VideoPage) {
        if (_state.value == RemoteUiState.Sending) return
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.GetSuggestions(page))
            val reply = (outcome as? RemoteOutcome.Answered)?.reply
            when {
                reply != null && reply.results.isNotEmpty() -> {
                    val items = itemsOf(reply)
                    // Back still leads from what follows a video to the page where that video was found.
                    pages.removeAll { it is RemoteUiState.Results && (it.videoPage == null || it.videoPage == page) }
                    val first = RemoteUiState.Results(
                        getApplication<Application>().getString(labelOf(page)), items, artistPage = false, loading = true, videoPage = page,
                    )
                    moveTo(first)
                    addMore(first)
                }
                reply == null || reply.status == RemoteStatus.NEEDS_TAP ->
                    moveTo(RemoteUiState.Result(RemoteMessage.of(outcome)))
                else -> {
                    moveTo(pages.removeLastOrNull() ?: RemoteUiState.Home)
                    screenRequests.trySend(MirrorView.SUGGESTIONS)
                }
            }
        }
    }

    private suspend fun itemsOf(reply: RemoteReply): List<ResultItem> = withContext(Dispatchers.Default) {
        reply.results.map { ResultItem(it, decodePicture(it.picture)) }
    }

    /** The first videos are shown at once and the next ones as the phone finds them, until the page is left. */
    private suspend fun addMore(first: RemoteUiState.Results) {
        var shown = first
        while (shown.loading) {
            val more = ask(RemoteCommand.GetSuggestions(more = true))?.let { itemsOf(it) }.orEmpty()
            if (_state.value !== shown) return
            val items = (shown.items + more).distinctBy { it.result.id }
            val loading = items.size > shown.items.size && items.size < WatchRemoteProtocol.MAX_SUGGESTIONS
            shown = shown.copy(items = items, loading = loading)
            _state.value = shown
        }
    }

    /** A video was started in the mirrored YouTube. */
    fun onVideoPicked() {
        sendJob?.cancel()
        keepPage()
        showOpened(ShortcutKind.YOUTUBE)
    }

    /**
     * Where the phone's screen can be reached now; null when the phone does not say. [quickly]: there
     * is another way to the screen, so this one is not worth a long search.
     */
    suspend fun findPhone(quickly: Boolean): RemoteReply? =
        withTimeoutOrNull(if (quickly) QUICK_LINK_MS else LINK_TIMEOUT_MS) { ask(RemoteCommand.GetLink) }

    /** Null when the user wants none, or when the phone does not answer. */
    suspend fun findRelay(): PhoneRelay? = withTimeoutOrNull(SCREEN_TIMEOUT_MS) { ask(RemoteCommand.GetRelay) }?.relay

    /** The phone's screen cannot be shown, and [status] tells why. */
    fun onNoScreen(status: RemoteStatus) {
        keepPage()
        moveTo(RemoteUiState.Result(if (status == RemoteStatus.NO_WIFI) RemoteMessage.NO_WIFI else RemoteMessage.DEBUGGING_OFF))
    }

    /** What to show of the phone for [view], where YouTube is brought first; null is for all of it. */
    suspend fun cropFor(view: MirrorView): String? {
        if (view == MirrorView.PHONE || view == MirrorView.CLAUDE) return null
        val screen = withTimeoutOrNull(SCREEN_TIMEOUT_MS) { ask(RemoteCommand.GetScreen) }?.screen ?: return null
        return if (view == MirrorView.VIDEO) WearMirrorDefaults.videoCrop(screen) else WearMirrorDefaults.pageCrop(screen)
    }

    /** [artist]: whose page is asked for. [plays]: the app whose controls are wanted next. */
    fun send(command: RemoteCommand, artist: ResultItem? = null, plays: ShortcutKind? = playedBy(command)) {
        if (_state.value == RemoteUiState.Sending) return
        val app = currentApp()
        keepPage()
        moveTo(RemoteUiState.Sending)
        sendJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), command)
            val reply = (outcome as? RemoteOutcome.Answered)?.reply
            val opened = if (reply?.status == RemoteStatus.OPENED) plays else null
            val phoneSearch = (command as? RemoteCommand.SearchYouTube)?.query
            val page = pageAfter(command)
            when {
                reply != null && reply.results.isNotEmpty() -> {
                    val items = itemsOf(reply)
                    // A new search takes the place of the one before.
                    if (artist == null) pages.removeAll { it is RemoteUiState.Results || it is RemoteUiState.Confirm }
                    val title = artist?.result?.title ?: queryOf(command)
                    moveTo(
                        RemoteUiState.Results(
                            title, listOfNotNull(artist) + items, artistPage = artist != null, phoneSearch = phoneSearch,
                        ),
                    )
                }
                reply != null && reply.queue.isNotEmpty() -> moveTo(RemoteUiState.Queue(app, reply.queue))
                reply != null && reply.chapters.isNotEmpty() -> {
                    val shown = _media.value as? MediaView.Playing
                    val position = shown?.let { positionAt(it.media, SystemClock.elapsedRealtime() - it.receivedAt) } ?: 0L
                    moveTo(RemoteUiState.Chapters(reply.chapters, Lyrics.indexAt(reply.chapters, position)))
                }
                opened != null -> showOpened(opened)
                reply?.status == RemoteStatus.OPENED && page != null -> {
                    // What was asked is on its way. Its answer is to be read on the phone's page.
                    pages.removeAll { it is RemoteUiState.AskClaude || it is RemoteUiState.Confirm }
                    moveTo(RemoteUiState.PhoneText(page))
                }
                else -> {
                    val message = RemoteMessage.of(outcome)
                    val nothing = message == RemoteMessage.NO_RESULTS || message == RemoteMessage.FAILED
                    moveTo(RemoteUiState.Result(message, phoneSearch.takeIf { nothing }))
                }
            }
        }
    }

    /** The controls of the app that was just told to play. Back leads to the results, then home. */
    private fun showOpened(kind: ShortcutKind) {
        pages.removeAll { it !is RemoteUiState.Results }
        openingUntil = SystemClock.elapsedRealtime() + OPENING_MS
        _media.value = MediaView.Loading
        moveTo(RemoteUiState.App(_shortcuts.value.firstOrNull { it.kind == kind }))
    }

    /** What opens again the page [command] leads to, if it is one to be read here. */
    private fun pageAfter(command: RemoteCommand): RemoteCommand? = when (command) {
        is RemoteCommand.AskClaude -> RemoteCommand.OpenClaude(command.page)
        is RemoteCommand.OpenClaude, is RemoteCommand.OpenChat -> command
        else -> null
    }

    private fun currentApp(): RemoteShortcut? = (_state.value as? RemoteUiState.App)?.shortcut

    private fun queryOf(command: RemoteCommand): String = when (command) {
        is RemoteCommand.SearchYouTube -> command.query
        is RemoteCommand.SearchDeezer -> command.query
        else -> ""
    }

    private fun playedBy(command: RemoteCommand): ShortcutKind? = when (command) {
        is RemoteCommand.OpenResult ->
            if (command.kind.isVideo) ShortcutKind.YOUTUBE else ShortcutKind.DEEZER
        is RemoteCommand.OpenMood -> ShortcutKind.DEEZER
        else -> null
    }

    private fun decodePicture(base64: String?, maxPx: Int = MAX_PICTURE_PX): ImageBitmap? {
        val data = try {
            Base64.decode(base64 ?: return null, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        if (size.outWidth !in 1..maxPx || size.outHeight !in 1..maxPx) return null
        return BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
    }

    fun closeResult() {
        // What was dictated has been dealt with.
        if ((_state.value as? RemoteUiState.Result)?.message?.done == true) {
            pages.removeAll { it is RemoteUiState.Confirm }
        }
        goBack()
    }

    fun onSkipAd() = enqueue(RemoteCommand.SkipAd(currentApp()?.id))

    /** Goes on with the video YouTube was left on, on a phone that may be asleep. */
    fun onResume() {
        _media.value = MediaView.Loading
        enqueue(RemoteCommand.Media(MediaAction.PLAY_PAUSE, currentApp()?.id))
    }

    fun onMediaAction(action: MediaAction) {
        // Shown at once; the phone's answer then confirms or corrects it.
        val shown = _media.value as? MediaView.Playing
        if (action == MediaAction.PLAY_PAUSE && shown != null) {
            val now = SystemClock.elapsedRealtime()
            _media.value = MediaView.Playing(
                shown.media.copy(
                    playing = !shown.media.playing,
                    positionMs = positionAt(shown.media, now - shown.receivedAt),
                ),
                receivedAt = now,
            )
        }
        enqueue(RemoteCommand.Media(action, currentApp()?.id))
    }

    fun onSeek(positionMs: Long) {
        val shown = _media.value as? MediaView.Playing ?: return
        _media.value = MediaView.Playing(shown.media.copy(positionMs = positionMs), SystemClock.elapsedRealtime())
        pending.removeAll { it is RemoteCommand.SeekTo }
        enqueue(RemoteCommand.SeekTo(positionMs, currentApp()?.id))
    }

    private fun enqueue(command: RemoteCommand) {
        if (pending.size < MAX_PENDING) pending.addLast(command)
        mediaWakeUp.trySend(Unit)
    }

    fun onVolume(steps: Int) {
        val shown = _media.value as? MediaView.Playing ?: return
        val volume = (shown.media.volume + steps).coerceIn(0, maxOf(shown.media.volume, shown.media.maxVolume))
        if (volume == shown.media.volume) return
        pendingVolume += volume - shown.media.volume
        _media.value = shown.copy(media = shown.media.copy(volume = volume))
        mediaWakeUp.trySend(Unit)
    }

    fun onLyrics(on: Boolean) {
        _lyricsOn.value = on
        if (on) {
            lyricsSong = null
            mediaWakeUp.trySend(Unit)
        }
    }

    private fun leaveMedia() {
        mediaJob?.cancel()
        pending.clear()
        pendingVolume = 0
    }

    /**
     * One message at a time over Bluetooth: what the user did goes first, with the turns of the
     * crown added up, and the phone is otherwise asked every few seconds.
     */
    private fun followMedia() {
        mediaJob?.cancel()
        mediaJob = viewModelScope.launch {
            while (true) {
                val outcome = WearRemoteClient.send(getApplication(), nextMediaCommand())
                // An answer older than the last tap would undo on screen what the user just did.
                if (pending.isNotEmpty() || pendingVolume != 0) continue
                showMedia(outcome)
                if (_state.value is RemoteUiState.App) updateLyrics()
                val pause = when {
                    _state.value is RemoteUiState.Home -> MEDIA_HOME_MS
                    // Time to read it, and to take the phone out.
                    (_media.value as? MediaView.Unavailable)?.message == RemoteMessage.LOCKED -> MEDIA_LOCKED_MS
                    adPlays() || lyricsPending || SystemClock.elapsedRealtime() < openingUntil -> MEDIA_SOON_MS
                    // An ad is to be noticed before the user reaches for a button.
                    currentApp()?.kind == ShortcutKind.YOUTUBE -> MEDIA_VIDEO_MS
                    else -> MEDIA_REFRESH_MS
                }
                withTimeoutOrNull(pause) { mediaWakeUp.receive() }
            }
        }
    }

    private fun adPlays() = (_media.value as? MediaView.Playing)?.media?.let { it.ad != AdState.NONE } == true

    private fun nextMediaCommand(): RemoteCommand {
        val shortcut = currentApp()?.id
        pending.removeFirstOrNull()?.let { return it }
        if (pendingVolume == 0) return RemoteCommand.GetMedia(shortcut)
        val steps = pendingVolume.coerceIn(-WatchRemoteProtocol.MAX_VOLUME_STEPS, WatchRemoteProtocol.MAX_VOLUME_STEPS)
        pendingVolume -= steps
        return RemoteCommand.MediaVolume(steps, shortcut)
    }

    private fun showMedia(outcome: RemoteOutcome) {
        val reply = (outcome as? RemoteOutcome.Answered)?.reply
        // A phone that is locked or out of reach has not forgotten it.
        if (reply?.status == RemoteStatus.LAST_VIDEO || reply?.status == RemoteStatus.NO_MEDIA) lastVideo = reply?.media
        val media = reply?.takeIf { it.status == RemoteStatus.MEDIA }?.media
        if (media != null) {
            _media.value = MediaView.Playing(media, SystemClock.elapsedRealtime())
            // The page of an app that is paused says nothing of another one that may play.
            val onFace = PlayingStore(getApplication())
            if ((media.playing || media.shortcut == onFace.load()?.shortcut) && onFace.save(media)) {
                RemoteComplicationService.refresh(getApplication())
            }
            // The page opened for whatever plays becomes the page of that app.
            if (_state.value == RemoteUiState.App(null)) {
                _shortcuts.value.firstOrNull { it.id == media.shortcut }?.let { _state.value = RemoteUiState.App(it) }
            }
            return
        }
        val message = RemoteMessage.of(outcome)
        if (message == RemoteMessage.NO_MEDIA && SystemClock.elapsedRealtime() < openingUntil) return
        _media.value = MediaView.Unavailable(message, lastVideo)
    }

    /** Asked once per song, then again only while the phone is still fetching them. */
    private suspend fun updateLyrics() {
        val media = (_media.value as? MediaView.Playing)?.media
        if (media == null || !_lyricsOn.value) {
            lyricsPending = false
            return
        }
        val song = media.title to media.artist
        if (song != lyricsSong) {
            lyricsSong = song
            lyricsPending = true
            _lyrics.value = emptyList()
        }
        if (!lyricsPending) return
        val reply = ask(RemoteCommand.GetLyrics(currentApp()?.id)) ?: return
        lyricsPending = reply.status == RemoteStatus.LYRICS_LOADING
        _lyrics.value = reply.lyrics
    }

    private companion object {
        val kindsWithPage = setOf(ShortcutKind.YOUTUBE, ShortcutKind.DEEZER, ShortcutKind.WEB)
        const val MEDIA_REFRESH_MS = 3_000L
        const val MEDIA_VIDEO_MS = 2_000L
        const val MEDIA_SOON_MS = 1_000L
        const val MEDIA_LOCKED_MS = 6_000L

        const val SCREEN_TIMEOUT_MS = 6_000L

        /** The phone may have to turn debugging on, then to look for its port twice. */
        const val LINK_TIMEOUT_MS = 10_000L

        /** Enough to knock at the last known port. */
        const val QUICK_LINK_MS = 2_500L

        /** Only there to show which app plays. */
        const val MEDIA_HOME_MS = 10_000L
        const val OPENING_MS = 10_000L
        const val MAX_PENDING = 5
        const val MAX_PICTURE_PX = 256

        const val MAX_CHAT_PICTURES = 3
        const val MAX_CHAT_PICTURE_PX = 512
        const val MAX_KNOWN_PICTURES = 12
        const val MAX_WHOLE_PICTURES = 24
        const val MAX_KEPT_WHOLES = 4
        const val MAX_PICTURES_IN_A_ROW = 4
        const val MAX_PICTURE_TRIES = 8
        const val MAX_PICTURE_STEPS = 8
        const val PICTURE_AGAIN_MS = 700L

        /** Rows on each side of what is read whose pictures are wanted. */
        const val PICTURES_AROUND = 3

        /** Pages gone through to find the first message not read yet, then what is to be pressed. */
        const val MAX_PULLS = 3
        const val MAX_PRESS_STEPS = 8

        const val PAGE_REFRESH_MS = 4_000L
        const val PAGE_SOON_MS = 700L
        const val PAGE_STARTING_MS = 10_000L

        /** A conversation none of whose known messages are shown is still taken for the right one. */
        const val PAGE_OTHER_MS = 4_000L

        /** And so is any page of its app, whose field may not look like one. */
        const val PAGE_UNKNOWN_MS = 7_000L
        const val HIDDEN_CLOSE_MS = 20_000L

        /** Longer: a conversation that was searched for does not open again by itself. */
        const val FOUND_CLOSE_MS = 60_000L
    }
}

@StringRes
internal fun labelOf(page: VideoPage): Int = when (page) {
    VideoPage.HOME -> R.string.remote_suggestions
    VideoPage.RELATED -> R.string.remote_related
    VideoPage.HISTORY -> R.string.remote_history
    VideoPage.SUBSCRIPTIONS -> R.string.remote_subscriptions
    VideoPage.WATCH_LATER -> R.string.remote_watch_later
}

/** Where playback is [elapsedMs] after the phone described it. */
internal fun positionAt(media: MediaState, elapsedMs: Long): Long {
    val position = media.positionMs + if (media.playing) elapsedMs.coerceAtLeast(0) else 0L
    return if (media.durationMs > 0) position.coerceAtMost(media.durationMs) else position
}

/** Two characters standing for an app whose icon is not known yet: "SNCF Connect" gives "SC". */
internal fun monogram(label: String): String {
    val words = label.split(' ').filter { it.isNotEmpty() }
    fun first(word: String, count: Int): String =
        word.substring(0, word.offsetByCodePoints(0, minOf(count, word.codePointCount(0, word.length))))
    return when (words.size) {
        0 -> "?"
        1 -> first(words[0], 2)
        else -> first(words[0], 1) + first(words[1], 1)
    }
}
