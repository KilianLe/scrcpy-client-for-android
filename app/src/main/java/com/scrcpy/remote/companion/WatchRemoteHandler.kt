package com.scrcpy.remote.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.scrcpy.remote.R
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.CatalogueAnswers
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.PhoneRelay
import com.scrcpy.remote.watch.PhoneScreen
import com.scrcpy.remote.watch.PhoneSetting
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.ResultLinks
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.WatchSearchUrls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** What a command opens on this phone, best choice first. Empty when nothing here can open it. */
internal object RemoteIntents {
    private const val CLAUDE_CODE_URL = "https://claude.ai/code"
    private const val CLAUDE_CODE_LINK = "claude://code"
    private const val WEB_HOME_URL = "https://www.google.com/"

    fun forCommand(context: Context, command: RemoteCommand): List<Intent> {
        val candidates: List<Intent?> = when (command) {
            is RemoteCommand.SearchYouTube -> youTubeSearch(command.query)
            is RemoteCommand.OpenYouTubeSearch -> youTubeSearch(command.query)
            RemoteCommand.GetScreen -> listOf(launcher(context, StoredShortcuts.YOUTUBE_PACKAGE))
            is RemoteCommand.SearchWeb -> listOf(view(WatchSearchUrls.web(command.query), null))
            // Deezer's app has no link for a search: this is only for when its catalogue is out of reach.
            is RemoteCommand.SearchDeezer -> listOf(launcher(context, StoredShortcuts.DEEZER_PACKAGE))
            is RemoteCommand.OpenResult -> {
                when (command.kind) {
                    ResultKind.VIDEO -> ResultLinks.video(command.id, LastVideo.startOf(command.id))
                        .let { listOf(view(it, StoredShortcuts.YOUTUBE_PACKAGE), view(it, null)) }
                    // Back to the list it was read from.
                    ResultKind.SUGGESTION -> listOf(launcher(context, StoredShortcuts.YOUTUBE_PACKAGE))
                    else -> deezer(
                        context, ResultLinks.app(command.kind, command.id), ResultLinks.web(command.kind, command.id),
                    )
                }
            }
            is RemoteCommand.GetSuggestions -> listOf(
                // The launcher shows YouTube as it was left, with the video and what is under it.
                ResultLinks.youTubePage(command.page)?.let { view(it, StoredShortcuts.YOUTUBE_PACKAGE) },
                launcher(context, StoredShortcuts.YOUTUBE_PACKAGE),
            )
            is RemoteCommand.OpenMood -> deezer(context, ResultLinks.app(command.mood), ResultLinks.web(command.mood))
            is RemoteCommand.OpenShortcut -> forShortcut(context, command.id)
            RemoteCommand.OpenDebugging -> listOf(DebugLink.settings())
            is RemoteCommand.OpenClaude -> listOf(
                if (command.page == ClaudePage.CODE) view(CLAUDE_CODE_URL, StoredShortcuts.CLAUDE_PACKAGE) else null,
                if (command.page == ClaudePage.CODE) view(CLAUDE_CODE_LINK, StoredShortcuts.CLAUDE_PACKAGE) else null,
                launcher(context, StoredShortcuts.CLAUDE_PACKAGE),
            )
            // Only for when the notification that leads to the conversation is of no use any more.
            is RemoteCommand.OpenChat -> listOf(MessageBook.packageOf(command.id)?.let { launcher(context, it) })
            // On its home page, whatever was left open: that is where its search is.
            is RemoteCommand.FindChat -> listOf(
                ChatFinder.packageOf(context, command.app)?.let { launcher(context, it) }?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            is RemoteCommand.AskClaude -> when (command.page) {
                ClaudePage.CODE -> WatchSearchUrls.claudeCode(command.text)
                    .let { listOf(view(it, StoredShortcuts.CLAUDE_PACKAGE), view(it, null)) }
                ClaudePage.CHAT -> WatchSearchUrls.claudeChat(command.text)
                    .let { listOf(shareWithClaude(command.text), view(it, StoredShortcuts.CLAUDE_PACKAGE), view(it, null)) }
            }
            else -> emptyList()
        }
        return candidates.filterNotNull().filter { it.resolveActivity(context.packageManager) != null }
    }

    fun label(context: Context, command: RemoteCommand): String = when (command) {
        is RemoteCommand.SearchYouTube, is RemoteCommand.OpenYouTubeSearch, is RemoteCommand.GetSuggestions -> "YouTube"
        is RemoteCommand.SearchDeezer, is RemoteCommand.OpenMood -> "Deezer"
        is RemoteCommand.OpenResult -> if (command.kind.isVideo) "YouTube" else "Deezer"
        is RemoteCommand.SearchWeb -> context.getString(R.string.watch_remote_web)
        is RemoteCommand.OpenShortcut ->
            RemoteShortcutStore(context).load().firstOrNull { it.id == command.id }?.label.orEmpty()
        RemoteCommand.OpenDebugging -> context.getString(R.string.watch_remote_settings)
        is RemoteCommand.OpenClaude, is RemoteCommand.AskClaude -> "Claude"
        is RemoteCommand.OpenChat -> MessageBook.chat(command.id)?.app.orEmpty()
        is RemoteCommand.FindChat -> ChatFinder.packageOf(context, command.app)?.let { MessageBook.appName(context, it) }.orEmpty()
        else -> ""
    }

    /** Null when the user has not chosen one: Android then answers with its own list of browsers. */
    fun browserPackage(context: Context): String? =
        view(WEB_HOME_URL, null).resolveActivity(context.packageManager)?.packageName?.takeIf { it != "android" }

    private fun youTubeSearch(query: String): List<Intent> {
        val url = WatchSearchUrls.youTube(query)
        return listOf(view(url, StoredShortcuts.YOUTUBE_PACKAGE), view(url, null))
    }

    private fun deezer(context: Context, appUrl: String, webUrl: String): List<Intent?> = listOf(
        view(appUrl, StoredShortcuts.DEEZER_PACKAGE),
        view(webUrl, StoredShortcuts.DEEZER_PACKAGE),
        launcher(context, StoredShortcuts.DEEZER_PACKAGE),
    )

    private fun forShortcut(context: Context, id: String): List<Intent?> {
        val shortcut = RemoteShortcutStore(context).load().firstOrNull { it.id == id } ?: return emptyList()
        val packageName = shortcut.packageName ?: return listOf(view(WEB_HOME_URL, null))
        val launcher = launcher(context, packageName)
        return if (shortcut.kind == ShortcutKind.CLAUDE) {
            listOf(view(CLAUDE_CODE_URL, packageName), launcher)
        } else {
            listOf(launcher)
        }
    }

    /** Opens a new conversation with the text in it, as sharing from any app does. */
    private fun shareWithClaude(text: String): Intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
        .setPackage(StoredShortcuts.CLAUDE_PACKAGE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun view(url: String, packageName: String?): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .setPackage(packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun launcher(context: Context, packageName: String): Intent? =
        context.packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Answers the watch's voice remote. Needs neither Watch Host, Shizuku nor root. */
internal object WatchRemoteHandler {
    private const val TAG = "WatchRemote"
    private const val CHANNEL_ID = "watch-remote"
    private const val NOTIFICATION_ID = 102

    /** Longer than [RemoteLaunchActivity] waits before it reports a locked phone. */
    private const val LAUNCH_TIMEOUT_MS = 4_000L

    /** For YouTube to show the page it was asked for instead of the one before. */
    private const val PAGE_MS = 800L

    /** For a video that is on the screen already. */
    private const val QUICK_START_MS = 2_000L

    /** With the time to open YouTube, less than the watch waits for an answer. */
    private const val PLAY_TIMEOUT_MS = 10_000L

    /** Leaves the time to open the video, then to see it start. */
    private const val FIND_TIMEOUT_MS = 4_000L

    /** Buttons may be looked for on two pages, then in YouTube's lists. */
    private const val BUTTON_TIMEOUT_MS = 12_000L

    private val pending = ConcurrentHashMap<String, CompletableDeferred<RemoteStatus>>()

    /** The reply to send back, or null for a message that cannot even be answered. */
    suspend fun handle(context: Context, data: ByteArray): RemoteReply? {
        val request = WatchRemoteProtocol.decodeRequest(data)
            ?: return WatchRemoteProtocol.requestIdOf(data)?.let { RemoteReply(it, RemoteStatus.INVALID) }
        when (val command = request.command) {
            RemoteCommand.ListShortcuts -> {
                val shortcuts = RemoteShortcutStore(context).load().map { it.toRemote() }
                return RemoteReply(request.requestId, RemoteStatus.SHORTCUTS, shortcuts)
            }
            is RemoteCommand.ShortcutIcon -> {
                val icon = RemoteShortcutStore(context).load().firstOrNull { it.id == command.id }
                    ?.let { ShortcutIcons.base64Png(context, it) }
                    ?: return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
                return RemoteReply(request.requestId, RemoteStatus.ICON, icon = icon)
            }
            is RemoteCommand.OnVideo -> {
                val status = withTimeoutOrNull(BUTTON_TIMEOUT_MS) { onVideo(context, request, command) }
                return RemoteReply(request.requestId, status ?: RemoteStatus.NO_BUTTON)
            }
            RemoteCommand.GetRelay -> {
                val secret = RemoteShortcutStore(context).relaySecret
                    ?: return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
                val relay = PhoneRelay(RelayLink.isRunning(context), secret)
                return RemoteReply(request.requestId, RemoteStatus.RELAY, relay = relay)
            }
            is RemoteCommand.OpenWay -> return ScreenGate.open(context, request.requestId, command.hotspot)
            RemoteCommand.CloseWay -> {
                ScreenGate.close(context)
                return RemoteReply(request.requestId, RemoteStatus.DONE)
            }
            RemoteCommand.ListSettings, is RemoteCommand.ChangeSetting -> {
                val store = RemoteShortcutStore(context)
                if (command is RemoteCommand.ChangeSetting) store.change(command.setting, command.on)
                val settings = PhoneSetting.entries.associateWith(store::isOn)
                return RemoteReply(request.requestId, RemoteStatus.SETTINGS, settings = settings)
            }
            is RemoteCommand.Wake -> return wake(context, request, command.shortcut)
            is RemoteCommand.Media -> {
                if (MediaRemote.startsYouTube(context, command)) return resume(context, request, command)
                return MediaRemote.handle(context, request.requestId, command)
            }
            is RemoteCommand.GetMedia, is RemoteCommand.MediaVolume, is RemoteCommand.SeekTo,
            is RemoteCommand.GetLyrics, is RemoteCommand.GetQueue, is RemoteCommand.PlayQueueItem,
            is RemoteCommand.SkipAd, is RemoteCommand.GetChapters ->
                return MediaRemote.handle(context, request.requestId, command)
            is RemoteCommand.ArtistPage -> {
                val results = SearchCatalogue.artist(command.id)
                    ?: return RemoteReply(request.requestId, RemoteStatus.ERROR)
                return resultsReply(request, results)
            }
            RemoteCommand.GetScreen -> {
                // In a small window, YouTube is not where the watch is going to look.
                if (!YouTubeScreen.isInFront && Settings.canDrawOverlays(context)) open(context, request)
                val screen = screenOf(context) ?: return RemoteReply(request.requestId, RemoteStatus.ERROR)
                return RemoteReply(request.requestId, RemoteStatus.SCREEN, screen = screen)
            }
            RemoteCommand.ListTickets ->
                return RemoteReply(request.requestId, RemoteStatus.TICKETS, tickets = TicketStore(context).load())
            RemoteCommand.GetLink -> return DebugLink.find(context, request.requestId)
            RemoteCommand.ListChats, is RemoteCommand.GetChat, is RemoteCommand.ChatPicture,
            is RemoteCommand.ReplyToChat, is RemoteCommand.React, is RemoteCommand.ChatSeen,
            RemoteCommand.ReadPage, is RemoteCommand.ScrollPage, is RemoteCommand.PressOnPage,
            is RemoteCommand.PagePicture, is RemoteCommand.WriteOnPage, RemoteCommand.ClosePage, RemoteCommand.ReportPage,
            RemoteCommand.ListChatApps, is RemoteCommand.FindChat, is RemoteCommand.OpenFound, is RemoteCommand.SendToFound,
            -> return ChatHandler.handle(context, request)
            is RemoteCommand.OpenChat -> ChatHandler.handle(context, request)?.let { return it }
            is RemoteCommand.OpenClaude, is RemoteCommand.AskClaude, RemoteCommand.OpenDebugging, is RemoteCommand.GetSuggestions,
            is RemoteCommand.SearchYouTube, is RemoteCommand.OpenYouTubeSearch,
            is RemoteCommand.SearchWeb, is RemoteCommand.SearchDeezer, is RemoteCommand.OpenShortcut,
            is RemoteCommand.OpenResult, is RemoteCommand.OpenMood -> Unit
        }
        if (RemoteIntents.forCommand(context, request.command).isEmpty()) {
            return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
        }
        val command = request.command
        if (command is RemoteCommand.GetSuggestions) return suggestions(context, request, command.more)
        if (command is RemoteCommand.OpenResult && command.kind == ResultKind.SUGGESTION) {
            val status = withTimeoutOrNull(PLAY_TIMEOUT_MS) { playSuggestion(context, request, command.id) }
            return RemoteReply(request.requestId, status ?: RemoteStatus.ERROR)
        }
        if (command is RemoteCommand.OpenResult && command.kind == ResultKind.VIDEO) {
            SearchCatalogue.lastVideoId = command.id
            // Chosen in a list, it starts from the beginning.
            LastVideo.forgetStart()
        }
        search(context, command)?.let { return resultsReply(request, it) }
        val opened = open(context, request)
        if (command is RemoteCommand.OpenClaude && command.list && opened == RemoteStatus.OPENED) ClaudeScreen.showList(command.page)
        return RemoteReply(request.requestId, opened)
    }

    /** An error tells the watch to show YouTube's own screen instead. */
    private suspend fun suggestions(context: Context, request: RemoteRequest, more: Boolean): RemoteReply {
        if (!YouTubeScreen.isReadable) return RemoteReply(request.requestId, RemoteStatus.ERROR)
        if (!more) {
            val opened = open(context, request)
            if (opened != RemoteStatus.OPENED) return RemoteReply(request.requestId, opened)
            delay(PAGE_MS)
        }
        return resultsReply(request, YouTubeScreen.suggestions(more))
    }

    private suspend fun onVideo(context: Context, request: RemoteRequest, command: RemoteCommand.OnVideo): RemoteStatus {
        if (!YouTubeScreen.isReadable) return RemoteStatus.ERROR
        val id = command.id
        val done = if (id != null) {
            YouTubeScreen.stillShows(id) && YouTubeScreen.saveForLater(id)
        } else {
            if (!YouTubeScreen.isInFront) {
                val shortcut = MediaRemote.youTubeShortcut(context) ?: return RemoteStatus.NOT_FOUND
                val opened = open(context, request.copy(command = RemoteCommand.OpenShortcut(shortcut)))
                if (opened != RemoteStatus.OPENED) return opened
                delay(PAGE_MS)
            }
            if (!YouTubeScreen.showsVideo() && MediaRemote.showYouTubeVideo(context)) delay(PAGE_MS)
            YouTubeScreen.onCurrentVideo(command.action)
        }
        return if (done) RemoteStatus.DONE else RemoteStatus.NO_BUTTON
    }

    /** Answers as [RemoteCommand.GetMedia] does, or tells why the app could not be shown. */
    private suspend fun wake(context: Context, request: RemoteRequest, shortcut: String): RemoteReply {
        val awake = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        if (!awake && !MediaRemote.isPlaying(context, shortcut)) {
            val opened = open(context, request.copy(command = RemoteCommand.OpenShortcut(shortcut)))
            if (opened != RemoteStatus.OPENED) return RemoteReply(request.requestId, opened)
            delay(PAGE_MS)
        }
        return MediaRemote.handle(context, request.requestId, RemoteCommand.GetMedia(shortcut))
    }

    /** YouTube only plays on a screen that is on: it is shown as it was left, then started. */
    private suspend fun resume(context: Context, request: RemoteRequest, command: RemoteCommand.Media): RemoteReply {
        val shortcut = MediaRemote.youTubeShortcut(context) ?: return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
        val now = RemoteCommand.GetMedia(command.shortcut)
        if (!MediaRemote.needsScreen(context)) {
            val reply = MediaRemote.handle(context, request.requestId, command)
            if (MediaRemote.awaitYouTube(context, QUICK_START_MS)) return MediaRemote.handle(context, request.requestId, now)
            if (reply.status == RemoteStatus.NO_MEDIA_ACCESS) return reply
        }
        val left = LastVideo.load(context)
        if (left == null || MediaRemote.hasYouTubeVideo(context)) {
            val opened = open(context, request.copy(command = RemoteCommand.OpenShortcut(shortcut)))
            if (opened != RemoteStatus.OPENED) return RemoteReply(request.requestId, opened)
            if (MediaRemote.startYouTube(context)) return MediaRemote.handle(context, request.requestId, now)
        }
        // YouTube may still name a video that it has closed.
        if (left == null) return MediaRemote.handle(context, request.requestId, now)
        return openAgain(context, request, left, shortcut)
    }

    /** YouTube has closed the video, and never told its address: its title finds it again. */
    private suspend fun openAgain(context: Context, request: RemoteRequest, left: MediaState, shortcut: String): RemoteReply {
        val store = RemoteShortcutStore(context)
        val video = RemoteResult(ResultKind.VIDEO, "", left.title, left.artist)
        val id = store.youTubeKey?.let { key -> withTimeoutOrNull(FIND_TIMEOUT_MS) { SearchCatalogue.videoCalled(video, key, store) } }
        if (id == null) {
            val query = WatchRemoteProtocol.cleanQuery(left.title) ?: return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
            val opened = open(context, request.copy(command = RemoteCommand.OpenYouTubeSearch(query)))
            if (opened != RemoteStatus.OPENED || !playFound(left)) return RemoteReply(request.requestId, opened)
            val isOn = MediaRemote.awaitYouTube(context) && YouTubeScreen.ad() == AdState.NONE
            val start = left.positionMs.takeIf { isOn && it > 0 }
            val then = start?.let { RemoteCommand.SeekTo(it, shortcut) } ?: RemoteCommand.GetMedia(shortcut)
            return MediaRemote.handle(context, request.requestId, then)
        }
        SearchCatalogue.lastVideoId = id
        LastVideo.startAt(id, left.positionMs)
        val opened = open(context, request.copy(command = RemoteCommand.OpenResult(ResultKind.VIDEO, id)))
        if (opened != RemoteStatus.OPENED) return RemoteReply(request.requestId, opened)
        // A phone that was asleep may show the video without starting it.
        if (!MediaRemote.awaitYouTube(context)) MediaRemote.startYouTube(context)
        return MediaRemote.handle(context, request.requestId, RemoteCommand.GetMedia(shortcut))
    }

    /** Chooses the video in the search that YouTube shows, as a finger would. */
    private suspend fun playFound(left: MediaState): Boolean {
        if (!YouTubeScreen.isReadable) return false
        delay(PAGE_MS)
        val video = YouTubeScreen.suggestions(more = false).firstOrNull { CatalogueAnswers.isCalled(it.title, left.title) }
        return video != null && YouTubeScreen.play(video.id)
    }

    private suspend fun playSuggestion(context: Context, request: RemoteRequest, id: String): RemoteStatus {
        if (YouTubeScreen.stillShows(id) && YouTubeScreen.play(id)) return RemoteStatus.OPENED
        // Most often, another video of the list was opened since: its title finds this one again.
        val video = YouTubeScreen.knownVideo(id) ?: return RemoteStatus.ERROR
        val store = RemoteShortcutStore(context)
        val found = store.youTubeKey?.let { SearchCatalogue.videoCalled(video, it, store) }
        if (found != null) SearchCatalogue.lastVideoId = found
        val command = if (found == null) {
            RemoteCommand.OpenYouTubeSearch(video.title)
        } else {
            RemoteCommand.OpenResult(ResultKind.VIDEO, found)
        }
        return open(context, request.copy(command = command))
    }

    private fun screenOf(context: Context): PhoneScreen? {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return null
        val size = Point()
        // Its replacement needs a screen of this app's own.
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return PhoneScreen(size.x, size.y)
    }

    /** Null when the watch cannot be given a choice: the search is then opened on the phone. */
    private suspend fun search(context: Context, command: RemoteCommand): List<RemoteResult>? = when (command) {
        is RemoteCommand.SearchDeezer -> SearchCatalogue.deezer(command.query)
        is RemoteCommand.SearchYouTube -> {
            val store = RemoteShortcutStore(context)
            store.youTubeKey?.let { SearchCatalogue.youTube(command.query, it, store) }
        }
        else -> null
    }

    private fun resultsReply(request: RemoteRequest, results: List<RemoteResult>) = RemoteReply(
        requestId = request.requestId,
        status = if (results.isEmpty()) RemoteStatus.NO_RESULTS else RemoteStatus.RESULTS,
        results = results,
    )

    /** Called by [RemoteLaunchActivity]; only the first result of a request counts. */
    fun report(requestId: String, status: RemoteStatus) {
        pending[requestId]?.complete(status)
    }

    fun dismissNotification(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    /** Shows on the phone what [request] asks for, through [RemoteLaunchActivity]. */
    suspend fun open(context: Context, request: RemoteRequest): RemoteStatus {
        // Android lets an app in the background open a screen only with the overlay permission.
        if (!Settings.canDrawOverlays(context)) return askForTap(context, request)
        val result = CompletableDeferred<RemoteStatus>()
        pending[request.requestId] = result
        YouTubeAccessService.current?.onOpening(RemoteLaunchActivity.takesThePlace(request.command))
        try {
            try {
                context.startActivity(RemoteLaunchActivity.intent(context, request))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the launch screen", e)
                return askForTap(context, request)
            }
            // Android refuses a background start without an error, so silence means refused.
            return withTimeoutOrNull(LAUNCH_TIMEOUT_MS) { result.await() } ?: askForTap(context, request)
        } finally {
            pending.remove(request.requestId)
        }
    }

    private fun askForTap(context: Context, request: RemoteRequest): RemoteStatus {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return RemoteStatus.NO_PERMISSION
        }
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.watch_remote_title),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            RemoteLaunchActivity.intent(context, request),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val label = RemoteIntents.label(context, request.command)
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(com.scrcpy.remote.core.R.drawable.ic_notification_session)
                .setContentTitle(context.getString(R.string.watch_remote_title))
                .setContentText(context.getString(R.string.watch_remote_tap_to_open, label))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build(),
        )
        return RemoteStatus.NEEDS_TAP
    }
}
