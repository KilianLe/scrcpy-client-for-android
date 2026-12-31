package com.scrcpy.remote.companion

import android.content.Context
import android.util.Log
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.Relay
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** The way from this app to its [Relay]. To be used away from the main thread. */
internal object RelayLink {
    private const val TAG = "RelayLink"
    private const val CONNECT_MS = 500
    private const val GREETING_MS = 2_000

    /** The relay itself gives up before that. */
    private const val HOTSPOT_MS = 10_000

    /** Null when the user wants no relay, or when it is not running. */
    fun connect(context: Context): Socket? {
        val secret = RemoteShortcutStore(context).relaySecret ?: return null
        val socket = Socket()
        return try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress("127.0.0.1", Relay.PORT), CONNECT_MS)
            socket.soTimeout = GREETING_MS
            Relay.greet(socket.getInputStream(), socket.getOutputStream(), secret)
            socket.soTimeout = 0
            socket
        } catch (e: IOException) {
            Log.i(TAG, "No relay: $e")
            runCatching { socket.close() }
            null
        }
    }

    fun isRunning(context: Context): Boolean = connect(context)?.use { true } == true

    /** False when the hotspot did not turn on. Turning it off leaves alone the one the user had turned on. */
    fun turnHotspot(context: Context, on: Boolean): Boolean = try {
        connect(context)?.use {
            it.soTimeout = HOTSPOT_MS
            val request = if (on) Relay.HOTSPOT_ON else Relay.HOTSPOT_OFF
            it.getOutputStream().write("$request\n".toByteArray(Charsets.UTF_8))
            it.getOutputStream().flush()
            DirectBridgeProtocol.readUtf8Line(it.getInputStream()) == Relay.DONE
        } == true
    } catch (e: IOException) {
        Log.w(TAG, "The hotspot did not answer", e)
        false
    }

    /** Ends the relay, then forgets its secret. */
    fun turnOff(context: Context) {
        val store = RemoteShortcutStore(context)
        val secret = store.relaySecret
        try {
            connect(context)?.use {
                it.getOutputStream().write("${Relay.STOP}\n".toByteArray(Charsets.UTF_8))
                it.getOutputStream().flush()
            }
        } catch (e: IOException) {
            Log.w(TAG, "The relay may still be running", e)
        }
        // The user may have turned it on again meanwhile, with another one.
        if (store.relaySecret == secret) store.relaySecret = null
    }
}
