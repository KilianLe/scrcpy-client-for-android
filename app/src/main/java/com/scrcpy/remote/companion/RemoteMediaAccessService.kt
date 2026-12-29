package com.scrcpy.remote.companion

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Reads no notification. Android only lets an app see and control what is playing if the user has
 * enabled a notification listener for it, so this one exists to be enabled. The manifest asks
 * Android to send it no notification at all. It only keeps the watch face informed of what plays.
 */
class RemoteMediaAccessService : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = true
        PlayingNews.keepGoing(applicationContext)
    }

    override fun onListenerDisconnected() = onGone()

    override fun onDestroy() {
        onGone()
        super.onDestroy()
    }

    private fun onGone() {
        connected = false
        if (!MediaRemote.hasAccess(applicationContext)) PlayingNews.end()
    }

    companion object {
        private const val TAG = "RemoteMediaAccess"
        private var connected = false

        /** To be called on the main thread whenever this app has something to do. */
        fun keepGoing(context: Context) {
            if (!MediaRemote.hasAccess(context)) return
            PlayingNews.keepGoing(context)
            if (connected) return
            try {
                NotificationListenerService.requestRebind(ComponentName(context, RemoteMediaAccessService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Android does not start the service again", e)
            }
        }
    }
}
