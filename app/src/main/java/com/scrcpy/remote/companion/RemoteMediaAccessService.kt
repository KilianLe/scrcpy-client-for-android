package com.scrcpy.remote.companion

import android.service.notification.NotificationListenerService

/**
 * Reads nothing. Android only lets an app see and control what is playing if the user has enabled
 * a notification listener for it, so this one exists to be enabled. The manifest asks Android to
 * send it no notification at all.
 */
class RemoteMediaAccessService : NotificationListenerService()
