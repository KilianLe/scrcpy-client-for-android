package com.scrcpy.remote.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The watch leaves its Wi-Fi off while the phone is near and Bluetooth does. Asking for it turns it
 * on, on a network the user has saved there, until it is given back.
 */
internal object WatchWifi {
    private const val TAG = "WatchWifi"
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var network: Network? = null

    /** Null when the watch did not join any in that time; it goes on trying. Not for the main thread. */
    @Throws(InterruptedException::class)
    fun await(context: Context, timeoutMs: Long): Network? = lock.withLock {
        if (callback == null && !ask(context)) return null
        var left = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (network == null && left > 0) left = changed.awaitNanos(left)
        network
    }

    fun release(context: Context) {
        lock.withLock {
            val asked = callback ?: return
            callback = null
            network = null
            context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(asked)
        }
    }

    private fun ask(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val asked = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = tell(this) { network }
            override fun onLost(network: Network) = tell(this) { known -> known.takeIf { it != network } }
        }
        return try {
            connectivity.requestNetwork(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), asked,
            )
            callback = asked
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "No right to the Wi-Fi", e)
            false
        }
    }

    private fun tell(from: ConnectivityManager.NetworkCallback, next: (Network?) -> Network?) {
        lock.withLock {
            // One that was given back may still have something to say.
            if (from !== callback) return
            network = next(network)
            changed.signalAll()
        }
    }
}
