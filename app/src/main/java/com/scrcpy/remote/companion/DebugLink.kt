package com.scrcpy.remote.companion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.scrcpy.remote.adb.ConnectionPortResult
import com.scrcpy.remote.adb.NsdConnectionPortDiscovery
import com.scrcpy.remote.watch.PhoneLink
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Where the watch finds this phone's wireless debugging. Android turns it off when the Wi-Fi
 * changes or the phone restarts, and gives it another port each time; the pairing stays.
 */
internal object DebugLink {
    private const val TAG = "DebugLink"

    /** Has no name in the SDK. */
    private const val SETTING = "adb_wifi_enabled"
    private const val KNOCK_MS = 400
    private const val SEARCH_MS = 2_000L
    private const val SEARCHES = 2

    /** For Android to refuse a Wi-Fi it has not been told to trust, and to turn the setting back. */
    private const val SETTLE_MS = 1_200L

    /** Given through a debugging connection, once, when the user has asked for it. */
    fun canSwitch(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    suspend fun find(context: Context, requestId: String): RemoteReply {
        val host = wifiAddress(context) ?: return RemoteReply(requestId, RemoteStatus.NO_WIFI)
        val store = RemoteShortcutStore(context)
        val on = isOn(context)
        val switches = on != true && store.switchesDebugging && canSwitch(context)
        // What answers counts more than what the setting says.
        var port = findPort(context, host, store.debugPort, searches = if (switches) 1 else SEARCHES)
        if (port == null && switches && switchOn(context)) port = findPort(context, host, store.debugPort, SEARCHES)
        if (port == null && on == false) return RemoteReply(requestId, RemoteStatus.DEBUGGING_OFF)
        if (port != null) store.debugPort = port
        val link = PhoneLink(host, port, wantsSwitch = store.switchesDebugging && !canSwitch(context))
        return RemoteReply(requestId, RemoteStatus.LINK, link = link)
    }

    /** The page of the system settings, open on the line of wireless debugging where Android allows it. */
    fun settings(): Intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Null when Android does not let the app know: since version 17, it can tell every app 0. */
    private fun isOn(context: Context): Boolean? = try {
        when {
            Settings.Global.getInt(context.contentResolver, SETTING, 0) != 0 -> true
            Build.VERSION.SDK_INT > Build.VERSION_CODES.BAKLAVA -> null
            else -> false
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Wireless debugging cannot be read", e)
        null
    }

    private suspend fun switchOn(context: Context): Boolean {
        try {
            Settings.Global.putInt(context.contentResolver, SETTING, 1)
        } catch (e: SecurityException) {
            Log.w(TAG, "Wireless debugging cannot be turned on", e)
            return false
        }
        delay(SETTLE_MS)
        return isOn(context) != false
    }

    private suspend fun findPort(context: Context, host: String, known: Int, searches: Int): Int? {
        if (known > 0 && answers(host, known)) return known
        repeat(searches) {
            // Any port will do as the one before: it only tells an old address from a new one.
            when (val found = NsdConnectionPortDiscovery(context, SEARCH_MS).resolveConnectionPort(host, 1, enabled = true)) {
                is ConnectionPortResult.Updated -> return found.port
                // The one from before the last change may still be announced.
                is ConnectionPortResult.Ambiguous -> found.ports.firstOrNull { answers(host, it) }?.let { return it }
                else -> Unit
            }
        }
        return null
    }

    private suspend fun answers(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(host, port), KNOCK_MS) }
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Not the address of the active network, which may be a VPN. */
    private fun wifiAddress(context: Context): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        // Its replacement only answers later, through a callback.
        @Suppress("DEPRECATION")
        val networks = connectivity.allNetworks
        return networks.filter { network ->
            connectivity.getNetworkCapabilities(network)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            } == true
        }.firstNotNullOfOrNull { network ->
            connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }
    }
}
