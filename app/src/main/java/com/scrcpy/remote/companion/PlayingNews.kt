package com.scrcpy.remote.companion

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Tells the watch what plays each time it changes, for its face. Android delivers it later when
 * the watch is out of reach, and nothing is sent while a title only goes on. Main thread only.
 */
internal class PlayingNews private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private var followed = emptyList<MediaController>()
    private var waiting = false
    private var last: ByteArray? = null

    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    private val onChange = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = tellSoon()
        override fun onMetadataChanged(metadata: MediaMetadata?) = tellSoon()
        override fun onSessionDestroyed() = tellSoon()
    }

    private fun start(): Boolean {
        val listener = ComponentName(context, RemoteMediaAccessService::class.java)
        return try {
            manager?.addOnActiveSessionsChangedListener(onSessions, listener)
            follow(manager?.getActiveSessions(listener).orEmpty())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "What plays cannot be followed", e)
            false
        }
    }

    private fun stop() {
        manager?.removeOnActiveSessionsChangedListener(onSessions)
        followed.forEach { it.unregisterCallback(onChange) }
        followed = emptyList()
        scope.cancel()
    }

    private fun follow(sessions: List<MediaController>) {
        followed.forEach { it.unregisterCallback(onChange) }
        followed = sessions.onEach { it.registerCallback(onChange) }
        tellSoon()
    }

    /** Apps announce a new title in several steps, and some repeat themselves every second. */
    private fun tellSoon() {
        if (waiting) return
        waiting = true
        scope.launch {
            delay(SETTLE_MS)
            waiting = false
            withContext(Dispatchers.IO) { tell() }
        }
    }

    @Synchronized
    private fun tell() {
        // Something else may play while YouTube is paused, and YouTube may be closed next.
        MediaRemote.hasYouTubeVideo(context)
        val media = MediaRemote.forFace(context)
        val status = if (media == null) RemoteStatus.NO_MEDIA else RemoteStatus.MEDIA
        val news = WatchRemoteProtocol.encodeReply(RemoteReply(WatchRemoteProtocol.NO_REQUEST, status, media = media))
        if (last?.contentEquals(news) == true) return
        val request = PutDataRequest.create(WatchRemoteProtocol.PATH_PLAYING).setData(news).setUrgent()
        try {
            Tasks.await(Wearable.getDataClient(context).putDataItem(request), SEND_SECONDS, TimeUnit.SECONDS)
            last = news
        } catch (e: ExecutionException) {
            Log.w(TAG, "The watch could not be told what plays", e)
        } catch (e: TimeoutException) {
            Log.w(TAG, "The watch could not be told what plays in time", e)
        }
    }

    companion object {
        private const val TAG = "PlayingNews"
        private const val SETTLE_MS = 1_500L
        private const val SEND_SECONDS = 5L

        private var current: PlayingNews? = null

        /**
         * Follows what plays for as long as this process lives, whatever started it: Android does
         * not always start [RemoteMediaAccessService] again after an update of the app.
         */
        fun keepGoing(context: Context) {
            if (current != null || !MediaRemote.hasAccess(context)) return
            val news = PlayingNews(context.applicationContext)
            if (news.start()) current = news else news.stop()
        }

        fun end() {
            current?.stop()
            current = null
        }
    }
}
