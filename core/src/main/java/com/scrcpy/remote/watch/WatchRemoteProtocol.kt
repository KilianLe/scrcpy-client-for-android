package com.scrcpy.remote.watch

import com.scrcpy.remote.scrcpy.Relay
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * What the watch may ask for. A closed list: never a URL, a package name or an intent. The media
 * commands name the shortcut whose app is meant, or null for whatever is playing.
 */
sealed interface RemoteCommand {
    data class SearchYouTube(val query: String) : RemoteCommand

    /** Shows the search in YouTube's app on the phone, instead of its results on the watch. */
    data class OpenYouTubeSearch(val query: String) : RemoteCommand
    data class SearchWeb(val query: String) : RemoteCommand
    data class SearchDeezer(val query: String) : RemoteCommand
    data class OpenShortcut(val id: String) : RemoteCommand

    /** Opens one row of a search. */
    data class OpenResult(val kind: ResultKind, val id: String) : RemoteCommand

    /** Asks for an artist's best known tracks and albums. */
    data class ArtistPage(val id: String) : RemoteCommand
    data class OpenMood(val mood: DeezerMood) : RemoteCommand
    data object ListShortcuts : RemoteCommand
    data class ShortcutIcon(val id: String) : RemoteCommand
    data class GetMedia(val shortcut: String? = null) : RemoteCommand
    data class Media(val action: MediaAction, val shortcut: String? = null) : RemoteCommand

    /** Turns the volume of what is playing up or down by [steps]. */
    data class MediaVolume(val steps: Int, val shortcut: String? = null) : RemoteCommand
    data class SeekTo(val positionMs: Long, val shortcut: String? = null) : RemoteCommand

    /** Asks for the words of the song that is playing. */
    data class GetLyrics(val shortcut: String? = null) : RemoteCommand

    /** Asks for the chapters of the video that is playing. */
    data class GetChapters(val shortcut: String? = null) : RemoteCommand

    /** Asks for what plays next. */
    data class GetQueue(val shortcut: String? = null) : RemoteCommand

    /** Jumps to a [QueueItem]. */
    data class PlayQueueItem(val id: Long, val shortcut: String? = null) : RemoteCommand

    /** Presses the button that ends the ad on the phone's screen. */
    data class SkipAd(val shortcut: String? = null) : RemoteCommand

    /**
     * Asks for the first videos of one of YouTube's own pages. [more] asks for the ones that come
     * after those of the answer before, and [page] then does not matter.
     */
    data class GetSuggestions(val page: VideoPage = VideoPage.HOME, val more: Boolean = false) : RemoteCommand

    /**
     * Presses one of YouTube's buttons for the video it plays or, with the [id] of a suggestion,
     * for that one, which can only be kept for later.
     */
    data class OnVideo(val action: VideoAction, val id: String? = null) : RemoteCommand

    /** Turns the phone's screen on with this app, unless the phone is in use or the app already plays. */
    data class Wake(val shortcut: String) : RemoteCommand

    /** Brings YouTube back to the whole of the phone's screen, and asks for the size of that screen. */
    data object GetScreen : RemoteCommand

    /** Asks where the phone's wireless debugging is now: its address changes with the Wi-Fi. */
    data object GetLink : RemoteCommand

    /** Asks whether the phone's screen can be sent over Bluetooth, see [PhoneRelay]. */
    data object GetRelay : RemoteCommand

    /**
     * Asks for a way to the phone's screen over a Wi-Fi that both share, see [PhoneWay]. [hotspot]
     * first turns the phone's own one on, which only its relay can do.
     */
    data class OpenWay(val hotspot: Boolean = false) : RemoteCommand

    /** The phone's screen is not looked at any more: that way closes, and the hotspot it had turned on. */
    data object CloseWay : RemoteCommand

    /** Opens the phone's own page to turn wireless debugging on. */
    data object OpenDebugging : RemoteCommand

    /** Asks for the tickets the user added on the phone. */
    data object ListTickets : RemoteCommand

    /** Opens one of the pages of Claude's app, as it was left or, for a [list], where one can be chosen. */
    data class OpenClaude(val page: ClaudePage, val list: Boolean = false) : RemoteCommand

    /** Writes [text] in Claude's app, where the user still has to send it. */
    data class AskClaude(val page: ClaudePage, val text: String) : RemoteCommand

    /** Asks for the conversations of the apps the user chose. */
    data object ListChats : RemoteCommand
    data class GetChat(val id: String) : RemoteCommand

    /** Asks for the picture of one message, small enough for the watch. */
    data class ChatPicture(val id: String, val line: String) : RemoteCommand
    data class ReplyToChat(val id: String, val text: String) : RemoteCommand

    /** Puts a reaction on the message itself. [later]: as soon as the user unlocks the phone. */
    data class React(val id: String, val line: String, val reaction: Reaction, val later: Boolean = false) : RemoteCommand

    /**
     * The user has seen the conversation: its notification can go. [read] also tells the app so, and
     * with it the other people of the conversation.
     */
    data class ChatSeen(val id: String, val read: Boolean = false) : RemoteCommand

    /** Shows the conversation in its own app, on the phone. */
    data class OpenChat(val id: String) : RemoteCommand

    /** Asks for the texts and the buttons on the phone's screen, if it shows Claude or an app of [ListChats]. */
    data object ReadPage : RemoteCommand
    data class ScrollPage(val down: Boolean) : RemoteCommand

    /** Presses a [PageRow]. */
    data class PressOnPage(val row: String) : RemoteCommand

    /** Asks for what the phone's screen shows of a picture of the page. */
    data class PagePicture(val row: String) : RemoteCommand

    /** Writes in the field of the page. Sending it is one more press, on the app's own button. */
    data class WriteOnPage(val text: String) : RemoteCommand

    /**
     * The conversation is not read on the watch any more. Its app leaves the phone's screen, or the
     * messages to come would be taken for read, unless someone has touched it since.
     */
    data object ClosePage : RemoteCommand

    /** Asks for the names of the apps where [FindChat] can look. */
    data object ListChatApps : RemoteCommand

    /** Opens the search of an app of [ListChatApps] with this [name] in it, and asks for what it finds. */
    data class FindChat(val app: String, val name: String) : RemoteCommand

    /** Opens a [PageRow] of what was found, and asks for the page of the conversation. */
    data class OpenFound(val row: String) : RemoteCommand

    /** Sends [text] in the conversation that was found, with the button of its app. */
    data class SendToFound(val text: String) : RemoteCommand

    /** Keeps the shapes of the page on the phone, without its texts, for the user to send them. */
    data object ReportPage : RemoteCommand

    /** Asks for what the user has chosen for each [PhoneSetting]. */
    data object ListSettings : RemoteCommand
    data class ChangeSetting(val setting: PhoneSetting, val on: Boolean) : RemoteCommand
}

