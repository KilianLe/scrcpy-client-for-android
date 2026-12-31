package com.scrcpy.remote.companion

import android.app.NotificationManager
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Hands the notifications to [MessageBook], which only looks at those of the apps the user chose.
 * Apart from [RemoteMediaAccessService], so that controlling the music never needs this access.
 */
class MessageAccessService : NotificationListenerService() {
    override fun onListenerConnected() {
        current = this
        // Before the notifications, which are then put with what Beeper has.
        MessageBook.follow(applicationContext)
        readAll()
    }

    override fun onListenerDisconnected() = onGone()

    override fun onDestroy() {
        onGone()
        super.onDestroy()
    }

    private fun onGone() {
        if (current === this) current = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        val ranking = Ranking()
        // The watch is as quiet as the phone is: same muted conversations, same Do Not Disturb.
        val alerts = rankingMap.getRanking(sbn.key, ranking) &&
            ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT && ranking.matchesInterruptionFilter()
        MessageBook.posted(applicationContext, sbn, alerts)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = MessageBook.removed(applicationContext, sbn)

    /** What is already on the phone, which alerts nobody a second time. */
    internal fun readAll() {
        val shown = try {
            activeNotifications.orEmpty()
        } catch (_: RuntimeException) {
            // Android has just taken the access away, or there is too much to hand over at once.
            emptyArray<StatusBarNotification>()
        }
        shown.sortedBy { it.postTime }.forEach { MessageBook.posted(applicationContext, it, alerts = false) }
    }

    companion object {
        /** Null while the user has not allowed it, or Android has not started it. */
        @Volatile
        internal var current: MessageAccessService? = null
            private set

        fun isAllowed(context: Context): Boolean = ListenerAccess.isOn(context, MessageAccessService::class.java)

        fun keepGoing(context: Context) {
            if (!isAllowed(context)) return
            if (current == null) ListenerAccess.startAgain(context, MessageAccessService::class.java)
            // Beeper may have just been installed, or allowed.
            MessageBook.follow(context)
        }
    }
}
