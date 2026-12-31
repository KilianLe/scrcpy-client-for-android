package com.scrcpy.remote.companion

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.QueueItem
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.delay

/** Shows and controls whatever is playing on this phone, through Android's media sessions. */
internal object MediaRemote {
    private const val TAG = "MediaRemote"
    private const val SEEK_STEP_MS = 10_000L

    /** Apps announce their new state a moment after they obey. */
    private const val SETTLE_MS = 350L

    private const val START_MS = 5_000L
    private const val START_POLL_MS = 600L

    /** Android only names it in its support library. */
    private const val METADATA_KEY_ADVERTISEMENT = "android.media.metadata.ADVERTISEMENT"

    fun hasAccess(context: Context): Boolean =
        ListenerAccess.isOn(context, RemoteMediaAccessService::class.java)

    suspend fun handle(context: Context, requestId: String, command: RemoteCommand): RemoteReply {
        if (!hasAccess(context)) return RemoteReply(requestId, RemoteStatus.NO_MEDIA_ACCESS)
        return try {
            val target = findController(context, shortcutOf(command))
            if (command is RemoteCommand.SkipAd) {
                YouTubeScreen.skipAd()
                delay(SETTLE_MS)
            }
            if (command is RemoteCommand.GetLyrics) return lyrics(requestId, target)
            if (command is RemoteCommand.GetQueue) return queue(requestId, target)
            if (command is RemoteCommand.GetChapters) return chapters(context, requestId, target)
            if (target != null && command !is RemoteCommand.GetMedia && command !is RemoteCommand.SkipAd) {
                when (command) {
                    is RemoteCommand.Media -> act(target, command.action)
                    is RemoteCommand.MediaVolume -> changeVolume(target, command.steps)
                    is RemoteCommand.SeekTo -> seekTo(target, command.positionMs)
                    is RemoteCommand.PlayQueueItem -> playQueueItem(target, command.id)
                    else -> Unit
                }
                delay(SETTLE_MS)
            }
            val media = if (target != null) shown(context, target) else adAlone(context, shortcutOf(command))
            if (media != null) return RemoteReply(requestId, RemoteStatus.MEDIA, media = media)
            val last = shortcutOf(command)?.takeIf { it == youTubeShortcut(context) }?.let { LastVideo.load(context) }
            if (last == null) {
                RemoteReply(requestId, RemoteStatus.NO_MEDIA)
            } else {
                RemoteReply(requestId, RemoteStatus.LAST_VIDEO, media = last)
            }
        } catch (_: SecurityException) {
            RemoteReply(requestId, RemoteStatus.NO_MEDIA_ACCESS)
        }
    }

    fun forFace(context: Context): MediaState? {
        if (!hasAccess(context)) return null
        return try {
            findController(context, null)?.let { shown(context, it) }?.forFace()
        } catch (e: SecurityException) {
            Log.w(TAG, "What plays cannot be read", e)
            null
        }
    }

    /** Whether YouTube itself still has a video to go on with. Also remembers which one, for later. */
    fun hasYouTubeVideo(context: Context): Boolean {
        if (!hasAccess(context)) return false
        val shortcut = youTubeShortcut(context) ?: return false
        return try {
            findController(context, shortcut)?.let { shown(context, it) } != null
        } catch (e: SecurityException) {
            Log.w(TAG, "YouTube's video cannot be read", e)
            false
        }
    }

    /** YouTube starts by itself the video it was given: pressing its button would stop it. */
    suspend fun awaitYouTube(context: Context, forMs: Long = START_MS): Boolean {
        val shortcut = youTubeShortcut(context) ?: return false
        val end = SystemClock.elapsedRealtime() + forMs
        while (SystemClock.elapsedRealtime() < end) {
            delay(START_POLL_MS)
            if (isPlaying(context, shortcut) || YouTubeScreen.ad() != AdState.NONE) return true
        }
        return false
    }