/** What the phone does by itself for the watch, unless the user turns it off. */
enum class PhoneSetting {
    SKIP_ADS,

    /** Goes back to the video that was there before a conversation was read. */
    RESUME_VIDEO,
}

/** Lists of videos in YouTube's app. [RELATED]: the ones under the video being watched. */
enum class VideoPage { HOME, RELATED, HISTORY, SUBSCRIPTIONS, WATCH_LATER }

enum class VideoAction { WATCH_LATER, LIKE }

/** The conversations, or the sessions of Claude Code. */
enum class ClaudePage { CHAT, CODE }

enum class MediaAction { PLAY_PAUSE, NEXT, PREVIOUS, FORWARD, REWIND }

/** Whether an ad is on the phone's screen, and whether it can already be ended. */
enum class AdState { NONE, PLAYING, SKIPPABLE }

/** What is playing on the phone. [actions] only holds what the playing app says it supports. */
data class MediaState(
    val app: String,
    val title: String,
    val artist: String,
    val playing: Boolean,
    val positionMs: Long,
    /** 0 when the app does not say, as for a live stream. */
    val durationMs: Long,
    val volume: Int,
    val maxVolume: Int,
    val actions: Set<MediaAction>,
    /** The id of the playing app's shortcut; empty when it has none. */
    val shortcut: String = "",
    val seekable: Boolean = false,
    /** True when the app shares what plays next. */
    val hasQueue: Boolean = false,
    val ad: AdState = AdState.NONE,
) {
    /** Without what changes all the time, or only serves the player's page. */
    fun forFace(): MediaState =
        copy(positionMs = 0, volume = 0, maxVolume = 0, actions = emptySet(), hasQueue = false, ad = AdState.NONE)
}

/** [id] is the playing app's own number for this place in its queue. */
data class QueueItem(val id: Long, val title: String, val subtitle: String, val current: Boolean)

/** In pixels, the way the phone is held now. */
data class PhoneScreen(val width: Int, val height: Int)

/**
 * Where to connect for the phone's screen. [port] is null when it could not be found out, and
 * [wantsSwitch] is true when the user wants the phone to turn debugging on by itself but Android
 * has not allowed it yet, which only a debugging connection can do.
 */
data class PhoneLink(val host: String, val port: Int?, val wantsSwitch: Boolean = false)

/**
 * The process that sends the phone's screen over Bluetooth. When it is not [running], the watch
 * starts it with [secret] the next time it has a debugging connection.
 */
data class PhoneRelay(val running: Boolean, val secret: String)

/**
 * Where the relay can be reached over Wi-Fi, for a short while and by nobody but the watch: it needs
 * [secret], which is only good for this time, and knows the phone by its [fingerprint]. The phone
 * has several [hosts] when it is on a Wi-Fi while its own [hotspot] is on.
 */
data class PhoneWay(
    val hosts: List<String>,
    val port: Int,
    val secret: String,
    val fingerprint: String,
    val hotspot: Boolean = false,
)

data class RemoteRequest(val requestId: String, val command: RemoteCommand)

enum class RemoteStatus {
    /** The app was started on the phone. */
    OPENED,

    /** Android did not let the phone app open anything; a notification is waiting for a tap. */
    NEEDS_TAP,

    /** Neither the overlay nor the notification permission is granted on the phone. */
    NO_PERMISSION,
    LOCKED,
    NOT_FOUND,
    INVALID,
    ERROR,

    /** Answer to [RemoteCommand.ListShortcuts] and to [RemoteCommand.ListChatApps]. */
    SHORTCUTS,

    /** Answer to [RemoteCommand.ShortcutIcon]. */
    ICON,

    /** Answer to every media command while something is playing or paused. */
    MEDIA,
    NO_MEDIA,

    /** YouTube plays nothing, but this is the video it was left on. */
    LAST_VIDEO,

    /** The user has not allowed this app to control playback. */
    NO_MEDIA_ACCESS,

    /** Answer to a search or to [RemoteCommand.ArtistPage]. */
    RESULTS,
    NO_RESULTS,

    /** Answers to [RemoteCommand.GetLyrics]; while loading, the watch asks again. */
    LYRICS,
    LYRICS_LOADING,
    NO_LYRICS,

    /** Answers to [RemoteCommand.GetQueue]. */
    QUEUE,
    NO_QUEUE,

    /** Answers to [RemoteCommand.GetChapters]. */
    CHAPTERS,
    NO_CHAPTERS,

    /** Answer to [RemoteCommand.GetScreen]. */
    SCREEN,

    /** Answers to [RemoteCommand.GetLink]. */
    LINK,
    DEBUGGING_OFF,
    NO_WIFI,

    /** Answer to [RemoteCommand.GetRelay], when the user wants one. */
    RELAY,

    /** Answer to [RemoteCommand.OpenWay], besides [NO_WIFI], and [NOT_FOUND] without a relay. */
    WAY,

    /** Answers to [RemoteCommand.OnVideo]. */
    DONE,
    NO_BUTTON,

    /** Answer to [RemoteCommand.ListTickets]. The phone also sends it by itself when they change. */
    TICKETS,

    /** Answers to [RemoteCommand.ListChats] and [RemoteCommand.GetChat]. The phone also sends the latter by itself. */
    CHATS,
    CHAT,

    /** The user has not allowed this app to read messages, or has chosen no app. */
    NO_MESSAGE_ACCESS,

    /** The app that sent the message did not take the answer. */
    NOT_SENT,

    /** Answers to [RemoteCommand.React], besides [DONE] and [LOCKED]. */
    NO_REACTION,
    WAITING,

    /** The user has not allowed this app to look at the phone's screen. */
    NO_SCREEN_ACCESS,

    /** Answers to [RemoteCommand.ReadPage] and to what acts on the page. */
    PAGE,
    NO_PAGE,

    /** Answer to [RemoteCommand.ListSettings] and to [RemoteCommand.ChangeSetting]. */
    SETTINGS,
}

/** Decides the picture on the watch and, for the known apps, how the phone opens them. */
enum class ShortcutKind { YOUTUBE, WEB, DEEZER, CLAUDE, SNCF, APP }

/** A shortcut as the watch sees it. */
data class RemoteShortcut(val id: String, val kind: ShortcutKind, val label: String)

