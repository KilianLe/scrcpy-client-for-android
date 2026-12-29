package com.scrcpy.remote.companion

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat

/** This app has two listeners the user allows one by one: one for playback, one for messages. */
internal object ListenerAccess {
    private const val TAG = "ListenerAccess"

    fun isOn(context: Context, listener: Class<out NotificationListenerService>): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            return context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        }
        return context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(context, listener)) == true
    }

    /** Android does not always start a listener again after an update of the app. */
    fun startAgain(context: Context, listener: Class<out NotificationListenerService>) {
        try {
            NotificationListenerService.requestRebind(ComponentName(context, listener))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Android does not start the service again", e)
        }
    }
}
