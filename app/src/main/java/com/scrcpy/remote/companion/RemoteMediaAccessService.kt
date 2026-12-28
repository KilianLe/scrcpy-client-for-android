package com.scrcpy.remote.companion

import android.service.notification.NotificationListenerService

/**
 * Reads no notification. Android only lets an app see and control what is playing if the user has
 * enabled a notification listener for it, so this one exists to be enabled. The manifest asks
 * Android to send it no notification at all. It only keeps the watch face informed of what plays.
 */
class RemoteMediaAccessService : NotificationListenerService() {
    private var news: PlayingNews? = null

    override fun onListenerConnected() {
        news?.stop()
        news = PlayingNews(applicationContext).also { it.start() }
    }

    override fun onListenerDisconnected() = stopNews()

    override fun onDestroy() {
        stopNews()
        super.onDestroy()
    }

    private fun stopNews() {
        news?.stop()
        news = null
    }
}