data class RemoteReply(
    val requestId: String,
    val status: RemoteStatus,
    val shortcuts: List<RemoteShortcut> = emptyList(),
    /** A PNG picture in Base64, only with [RemoteStatus.ICON]. */
    val icon: String? = null,
    /** Only with [RemoteStatus.MEDIA] and [RemoteStatus.LAST_VIDEO]. */
    val media: MediaState? = null,
    /** Only with [RemoteStatus.RESULTS]. */
    val results: List<RemoteResult> = emptyList(),
    /** Only with [RemoteStatus.LYRICS]. */
    val lyrics: List<LyricLine> = emptyList(),
    /** Only with [RemoteStatus.CHAPTERS]. */
    val chapters: List<LyricLine> = emptyList(),
    /** Only with [RemoteStatus.QUEUE]. */
    val queue: List<QueueItem> = emptyList(),
    /** Only with [RemoteStatus.SCREEN]. */
    val screen: PhoneScreen? = null,
    /** Only with [RemoteStatus.LINK]. */
    val link: PhoneLink? = null,
    /** Only with [RemoteStatus.RELAY]. */
    val relay: PhoneRelay? = null,
    /** Only with [RemoteStatus.WAY]. */
    val way: PhoneWay? = null,
    /** Only with [RemoteStatus.TICKETS]. */
    val tickets: List<Ticket> = emptyList(),
    /** Only with [RemoteStatus.CHATS]. */
    val chats: List<Chat> = emptyList(),
    /** Only with [RemoteStatus.CHAT]. */
    val chat: Chat? = null,
    /** Only with [RemoteStatus.PAGE]. */
    val page: List<PageRow> = emptyList(),
    /** Only with [RemoteStatus.SETTINGS]: whether each one is on. */
    val settings: Map<PhoneSetting, Boolean> = emptyMap(),
)

/**
 * Messages exchanged over the Wear OS Data Layer by the voice remote. Text lines, first the
 * version, then the request id, then the command or status, then its argument if it has one.
 * Decoding is strict: anything unexpected gives null rather than a repaired message.
 */
object WatchRemoteProtocol {
    const val PATH_COMMAND = "/scrcpy/remote/command"
    const val PATH_REPLY = "/scrcpy/remote/reply"

    /** The phone's tickets, sent to the watch as a reply that nothing asked for. */
    const val PATH_TICKETS = "/scrcpy/remote/tickets"

    /** What plays on the phone, kept up to date on the watch as an answer to [RemoteCommand.GetMedia]. */
    const val PATH_PLAYING = "/scrcpy/remote/playing"

    /** A conversation with a new message in it, then one where only something else has changed. */
    const val PATH_CHAT_NEW = "/scrcpy/remote/chat/new"
    const val PATH_CHAT_CHANGED = "/scrcpy/remote/chat/changed"

    /** The request id of a message that answers no request. */
    const val NO_REQUEST = "0000000000000000"

    const val MAX_QUERY_LENGTH = 200

    /** A request to Claude is longer than a search, and still fits in one message. */
    const val MAX_PROMPT_LENGTH = 1_000
    const val MAX_MESSAGE_LENGTH = 600
    const val MAX_LABEL_LENGTH = 30
    const val MAX_MEDIA_TEXT_LENGTH = 100
    const val MAX_VOLUME_STEPS = 15
    const val MAX_RESULTS = 12
    const val MAX_QUEUE_ITEMS = 30
    const val MAX_LYRIC_LINES = 200
    const val MAX_CHAPTERS = 60
    const val MAX_LYRIC_LENGTH = 120

    /** In Base64; twelve of them still fit in one reply. */
    const val MAX_PICTURE_LENGTH = 4_200

    /** Suggestions are fewer, which leaves room for larger pictures. */
    const val MAX_SUGGESTIONS = 8
    const val MAX_SUGGESTION_PICTURE_LENGTH = 6_800

    /** In Base64. The Data Layer carries messages of up to 100 KB. */
    const val MAX_ICON_LENGTH = 60_000

    /** The watch adds its own playback button, which makes seven around the microphone. */
    const val MAX_SHORTCUTS = 12

    private const val VERSION = "1"
    private const val MAX_HOSTS = 3
    private const val MAX_REQUEST_BYTES = 4096
    /** The Data Layer takes a little more. */
    private const val MAX_REPLY_BYTES = 96 * 1024
    private const val SEARCH_YOUTUBE = "SEARCH_YOUTUBE"
    private const val OPEN_YOUTUBE_SEARCH = "OPEN_YOUTUBE_SEARCH"
    private const val SEARCH_WEB = "SEARCH_WEB"
    private const val SEARCH_DEEZER = "SEARCH_DEEZER"
    private const val OPEN_SHORTCUT = "OPEN_SHORTCUT"
    private const val LIST_SHORTCUTS = "LIST_SHORTCUTS"
    private const val SHORTCUT_ICON = "SHORTCUT_ICON"
    private const val GET_MEDIA = "GET_MEDIA"
    private const val MEDIA = "MEDIA"
    private const val MEDIA_VOLUME = "MEDIA_VOLUME"
    private const val OPEN_RESULT = "OPEN_RESULT"
    private const val ARTIST_PAGE = "ARTIST_PAGE"
    private const val OPEN_MOOD = "OPEN_MOOD"
    private const val GET_LYRICS = "GET_LYRICS"
    private const val SEEK_TO = "SEEK_TO"
    private const val GET_QUEUE = "GET_QUEUE"
    private const val PLAY_QUEUE_ITEM = "PLAY_QUEUE_ITEM"
    private const val GET_CHAPTERS = "GET_CHAPTERS"
    private const val SKIP_AD = "SKIP_AD"
    private const val GET_SUGGESTIONS = "GET_SUGGESTIONS"
    private const val WAKE = "WAKE"
    private const val ON_VIDEO = "ON_VIDEO"
    private const val MORE = "MORE"
    private const val GET_SCREEN = "GET_SCREEN"
    private const val GET_LINK = "GET_LINK"
    private const val GET_RELAY = "GET_RELAY"
    private const val OPEN_WAY = "OPEN_WAY"
    private const val CLOSE_WAY = "CLOSE_WAY"
    private const val HOTSPOT = "HOTSPOT"
    private const val OPEN_DEBUGGING = "OPEN_DEBUGGING"
    private const val LIST_TICKETS = "LIST_TICKETS"
    private const val OPEN_CLAUDE = "OPEN_CLAUDE"
    private const val LIST = "LIST"
    private const val ASK_CLAUDE = "ASK_CLAUDE"
    private const val LIST_CHATS = "LIST_CHATS"
    private const val GET_CHAT = "GET_CHAT"
    private const val CHAT_PICTURE = "CHAT_PICTURE"
    private const val REPLY_TO_CHAT = "REPLY_TO_CHAT"
    private const val REACT = "REACT"
    private const val REACT_LATER = "REACT_LATER"
    private const val CHAT_SEEN = "CHAT_SEEN"
    private const val CHAT_READ = "CHAT_READ"
    private const val OPEN_CHAT = "OPEN_CHAT"
    private const val READ_PAGE = "READ_PAGE"
    private const val SCROLL_PAGE = "SCROLL_PAGE"
    private const val PRESS_ON_PAGE = "PRESS_ON_PAGE"
    private const val PAGE_PICTURE = "PAGE_PICTURE"
    private const val WRITE_ON_PAGE = "WRITE_ON_PAGE"
    private const val CLOSE_PAGE = "CLOSE_PAGE"
    private const val REPORT_PAGE = "REPORT_PAGE"
    private const val LIST_CHAT_APPS = "LIST_CHAT_APPS"
    private const val FIND_CHAT = "FIND_CHAT"
    private const val OPEN_FOUND = "OPEN_FOUND"
    private const val SEND_TO_FOUND = "SEND_TO_FOUND"
    private const val LIST_SETTINGS = "LIST_SETTINGS"
    private const val CHANGE_SETTING = "CHANGE_SETTING"
    private const val UP = "UP"
    private const val DOWN = "DOWN"

