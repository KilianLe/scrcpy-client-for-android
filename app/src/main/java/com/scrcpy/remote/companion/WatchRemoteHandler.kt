package com.scrcpy.remote.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.scrcpy.remote.R
import com.scrcpy.remote.watch.DeezerItem
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.WatchSearchUrls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** What a command opens on this phone, best choice first. Empty when nothing here can open it. */
internal object RemoteIntents {
    private const val CLAUDE_CODE_URL = "https://claude.ai/code"
    private const val WEB_HOME_URL = "https://www.google.com/"

    /** [deezer] is what [DeezerCatalogue] found for a Deezer search. */
    fun forCommand(context: Context, command: RemoteCommand, deezer: DeezerItem? = null): List<Intent> {
        val candidates: List<Intent?> = when (command) {
            is RemoteCommand.SearchYouTube -> {
                val url = WatchSearchUrls.youTube(command.query)
                listOf(view(url, StoredShortcuts.YOUTUBE_PACKAGE), view(url, null))
            }
            is RemoteCommand.SearchWeb -> listOf(view(WatchSearchUrls.web(command.query), null))
            is RemoteCommand.SearchDeezer -> listOf(
                deezer?.let { view(it.appUrl(), StoredShortcuts.DEEZER_PACKAGE) },
                deezer?.let { view(it.webUrl(), StoredShortcuts.DEEZER_PACKAGE) },
                launcher(context, StoredShortcuts.DEEZER_PACKAGE),
            )
            is RemoteCommand.OpenShortcut -> forShortcut(context, command.id)
            else -> emptyList()
        }
        return candidates.filterNotNull().filter { it.resolveActivity(context.packageManager) != null }
    }

    fun label(context: Context, command: RemoteCommand): String = when (command) {
        is RemoteCommand.SearchYouTube -> "YouTube"
        is RemoteCommand.SearchDeezer -> "Deezer"
        is RemoteCommand.SearchWeb -> context.getString(R.string.watch_remote_web)
        is RemoteCommand.OpenShortcut ->
            RemoteShortcutStore(context).load().firstOrNull { it.id == command.id }?.label.orEmpty()
        else -> ""
    }

    /** Null when the user has not chosen one: Android then answers with its own list of browsers. */
    fun browserPackage(context: Context): String? =
        view(WEB_HOME_URL, null).resolveActivity(context.packageManager)?.packageName?.takeIf { it != "android" }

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
            RemoteCommand.GetMedia, is RemoteCommand.Media, is RemoteCommand.MediaVolume ->
                return MediaRemote.handle(context, request.requestId, command)
            is RemoteCommand.SearchYouTube, is RemoteCommand.SearchWeb, is RemoteCommand.SearchDeezer,
            is RemoteCommand.OpenShortcut -> Unit
        }
        if (RemoteIntents.forCommand(context, request.command).isEmpty()) {
            return RemoteReply(request.requestId, RemoteStatus.NOT_FOUND)
        }
        val deezer = (request.command as? RemoteCommand.SearchDeezer)?.let { DeezerCatalogue.find(it.query) }
        return RemoteReply(request.requestId, open(context, request, deezer))
    }

    /** Called by [RemoteLaunchActivity]; only the first result of a request counts. */
    fun report(requestId: String, status: RemoteStatus) {
        pending[requestId]?.complete(status)
    }

    fun dismissNotification(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    private suspend fun open(context: Context, request: RemoteRequest, deezer: DeezerItem?): RemoteStatus {
        // Android lets an app in the background open a screen only with the overlay permission.
        if (!Settings.canDrawOverlays(context)) return askForTap(context, request, deezer)
        val result = CompletableDeferred<RemoteStatus>()
        pending[request.requestId] = result
        try {
            try {
                context.startActivity(RemoteLaunchActivity.intent(context, request, deezer))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the launch screen", e)
                return askForTap(context, request, deezer)
            }
            // Android refuses a background start without an error, so silence means refused.
            return withTimeoutOrNull(LAUNCH_TIMEOUT_MS) { result.await() } ?: askForTap(context, request, deezer)
        } finally {
            pending.remove(request.requestId)
        }
    }

    private fun askForTap(context: Context, request: RemoteRequest, deezer: DeezerItem?): RemoteStatus {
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
            RemoteLaunchActivity.intent(context, request, deezer),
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
