package com.scrcpy.remote.companion

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Messages the watch has not asked for. Google Play services keeps no copy of them, unlike data items. */
internal object WatchMail {
    private const val TAG = "WatchMail"

    /** False when no watch is in reach. Not for the main thread. */
    fun send(context: Context, path: String, message: ByteArray): Boolean = try {
        val watches = Tasks.await(Wearable.getNodeClient(context).connectedNodes, 3, TimeUnit.SECONDS)
        val client = Wearable.getMessageClient(context)
        watches.forEach { Tasks.await(client.sendMessage(it.id, path, message), 5, TimeUnit.SECONDS) }
        watches.isNotEmpty()
    } catch (e: ExecutionException) {
        Log.w(TAG, "The watch could not be reached", e)
        false
    } catch (e: TimeoutException) {
        Log.w(TAG, "The watch could not be reached in time", e)
        false
    }
}