    /** The media commands with something to say before the shortcut's id. */
    private val mediaWithValue = setOf(MEDIA, MEDIA_VOLUME, SEEK_TO, PLAY_QUEUE_ITEM)

    private val requestIdPattern = Regex("[0-9a-f]{16}")
    private val shortcutIdPattern = Regex("[a-z0-9_]{1,40}")
    private val iconPattern = Regex("[A-Za-z0-9+/]+={0,2}")
    private val stepsPattern = Regex("-?[1-9][0-9]?")
    private val numberPattern = Regex("-?[0-9]{1,18}")
    private val pixelsPattern = Regex("[1-9][0-9]{1,4}")
    private val addressPattern = Regex("(?:(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(?:\\.(?!$)|$)){4}")
    private val portPattern = Regex("[0-9]{1,5}")
    private val keyPattern = Regex("[0-9a-f]{64}")

    fun isValidShortcutId(id: String): Boolean = shortcutIdPattern.matches(id)

    /** One line of printable text of at most [MAX_QUERY_LENGTH] characters, or null if empty. */
    fun cleanQuery(raw: String): String? = cleanLine(raw, MAX_QUERY_LENGTH)

    /** One line of printable text of at most [MAX_PROMPT_LENGTH] characters, or null if empty. */
    fun cleanPrompt(raw: String): String? = cleanLine(raw, MAX_PROMPT_LENGTH)

    /** One message of a conversation, its line breaks turned into spaces, or null if empty. */
    fun cleanMessage(raw: String): String? = cleanLine(raw, MAX_MESSAGE_LENGTH)

    fun cleanLabel(raw: String): String? = cleanLine(raw, MAX_LABEL_LENGTH)

    /** A title or an artist; empty when the app gives none. */
    fun cleanMediaText(raw: String?): String = raw?.let { cleanLine(it, MAX_MEDIA_TEXT_LENGTH) }.orEmpty()

    fun cleanLyric(raw: String): String = cleanLine(raw, MAX_LYRIC_LENGTH).orEmpty()

    fun encodeRequest(request: RemoteRequest): ByteArray {
        val (name, argument) = when (val command = request.command) {
            is RemoteCommand.SearchYouTube -> SEARCH_YOUTUBE to command.query
            is RemoteCommand.OpenYouTubeSearch -> OPEN_YOUTUBE_SEARCH to command.query
            is RemoteCommand.SearchWeb -> SEARCH_WEB to command.query
            is RemoteCommand.SearchDeezer -> SEARCH_DEEZER to command.query
            is RemoteCommand.OpenShortcut -> OPEN_SHORTCUT to command.id
            RemoteCommand.ListShortcuts -> LIST_SHORTCUTS to null
            is RemoteCommand.ShortcutIcon -> SHORTCUT_ICON to command.id
            is RemoteCommand.GetMedia -> GET_MEDIA to command.shortcut
            is RemoteCommand.Media -> MEDIA to words(command.action.name, command.shortcut)
            is RemoteCommand.MediaVolume -> MEDIA_VOLUME to words(command.steps, command.shortcut)
            is RemoteCommand.SeekTo -> SEEK_TO to words(command.positionMs, command.shortcut)
            is RemoteCommand.GetLyrics -> GET_LYRICS to command.shortcut
            is RemoteCommand.GetChapters -> GET_CHAPTERS to command.shortcut
            is RemoteCommand.GetQueue -> GET_QUEUE to command.shortcut
            is RemoteCommand.PlayQueueItem -> PLAY_QUEUE_ITEM to words(command.id, command.shortcut)
            is RemoteCommand.SkipAd -> SKIP_AD to command.shortcut
            is RemoteCommand.GetSuggestions -> GET_SUGGESTIONS to when {
                command.more -> MORE
                command.page == VideoPage.HOME -> null
                else -> command.page.name
            }
            is RemoteCommand.Wake -> WAKE to command.shortcut
            is RemoteCommand.OnVideo -> ON_VIDEO to words(command.action.name, command.id)
            RemoteCommand.GetScreen -> GET_SCREEN to null
            RemoteCommand.GetLink -> GET_LINK to null
            RemoteCommand.GetRelay -> GET_RELAY to null
            is RemoteCommand.OpenWay -> OPEN_WAY to HOTSPOT.takeIf { command.hotspot }
            RemoteCommand.CloseWay -> CLOSE_WAY to null
            RemoteCommand.OpenDebugging -> OPEN_DEBUGGING to null
            RemoteCommand.ListTickets -> LIST_TICKETS to null
            is RemoteCommand.OpenClaude -> OPEN_CLAUDE to words(command.page.name, LIST.takeIf { command.list })
            is RemoteCommand.AskClaude -> ASK_CLAUDE to "${command.page.name} ${command.text}"
            RemoteCommand.ListChats -> LIST_CHATS to null
            is RemoteCommand.GetChat -> GET_CHAT to command.id
            is RemoteCommand.ChatPicture -> CHAT_PICTURE to "${command.id} ${command.line}"
            is RemoteCommand.ReplyToChat -> REPLY_TO_CHAT to "${command.id} ${command.text}"
            is RemoteCommand.React ->
                (if (command.later) REACT_LATER else REACT) to "${command.id} ${command.line} ${command.reaction.name}"
            is RemoteCommand.ChatSeen -> (if (command.read) CHAT_READ else CHAT_SEEN) to command.id
            is RemoteCommand.OpenChat -> OPEN_CHAT to command.id
            RemoteCommand.ReadPage -> READ_PAGE to null
            is RemoteCommand.ScrollPage -> SCROLL_PAGE to if (command.down) DOWN else UP
            is RemoteCommand.PressOnPage -> PRESS_ON_PAGE to command.row
            is RemoteCommand.PagePicture -> PAGE_PICTURE to command.row
            is RemoteCommand.WriteOnPage -> WRITE_ON_PAGE to command.text
            RemoteCommand.ClosePage -> CLOSE_PAGE to null
            RemoteCommand.ReportPage -> REPORT_PAGE to null
            RemoteCommand.ListChatApps -> LIST_CHAT_APPS to null
            is RemoteCommand.FindChat -> FIND_CHAT to "${command.app} ${command.name}"
            is RemoteCommand.OpenFound -> OPEN_FOUND to command.row
            is RemoteCommand.SendToFound -> SEND_TO_FOUND to command.text
            RemoteCommand.ListSettings -> LIST_SETTINGS to null
            is RemoteCommand.ChangeSetting -> CHANGE_SETTING to "${command.setting.name} ${flag(command.on)}"
            is RemoteCommand.OpenResult -> OPEN_RESULT to "${command.kind.name} ${command.id}"
            is RemoteCommand.ArtistPage -> ARTIST_PAGE to command.id
            is RemoteCommand.OpenMood -> OPEN_MOOD to command.mood.name
        }
        return listOfNotNull(VERSION, request.requestId, name, argument)
            .joinToString("\n")
            .toByteArray(Charsets.UTF_8)
    }