    /** Opens the page of the video in YouTube, which may show it in a corner of another page. */
    fun showYouTubeVideo(context: Context): Boolean {
        val page = findController(context, youTubeShortcut(context) ?: return false)?.sessionActivity ?: return false
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Its replacement came with Android 16 only.
            @Suppress("DEPRECATION")
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        return try {
            page.send(context, 0, null, null, null, null, options.toBundle())
            true
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "YouTube withdrew the page of its video", e)
            false
        }
    }

    fun youTubeShortcut(context: Context): String? =
        RemoteShortcutStore(context).load().firstOrNull { it.packageName == StoredShortcuts.YOUTUBE_PACKAGE }?.id

    fun isPlaying(context: Context, shortcut: String): Boolean =
        hasAccess(context) && isPlaying(findController(context, shortcut)?.playbackState)

    /** Whether [command] is to go on with YouTube's video, and not to pause it. */
    fun startsYouTube(context: Context, command: RemoteCommand.Media): Boolean {
        if (command.action != MediaAction.PLAY_PAUSE || !hasAccess(context)) return false
        val controller = findController(context, command.shortcut)
        val youTube = controller?.packageName == StoredShortcuts.YOUTUBE_PACKAGE ||
            (controller == null && command.shortcut != null && command.shortcut == youTubeShortcut(context))
        return youTube && !isPlaying(controller?.playbackState)
    }

    /** To start a video again, YouTube has to be on the screen with that video, and the screen on. */
    fun needsScreen(context: Context): Boolean {
        val awake = context.getSystemService(PowerManager::class.java)?.isInteractive != false
        return !awake || !YouTubeScreen.isInFront || !hasYouTubeVideo(context)
    }

    /** False when YouTube has no video left to go on with, whatever it says. */
    suspend fun startYouTube(context: Context): Boolean {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return false
        val listener = ComponentName(context, RemoteMediaAccessService::class.java)
        fun session() = manager.getActiveSessions(listener).firstOrNull { it.packageName == StoredShortcuts.YOUTUBE_PACKAGE }
        fun started() = isPlaying(session()?.playbackState) || YouTubeScreen.ad() != AdState.NONE
        val end = SystemClock.elapsedRealtime() + START_MS
        var pressed = false
        while (SystemClock.elapsedRealtime() < end) {
            delay(START_POLL_MS)
            if (started()) return true
            session()?.transportControls?.play()
            delay(START_POLL_MS)
            // The button does both: it is pressed once, and only when nothing else worked.
            if (!started() && !pressed) pressed = YouTubeScreen.pressPlay()
        }
        return started()
    }

    private fun shortcutOf(command: RemoteCommand): String? = when (command) {
        is RemoteCommand.GetMedia -> command.shortcut
        is RemoteCommand.Media -> command.shortcut
        is RemoteCommand.MediaVolume -> command.shortcut
        is RemoteCommand.SeekTo -> command.shortcut
        is RemoteCommand.GetLyrics -> command.shortcut
        is RemoteCommand.GetQueue -> command.shortcut
        is RemoteCommand.PlayQueueItem -> command.shortcut
        is RemoteCommand.SkipAd -> command.shortcut
        is RemoteCommand.GetChapters -> command.shortcut
        else -> null
    }

    /** Starts at what is playing: the watch has little room for what is already over. */
    private fun queue(requestId: String, controller: MediaController?): RemoteReply {
        val queue = controller?.queue.orEmpty()
        val active = controller?.playbackState?.activeQueueItemId
        val first = queue.indexOfFirst { it.queueId == active }
        val items = queue.drop(maxOf(first, 0)).mapNotNull { item ->
            val title = WatchRemoteProtocol.cleanMediaText(item.description.title?.toString()).ifEmpty { return@mapNotNull null }
            val subtitle = WatchRemoteProtocol.cleanMediaText(item.description.subtitle?.toString())
            QueueItem(item.queueId, title, subtitle, current = item.queueId == active)
        }.take(WatchRemoteProtocol.MAX_QUEUE_ITEMS)
        if (items.isEmpty()) return RemoteReply(requestId, RemoteStatus.NO_QUEUE)
        return RemoteReply(requestId, RemoteStatus.QUEUE, queue = items)
    }

    private fun playQueueItem(controller: MediaController, id: Long) {
        // The queue may have changed since the watch received it.
        if (controller.queue.orEmpty().any { it.queueId == id }) controller.transportControls.skipToQueueItem(id)
    }

    private fun lyrics(requestId: String, controller: MediaController?): RemoteReply {
        val song = controller?.let(::songOf) ?: return RemoteReply(requestId, RemoteStatus.NO_LYRICS)
        val lines = LyricsCatalogue.linesFor(song) ?: return RemoteReply(requestId, RemoteStatus.LYRICS_LOADING)
        if (lines.isEmpty()) return RemoteReply(requestId, RemoteStatus.NO_LYRICS)
        return RemoteReply(requestId, RemoteStatus.LYRICS, lyrics = lines)
    }

    private suspend fun chapters(context: Context, requestId: String, controller: MediaController?): RemoteReply {
        val none = RemoteReply(requestId, RemoteStatus.NO_CHAPTERS)
        // During an ad, the title and the length may be the ad's.
        if (controller == null || controller.packageName != StoredShortcuts.YOUTUBE_PACKAGE) return none
        if (adOf(controller) != AdState.NONE) return none
        val store = RemoteShortcutStore(context)
        val chapters = SearchCatalogue.chapters(
            title = controller.metadata?.firstText(MediaMetadata.METADATA_KEY_TITLE) ?: return none,
            channel = controller.metadata?.firstText(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            durationMs = durationOf(controller).takeIf { it > 0 } ?: return none,
            key = store.youTubeKey ?: return none,
            store = store,
        )
        return if (chapters.isEmpty()) none else RemoteReply(requestId, RemoteStatus.CHAPTERS, chapters = chapters)
    }

    /** Null for a video or a radio: only what is clearly a song is looked up outside the phone. */
    private fun songOf(controller: MediaController): Song? {
        val metadata = controller.metadata ?: return null
        val album = metadata.firstText(MediaMetadata.METADATA_KEY_ALBUM)
        if (album == null && controller.packageName != StoredShortcuts.DEEZER_PACKAGE) return null
        return Song(
            title = metadata.firstText(MediaMetadata.METADATA_KEY_TITLE) ?: return null,
            artist = metadata.firstText(MediaMetadata.METADATA_KEY_ARTIST) ?: return null,
            album = album,
            durationMs = durationOf(controller).takeIf { it in 1_000L..3_600_000L } ?: return null,
        )
    }

    /** What is playing now, or else the most recent app that is only paused. [shortcut] limits it to one app. */
    private fun findController(context: Context, shortcut: String?): MediaController? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val wanted = shortcut?.let { id ->
            RemoteShortcutStore(context).load().firstOrNull { it.id == id }?.packageName ?: return null
        }
        val sessions = manager.getActiveSessions(ComponentName(context, RemoteMediaAccessService::class.java))
            .filter { it.packageName != context.packageName && (wanted == null || it.packageName == wanted) }
        return sessions.firstOrNull { isPlaying(it.playbackState) }
            ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
    }

    private fun isPlaying(state: PlaybackState?): Boolean =
        state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING

    private fun act(controller: MediaController, action: MediaAction) {
        val state = controller.playbackState ?: return
        if (action !in supported(state)) return
        // Meant for the ad, on a watch that did not know about it yet, it would leave the video.
        if ((action == MediaAction.NEXT || action == MediaAction.PREVIOUS) && adOf(controller) != AdState.NONE) return
        val controls = controller.transportControls
        when (action) {
            MediaAction.PLAY_PAUSE -> if (isPlaying(state)) controls.pause() else controls.play()
            MediaAction.NEXT -> controls.skipToNext()
            MediaAction.PREVIOUS -> controls.skipToPrevious()
            MediaAction.FORWARD ->
                if (state.announces(PlaybackState.ACTION_SEEK_TO)) {
                    seekBy(controller, state, SEEK_STEP_MS)
                } else {
                    controls.fastForward()
                }
            MediaAction.REWIND ->
                if (state.announces(PlaybackState.ACTION_SEEK_TO)) {
                    seekBy(controller, state, -SEEK_STEP_MS)
                } else {
                    controls.rewind()
                }
        }
    }

    private fun seekBy(controller: MediaController, state: PlaybackState, offsetMs: Long) =
        jump(controller, positionOf(state) + offsetMs)

    private fun seekTo(controller: MediaController, positionMs: Long) {
        if (controller.playbackState?.announces(PlaybackState.ACTION_SEEK_TO) == true) jump(controller, positionMs)
    }

    private fun jump(controller: MediaController, positionMs: Long) {
        val duration = durationOf(controller)
        val target = positionMs.coerceAtLeast(0)
        controller.transportControls.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
    }

    private fun changeVolume(controller: MediaController, steps: Int) {
        val info = controller.playbackInfo ?: return
        if (info.volumeControl == VolumeProvider.VOLUME_CONTROL_FIXED) return
        controller.setVolumeTo((info.currentVolume + steps).coerceIn(0, info.maxVolume), 0)
    }

    /** Null for YouTube when it is only open: it then counts as paused, on no video at all. */
    private fun shown(context: Context, controller: MediaController): MediaState? {
        val media = describe(context, controller) ?: return null
        if (controller.packageName != StoredShortcuts.YOUTUBE_PACKAGE) return media
        if (!media.playing && media.title.isEmpty() && media.ad == AdState.NONE) return null
        LastVideo.keep(context, media)
        return media
    }

    private fun describe(context: Context, controller: MediaController): MediaState? {
        val state = controller.playbackState ?: return null
        val metadata = controller.metadata
        val volume = controller.playbackInfo?.takeIf { it.volumeControl != VolumeProvider.VOLUME_CONTROL_FIXED }
        return MediaState(
            app = WatchRemoteProtocol.cleanMediaText(appLabel(context, controller.packageName)),
            title = WatchRemoteProtocol.cleanMediaText(
                metadata?.firstText(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            ),
            artist = WatchRemoteProtocol.cleanMediaText(
                metadata?.firstText(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            ),
            playing = isPlaying(state),
            positionMs = positionOf(state),
            durationMs = durationOf(controller),
            volume = volume?.currentVolume ?: 0,
            maxVolume = volume?.maxVolume ?: 0,
            actions = supported(state),
            shortcut = RemoteShortcutStore(context).load().firstOrNull { it.packageName == controller.packageName }?.id.orEmpty(),
            seekable = state.announces(PlaybackState.ACTION_SEEK_TO) && durationOf(controller) > 0,
            hasQueue = controller.queue.orEmpty().size > 1,
            ad = adOf(controller),
        )
    }

    /** YouTube may count as playing nothing while an ad runs before the video. */
    private fun adAlone(context: Context, shortcut: String?): MediaState? {
        val youTube = RemoteShortcutStore(context).load()
            .firstOrNull { it.packageName == StoredShortcuts.YOUTUBE_PACKAGE } ?: return null
        if (shortcut != null && shortcut != youTube.id) return null
        val ad = YouTubeScreen.ad().takeIf { it != AdState.NONE } ?: return null
        return MediaState(
            app = youTube.label, title = "", artist = "", playing = true, positionMs = 0, durationMs = 0,
            volume = 0, maxVolume = 0, actions = emptySet(), shortcut = youTube.id, ad = ad,
        )
    }

    /** What is on the screen knows best; without access to it, the app may still say so itself. */
    private fun adOf(controller: MediaController): AdState {
        if (controller.packageName != StoredShortcuts.YOUTUBE_PACKAGE) return AdState.NONE
        val seen = YouTubeScreen.ad()
        val told = controller.metadata?.getLong(METADATA_KEY_ADVERTISEMENT) ?: 0L
        return if (seen == AdState.NONE && told != 0L) AdState.PLAYING else seen
    }

    private fun supported(state: PlaybackState): Set<MediaAction> {
        val toggle = PlaybackState.ACTION_PLAY_PAUSE or
            (if (isPlaying(state)) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY)
        val needed = mapOf(
            MediaAction.PLAY_PAUSE to toggle,
            MediaAction.NEXT to PlaybackState.ACTION_SKIP_TO_NEXT,
            MediaAction.PREVIOUS to PlaybackState.ACTION_SKIP_TO_PREVIOUS,
            MediaAction.FORWARD to (PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD),
            MediaAction.REWIND to (PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND),
        )
        return needed.filterValues { state.announces(it) }.keys
    }

    /** True if the app announces at least one of [anyOf]. */
    private fun PlaybackState.announces(anyOf: Long): Boolean = (actions and anyOf) != 0L

    /** Apps give their position once and let the reader count from there. */
    private fun positionOf(state: PlaybackState): Long {
        val elapsed = if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0) {
            ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        } else {
            0L
        }
        return (state.position + elapsed).coerceAtLeast(0)
    }

    private fun durationOf(controller: MediaController): Long =
        controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0L

    private fun MediaMetadata.firstText(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> getText(key)?.toString()?.takeIf { it.isNotBlank() } }

    private fun appLabel(context: Context, packageName: String): String = try {
        val packageManager = context.packageManager
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }
}