    fun decodeRequest(data: ByteArray): RemoteRequest? {
        val lines = readLines(data, MAX_REQUEST_BYTES) ?: return null
        val requestId = readRequestId(lines) ?: return null
        val name = lines.getOrNull(2) ?: return null
        val argument = lines.getOrNull(3)
        if (lines.size > 4) return null
        val command = when (name) {
            SEARCH_YOUTUBE -> validQuery(argument)?.let(RemoteCommand::SearchYouTube)
            OPEN_YOUTUBE_SEARCH -> validQuery(argument)?.let(RemoteCommand::OpenYouTubeSearch)
            SEARCH_WEB -> validQuery(argument)?.let(RemoteCommand::SearchWeb)
            SEARCH_DEEZER -> validQuery(argument)?.let(RemoteCommand::SearchDeezer)
            OPEN_SHORTCUT -> argument?.takeIf(::isValidShortcutId)?.let(RemoteCommand::OpenShortcut)
            LIST_SHORTCUTS -> if (argument == null) RemoteCommand.ListShortcuts else null
            GET_SUGGESTIONS -> when (argument) {
                null -> RemoteCommand.GetSuggestions()
                MORE -> RemoteCommand.GetSuggestions(more = true)
                else -> VideoPage.entries.firstOrNull { it.name == argument }?.let { RemoteCommand.GetSuggestions(it) }
            }
            WAKE -> argument?.takeIf(::isValidShortcutId)?.let(RemoteCommand::Wake)
            ON_VIDEO -> argument?.let(::parseOnVideo)
            GET_SCREEN -> if (argument == null) RemoteCommand.GetScreen else null
            GET_LINK -> if (argument == null) RemoteCommand.GetLink else null
            GET_RELAY -> if (argument == null) RemoteCommand.GetRelay else null
            OPEN_WAY -> when (argument) {
                null -> RemoteCommand.OpenWay()
                HOTSPOT -> RemoteCommand.OpenWay(hotspot = true)
                else -> null
            }
            CLOSE_WAY -> if (argument == null) RemoteCommand.CloseWay else null
            OPEN_DEBUGGING -> if (argument == null) RemoteCommand.OpenDebugging else null
            LIST_TICKETS -> if (argument == null) RemoteCommand.ListTickets else null
            OPEN_CLAUDE -> claudePage(argument?.removeSuffix(" $LIST"))
                ?.let { RemoteCommand.OpenClaude(it, list = argument.orEmpty().endsWith(" $LIST")) }
            ASK_CLAUDE -> claudePage(argument?.substringBefore(' '))?.let { page ->
                val text = argument.orEmpty().substringAfter(' ', "")
                if (cleanPrompt(text) == text) RemoteCommand.AskClaude(page, text) else null
            }
            LIST_CHATS -> if (argument == null) RemoteCommand.ListChats else null
            GET_CHAT -> argument?.takeIf(Chats::isValidId)?.let(RemoteCommand::GetChat)
            CHAT_SEEN, CHAT_READ ->
                argument?.takeIf(Chats::isValidId)?.let { RemoteCommand.ChatSeen(it, read = name == CHAT_READ) }
            OPEN_CHAT -> argument?.takeIf(Chats::isValidId)?.let(RemoteCommand::OpenChat)
            CHAT_PICTURE, REACT, REACT_LATER -> argument?.let { parseOnMessage(name, it) }
            REPLY_TO_CHAT -> argument?.let(::parseReplyToChat)
            READ_PAGE -> if (argument == null) RemoteCommand.ReadPage else null
            SCROLL_PAGE -> when (argument) {
                UP -> RemoteCommand.ScrollPage(down = false)
                DOWN -> RemoteCommand.ScrollPage(down = true)
                else -> null
            }
            PRESS_ON_PAGE -> argument?.takeIf(Chats::isValidLineId)?.let(RemoteCommand::PressOnPage)
            PAGE_PICTURE -> argument?.takeIf(Chats::isValidLineId)?.let(RemoteCommand::PagePicture)
            WRITE_ON_PAGE -> argument?.takeIf { cleanPrompt(it) == it }?.let(RemoteCommand::WriteOnPage)
            CLOSE_PAGE -> if (argument == null) RemoteCommand.ClosePage else null
            REPORT_PAGE -> if (argument == null) RemoteCommand.ReportPage else null
            LIST_CHAT_APPS -> if (argument == null) RemoteCommand.ListChatApps else null
            FIND_CHAT -> argument?.let(::parseFindChat)
            OPEN_FOUND -> argument?.takeIf(Chats::isValidLineId)?.let(RemoteCommand::OpenFound)
            SEND_TO_FOUND -> argument?.takeIf { cleanPrompt(it) == it }?.let(RemoteCommand::SendToFound)
            LIST_SETTINGS -> if (argument == null) RemoteCommand.ListSettings else null
            CHANGE_SETTING -> argument?.let { parseSetting(it, ' ') }?.let { (setting, on) -> RemoteCommand.ChangeSetting(setting, on) }
            SHORTCUT_ICON -> argument?.takeIf(::isValidShortcutId)?.let(RemoteCommand::ShortcutIcon)
            GET_MEDIA, MEDIA, MEDIA_VOLUME, SEEK_TO, GET_LYRICS, GET_QUEUE, PLAY_QUEUE_ITEM, SKIP_AD, GET_CHAPTERS ->
                parseMediaCommand(name, argument)
            OPEN_RESULT -> argument?.let(::parseOpenResult)
            ARTIST_PAGE -> argument?.takeIf(ResultKind.ARTIST::isValidId)?.let(RemoteCommand::ArtistPage)
            OPEN_MOOD -> DeezerMood.entries.firstOrNull { it.name == argument }?.let(RemoteCommand::OpenMood)
            else -> null
        } ?: return null
        return RemoteRequest(requestId, command)
    }

    private fun parseSetting(text: String, separator: Char): Pair<PhoneSetting, Boolean>? {
        val fields = text.split(separator)
        if (fields.size != 2) return null
        val setting = PhoneSetting.entries.firstOrNull { it.name == fields[0] } ?: return null
        return parseFlag(fields[1])?.let { setting to it }
    }

    private fun claudePage(name: String?): ClaudePage? = ClaudePage.entries.firstOrNull { it.name == name }

    private fun parseOnMessage(name: String, argument: String): RemoteCommand? {
        val fields = argument.split(' ')
        if (fields.size != if (name == CHAT_PICTURE) 2 else 3) return null
        if (!Chats.isValidId(fields[0]) || !Chats.isValidLineId(fields[1])) return null
        if (name == CHAT_PICTURE) return RemoteCommand.ChatPicture(fields[0], fields[1])
        val reaction = Chats.reaction(fields[2]) ?: return null
        return RemoteCommand.React(fields[0], fields[1], reaction, later = name == REACT_LATER)
    }

    private fun parseReplyToChat(argument: String): RemoteCommand? {
        val id = argument.substringBefore(' ')
        val text = argument.substringAfter(' ', "")
        return if (Chats.isValidId(id) && cleanPrompt(text) == text) RemoteCommand.ReplyToChat(id, text) else null
    }

    private fun parseFindChat(argument: String): RemoteCommand? {
        val app = argument.substringBefore(' ')
        val name = argument.substringAfter(' ', "")
        return if (Chats.isValidId(app) && cleanQuery(name) == name) RemoteCommand.FindChat(app, name) else null
    }

    private fun words(value: Any, other: String?): String = if (other == null) "$value" else "$value $other"

    private fun parseOnVideo(argument: String): RemoteCommand? {
        val fields = argument.split(' ')
        val action = VideoAction.entries.firstOrNull { it.name == fields[0] } ?: return null
        return when (fields.size) {
            1 -> RemoteCommand.OnVideo(action)
            2 -> if (action == VideoAction.WATCH_LATER && ResultKind.SUGGESTION.isValidId(fields[1])) {
                RemoteCommand.OnVideo(action, fields[1])
            } else {
                null
            }
            else -> null
        }
    }

    private fun parseMediaCommand(name: String, argument: String?): RemoteCommand? {
        val fields = argument?.split(' ').orEmpty()
        val values = if (name in mediaWithValue) 1 else 0
        if (fields.size !in values..values + 1) return null
        val shortcut = fields.getOrNull(values)
        if (shortcut != null && !isValidShortcutId(shortcut)) return null
        val value = fields.firstOrNull().orEmpty()
        return when (name) {
            GET_MEDIA -> RemoteCommand.GetMedia(shortcut)
            GET_LYRICS -> RemoteCommand.GetLyrics(shortcut)
            GET_QUEUE -> RemoteCommand.GetQueue(shortcut)
            SKIP_AD -> RemoteCommand.SkipAd(shortcut)
            GET_CHAPTERS -> RemoteCommand.GetChapters(shortcut)
            MEDIA -> MediaAction.entries.firstOrNull { it.name == value }?.let { RemoteCommand.Media(it, shortcut) }
            MEDIA_VOLUME -> value.takeIf(stepsPattern::matches)?.toInt()
                ?.takeIf { it in -MAX_VOLUME_STEPS..MAX_VOLUME_STEPS }
                ?.let { RemoteCommand.MediaVolume(it, shortcut) }
            SEEK_TO -> value.takeIf(numberPattern::matches)?.toLong()?.takeIf { it >= 0 }
                ?.let { RemoteCommand.SeekTo(it, shortcut) }
            PLAY_QUEUE_ITEM -> value.takeIf(numberPattern::matches)?.toLong()
                ?.let { RemoteCommand.PlayQueueItem(it, shortcut) }
            else -> null
        }
    }

    /** The id of a message whose command was refused, so the watch can still be answered. */
    fun requestIdOf(data: ByteArray): String? = readLines(data, MAX_REQUEST_BYTES)?.let(::readRequestId)

    fun encodeReply(reply: RemoteReply): ByteArray {
        val rows = when (reply.status) {
            RemoteStatus.SHORTCUTS ->
                reply.shortcuts.take(MAX_SHORTCUTS).map { "${it.id}\t${it.kind.name}\t${it.label}" }
            RemoteStatus.ICON -> listOfNotNull(reply.icon)
            RemoteStatus.MEDIA, RemoteStatus.LAST_VIDEO -> listOfNotNull(reply.media?.let(::formatMedia))
            RemoteStatus.RESULTS -> reply.results.take(MAX_RESULTS).map {
                "${it.kind.name}\t${it.id}\t${cleanMediaText(it.title)}\t${cleanMediaText(it.subtitle)}\t${it.picture.orEmpty()}"
            }
            RemoteStatus.LYRICS -> reply.lyrics.take(MAX_LYRIC_LINES).map(::formatLyric)
            RemoteStatus.CHAPTERS -> reply.chapters.take(MAX_CHAPTERS).map(::formatLyric)
            RemoteStatus.QUEUE -> reply.queue.take(MAX_QUEUE_ITEMS).map {
                "${it.id}\t${flag(it.current)}\t${cleanMediaText(it.title)}\t${cleanMediaText(it.subtitle)}"
            }
            RemoteStatus.TICKETS -> reply.tickets.take(Tickets.MAX_TICKETS).map(Tickets::formatRow)
            RemoteStatus.CHATS -> reply.chats.take(Chats.MAX_CHATS).mapNotNull(Chats::formatSummary)
            RemoteStatus.CHAT -> reply.chat?.let { chat ->
                listOf(Chats.formatHeader(chat)) + chat.lines.takeLast(Chats.MAX_LINES).map(Chats::formatLine)
            }.orEmpty()
            RemoteStatus.PAGE -> reply.page.takeLast(PhonePages.MAX_ROWS).map(PhonePages::format)
            RemoteStatus.SCREEN -> listOfNotNull(reply.screen?.let { "${it.width}\t${it.height}" })
            RemoteStatus.RELAY -> listOfNotNull(reply.relay?.let { "${flag(it.running)}\t${it.secret}" })
            RemoteStatus.WAY -> listOfNotNull(reply.way?.let(::formatWay))
            RemoteStatus.SETTINGS -> reply.settings.map { (setting, on) -> "${setting.name}\t${flag(on)}" }
            RemoteStatus.LINK ->
                listOfNotNull(reply.link?.let { "${it.host}\t${it.port ?: 0}\t${flag(it.wantsSwitch)}" })
            else -> emptyList()
        }
        return (listOf(VERSION, reply.requestId, reply.status.name) + rows)
            .joinToString("\n")
            .toByteArray(Charsets.UTF_8)
    }

    fun decodeReply(data: ByteArray): RemoteReply? {
        val lines = readLines(data, MAX_REPLY_BYTES) ?: return null
        val requestId = readRequestId(lines) ?: return null
        val status = RemoteStatus.entries.firstOrNull { it.name == lines.getOrNull(2) } ?: return null
        val rows = lines.drop(3)
        return when (status) {
            RemoteStatus.SHORTCUTS -> {
                if (rows.size > MAX_SHORTCUTS) return null
                RemoteReply(requestId, status, shortcuts = rows.map { parseShortcut(it) ?: return null })
            }
            RemoteStatus.ICON -> {
                val icon = rows.singleOrNull()?.takeIf { it.length <= MAX_ICON_LENGTH && iconPattern.matches(it) }
                    ?: return null
                RemoteReply(requestId, status, icon = icon)
            }
            RemoteStatus.MEDIA, RemoteStatus.LAST_VIDEO -> {
                val media = rows.singleOrNull()?.let(::parseMedia) ?: return null
                RemoteReply(requestId, status, media = media)
            }
            RemoteStatus.RESULTS -> {
                if (rows.size > MAX_RESULTS) return null
                RemoteReply(requestId, status, results = rows.map { parseResult(it) ?: return null })
            }
            RemoteStatus.LYRICS -> {
                if (rows.size > MAX_LYRIC_LINES) return null
                RemoteReply(requestId, status, lyrics = rows.map { parseLyric(it) ?: return null })
            }
            RemoteStatus.CHAPTERS -> {
                if (rows.size > MAX_CHAPTERS) return null
                RemoteReply(requestId, status, chapters = rows.map { parseLyric(it) ?: return null })
            }
            RemoteStatus.QUEUE -> {
                if (rows.size > MAX_QUEUE_ITEMS) return null
                RemoteReply(requestId, status, queue = rows.map { parseQueueItem(it) ?: return null })
            }
            RemoteStatus.SCREEN -> {
                val screen = rows.singleOrNull()?.let(::parseScreen) ?: return null
                RemoteReply(requestId, status, screen = screen)
            }
            RemoteStatus.TICKETS -> {
                if (rows.size > Tickets.MAX_TICKETS) return null
                RemoteReply(requestId, status, tickets = rows.map { Tickets.parseRow(it) ?: return null })
            }
            RemoteStatus.CHATS -> {
                if (rows.size > Chats.MAX_CHATS) return null
                RemoteReply(requestId, status, chats = rows.map { Chats.parseSummary(it) ?: return null })
            }
            RemoteStatus.CHAT -> RemoteReply(requestId, status, chat = Chats.parseChat(rows) ?: return null)
            RemoteStatus.PAGE -> {
                if (rows.size > PhonePages.MAX_ROWS) return null
                RemoteReply(requestId, status, page = rows.map { PhonePages.parse(it) ?: return null })
            }
            RemoteStatus.RELAY -> {
                val relay = rows.singleOrNull()?.let(::parseRelay) ?: return null
                RemoteReply(requestId, status, relay = relay)
            }
            RemoteStatus.WAY -> {
                val way = rows.singleOrNull()?.let(::parseWay) ?: return null
                RemoteReply(requestId, status, way = way)
            }
            RemoteStatus.SETTINGS -> {
                val settings = rows.map { parseSetting(it, '\t') ?: return null }.toMap()
                if (settings.size != rows.size) null else RemoteReply(requestId, status, settings = settings)
            }
            RemoteStatus.LINK -> {
                val link = rows.singleOrNull()?.let(::parseLink) ?: return null
                RemoteReply(requestId, status, link = link)
            }
            else -> if (rows.isEmpty()) RemoteReply(requestId, status) else null
        }
    }

    private fun formatMedia(media: MediaState): String = listOf(
        cleanMediaText(media.app),
        cleanMediaText(media.title),
        cleanMediaText(media.artist),
        flag(media.playing),
        media.positionMs.coerceAtLeast(0).toString(),
        media.durationMs.coerceAtLeast(0).toString(),
        media.volume.coerceAtLeast(0).toString(),
        media.maxVolume.coerceAtLeast(0).toString(),
        media.actions.joinToString(",") { it.name },
        media.shortcut,
        flag(media.seekable),
        flag(media.hasQueue),
        media.ad.name,
    ).joinToString("\t")

    private fun parseMedia(row: String): MediaState? {
        val fields = row.split('\t')
        if (fields.size != 13) return null
        val texts = fields.take(3)
        if (texts.any { cleanMediaText(it) != it }) return null
        if (fields[9].isNotEmpty() && !isValidShortcutId(fields[9])) return null
        val actions = fields[8].split(',').filter { it.isNotEmpty() }
            .map { name -> MediaAction.entries.firstOrNull { it.name == name } ?: return null }
        return MediaState(
            app = texts[0],
            title = texts[1],
            artist = texts[2],
            playing = parseFlag(fields[3]) ?: return null,
            positionMs = fields[4].toLongOrNull()?.takeIf { it >= 0 } ?: return null,
            durationMs = fields[5].toLongOrNull()?.takeIf { it >= 0 } ?: return null,
            volume = fields[6].toIntOrNull()?.takeIf { it >= 0 } ?: return null,
            maxVolume = fields[7].toIntOrNull()?.takeIf { it >= 0 } ?: return null,
            actions = actions.toSet(),
            shortcut = fields[9],
            seekable = parseFlag(fields[10]) ?: return null,
            hasQueue = parseFlag(fields[11]) ?: return null,
            ad = AdState.entries.firstOrNull { it.name == fields[12] } ?: return null,
        )
    }

    private fun flag(value: Boolean): String = if (value) "1" else "0"

    private fun parseFlag(field: String): Boolean? = when (field) {
        "1" -> true
        "0" -> false
        else -> null
    }

    private fun parseScreen(row: String): PhoneScreen? {
        val fields = row.split('\t')
        if (fields.size != 2 || !fields.all(pixelsPattern::matches)) return null
        return PhoneScreen(fields[0].toInt(), fields[1].toInt())
    }

    private fun parseLink(row: String): PhoneLink? {
        val fields = row.split('\t')
        if (fields.size != 3 || !addressPattern.matches(fields[0]) || !portPattern.matches(fields[1])) return null
        val port = fields[1].toInt().takeIf { it <= 65_535 } ?: return null
        return PhoneLink(fields[0], port.takeIf { it > 0 }, parseFlag(fields[2]) ?: return null)
    }

    private fun parseRelay(row: String): PhoneRelay? {
        val fields = row.split('\t')
        if (fields.size != 2 || !Relay.isSecret(fields[1])) return null
        return PhoneRelay(parseFlag(fields[0]) ?: return null, fields[1])
    }

    private fun formatWay(way: PhoneWay): String =
        "${way.hosts.take(MAX_HOSTS).joinToString(",")}\t${way.port}\t${way.secret}\t${way.fingerprint}\t${flag(way.hotspot)}"

    private fun parseWay(row: String): PhoneWay? {
        val fields = row.split('\t')
        if (fields.size != 5 || !keyPattern.matches(fields[2]) || !keyPattern.matches(fields[3])) return null
        val hosts = fields[0].split(',')
        if (hosts.size > MAX_HOSTS || !hosts.all(addressPattern::matches) || !portPattern.matches(fields[1])) return null
        val port = fields[1].toInt().takeIf { it in 1..65_535 } ?: return null
        return PhoneWay(hosts, port, fields[2], fields[3], parseFlag(fields[4]) ?: return null)
    }

    fun maxPictureLength(kind: ResultKind): Int =
        if (kind == ResultKind.SUGGESTION) MAX_SUGGESTION_PICTURE_LENGTH else MAX_PICTURE_LENGTH

    private fun parseQueueItem(row: String): QueueItem? {
        val fields = row.split('\t')
        if (fields.size != 4) return null
        val (id, current, title, subtitle) = fields
        if (!numberPattern.matches(id) || title.isEmpty()) return null
        if (cleanMediaText(title) != title || cleanMediaText(subtitle) != subtitle) return null
        return QueueItem(id.toLong(), title, subtitle, parseFlag(current) ?: return null)
    }

    private fun parseOpenResult(argument: String): RemoteCommand? {
        val fields = argument.split(' ')
        if (fields.size != 2) return null
        val kind = ResultKind.entries.firstOrNull { it.name == fields[0] } ?: return null
        return if (kind.isValidId(fields[1])) RemoteCommand.OpenResult(kind, fields[1]) else null
    }

    private fun parseResult(row: String): RemoteResult? {
        val fields = row.split('\t')
        if (fields.size != 5) return null
        val (kindName, id, title, subtitle, picture) = fields
        val kind = ResultKind.entries.firstOrNull { it.name == kindName } ?: return null
        if (!kind.isValidId(id) || title.isEmpty()) return null
        if (cleanMediaText(title) != title || cleanMediaText(subtitle) != subtitle) return null
        if (picture.isNotEmpty() && (picture.length > maxPictureLength(kind) || !iconPattern.matches(picture))) return null
        return RemoteResult(kind, id, title, subtitle, picture.ifEmpty { null })
    }

    private fun formatLyric(line: LyricLine): String = "${line.atMs}\t${cleanLyric(line.text)}"

    private fun parseLyric(row: String): LyricLine? {
        val fields = row.split('\t')
        if (fields.size != 2 || cleanLyric(fields[1]) != fields[1]) return null
        return LyricLine(fields[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null, fields[1])
    }

    private fun parseShortcut(row: String): RemoteShortcut? {
        val fields = row.split('\t')
        if (fields.size != 3) return null
        val (id, kindName, label) = fields
        val kind = ShortcutKind.entries.firstOrNull { it.name == kindName } ?: return null
        if (!isValidShortcutId(id) || cleanLabel(label) != label) return null
        return RemoteShortcut(id, kind, label)
    }

    private fun validQuery(argument: String?): String? = argument?.takeIf { cleanQuery(it) == it }

    private fun readRequestId(lines: List<String>): String? =
        if (lines.first() != VERSION) null else lines.getOrNull(1)?.takeIf(requestIdPattern::matches)

    private fun readLines(data: ByteArray, maxBytes: Int): List<String>? {
        if (data.isEmpty() || data.size > maxBytes) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data))
                .toString()
                .split('\n')
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun cleanLine(raw: String, maxLength: Int): String? {
        val printable = buildString(raw.length) {
            var index = 0
            while (index < raw.length) {
                val codePoint = raw.codePointAt(index)
                index += Character.charCount(codePoint)
                when (Character.getType(codePoint).toByte()) {
                    // Half of a surrogate pair cannot be encoded.
                    Character.SURROGATE -> Unit
                    Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> append(' ')
                    else -> appendCodePoint(codePoint)
                }
            }
        }
        val line = printable.replace(Regex("\\s+"), " ").trim()
        val end = if (line.length <= maxLength) {
            line.length
        } else if (Character.isHighSurrogate(line[maxLength - 1])) {
            maxLength - 1
        } else {
            maxLength
        }
        return line.substring(0, end).trim().ifEmpty { null }
    }
}

/** Addresses opened for a search. The query only ever travels percent-encoded. */
object WatchSearchUrls {
    fun youTube(query: String): String = "https://www.youtube.com/results?search_query=${encode(query)}"

    /** Claude's app fills a new session of Claude Code with the text, and waits for the user to send it. */
    fun claudeCode(text: String): String = "https://claude.ai/code/new?q=${encode(text)}"

    fun claudeChat(text: String): String = "https://claude.ai/new?q=${encode(text)}"

    fun web(query: String): String = "https://www.google.com/search?q=${encode(query)}"

    /** Deezer's public catalogue, answered in JSON and read by [CatalogueAnswers]. */
    fun deezerCatalogue(kind: ResultKind, query: String, limit: Int): String {
        val path = if (kind == ResultKind.TRACK) "" else "/${kind.name.lowercase(Locale.ROOT)}"
        return "https://api.deezer.com/search$path?limit=$limit&q=${encode(query)}"
    }

    fun deezerArtistTracks(id: String, limit: Int): String = "https://api.deezer.com/artist/$id/top?limit=$limit"

    fun deezerArtistAlbums(id: String, limit: Int): String = "https://api.deezer.com/artist/$id/albums?limit=$limit"

    /** YouTube's official search. The user's key travels in a header, not in the address. */
    fun youTubeCatalogue(query: String): String =
        "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video" +
            "&maxResults=${WatchRemoteProtocol.MAX_RESULTS}&q=${encode(query)}"

    /** The descriptions and lengths of the videos with these [ids]. */
    fun youTubeVideos(ids: List<String>): String =
        "https://www.googleapis.com/youtube/v3/videos?part=snippet,contentDetails&id=${ids.joinToString(",")}"

    /** LRCLIB, an open lyrics database. The length keeps it from answering with another version. */
    fun lyrics(title: String, artist: String, album: String?, seconds: Long): String =
        "https://lrclib.net/api/get?track_name=${encode(title)}&artist_name=${encode(artist)}&duration=$seconds" +
            album?.let { "&album_name=${encode(it)}" }.orEmpty()

    // URLEncoder writes a space as "+", which only means a space in a query string.
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
