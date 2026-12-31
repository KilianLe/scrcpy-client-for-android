package com.scrcpy.remote.wear

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.scrcpy.ScrcpySession
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyByteStreams
import com.scrcpy.remote.scrcpy.ScrcpyOptions
import com.scrcpy.remote.session.StartupResources
import com.scrcpy.remote.watch.PhoneWay
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class PairedPhoneNode(
    val id: String,
    val displayName: String,
)

/** What to ask the phone for: Bluetooth carries much less than Wi-Fi. */
internal class StreamPlan(val options: ScrcpyOptions, val wmSize: String?)

internal enum class ScreenRoute { WIFI, HOTSPOT, BLUETOOTH }

object WearDataLayerTransport {
    private const val TAG = "WearDataLayerTransport"

    /** For the watch to turn its Wi-Fi on and join a network, which a hotspot has only just made. */
    private const val JOIN_MS = 10_000L
    private const val JOIN_HOTSPOT_MS = 25_000L
    private const val TRY_AGAIN_MS = 800L

    /** The watch may not know this Wi-Fi: it is not worth waiting for at each connection. */
    private const val FORGET_FAILURE_MS = 10 * 60_000L

    /** The addresses that could not be reached, and when. */
    @Volatile private var outOfReach: Pair<List<String>, Long>? = null
    private val ending = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun findPairedPhone(context: Context): PairedPhoneNode? = withContext(Dispatchers.IO) {
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes)
            val best = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
            best?.let { PairedPhoneNode(it.id, it.displayName) }
        }.getOrNull()
    }

    /**
     * The best way there is each time it is called, which is at each connection: after a change of
     * Wi-Fi, the picture comes back another way.
     */
    internal fun createHybridTransport(
        context: Context,
        nodeId: String,
        wifi: StreamPlan,
        bluetooth: StreamPlan,
        transportMode: WearTransportMode = WearTransportMode.AUTO,
        /** The phone's hotspot may be turned on without asking. */
        hotspotByItself: Boolean = false,
        onRoute: (ScreenRoute) -> Unit = {},
    ): (StartupResources, (String) -> Unit) -> ScrcpyByteStreams = transport@{ startup, onStatus ->
        val appContext = context.applicationContext
        if (transportMode != WearTransportMode.BT_ONLY) {
            openWay(appContext, wifi, transportMode, hotspotByItself, startup, onStatus)?.let { (streams, route) ->
                onRoute(route)
                return@transport streams
            }
        }
        onStatus(appContext.getString(R.string.remote_way_phone))
        val readyReply = wakePhoneCompanion(appContext, nodeId)
        if (readyReply != null && readyReply.startsWith("ERR:")) {
            throw IOException(readyReply.removePrefix("ERR:").ifBlank { "Phone companion failed to start" })
        }

        val ready = DirectBridgeProtocol.parseReadyPayload(readyReply)
        if (transportMode != WearTransportMode.BT_ONLY && ready != null && ready.host != "127.0.0.1") {
            onStatus(appContext.getString(R.string.remote_way_wifi))
            val tcpStreams = tryOpenLanTcp(
                host = ready.host,
                port = ready.port,
                token = newToken(),
                options = wifi.options,
                wmSize = wifi.wmSize,
                startup = startup,
                tlsEnabled = ready.tlsEnabled,
                authSecret = ready.authSecret,
                certFingerprint = ready.certFingerprint,
            )
            if (tcpStreams != null) {
                onRoute(ScreenRoute.WIFI)
                return@transport tcpStreams
            }
        }
        if (transportMode == WearTransportMode.WIFI_ONLY) {
            throw IOException(appContext.getString(R.string.remote_way_no_wifi))
        }
        onStatus(appContext.getString(R.string.remote_way_bluetooth))
        onRoute(ScreenRoute.BLUETOOTH)
        openBluetoothChannels(appContext, nodeId, newToken(), bluetooth.options, bluetooth.wmSize, startup)
    }

    /** The phone's screen is not looked at any more. */
    internal fun closeWay(context: Context) {
        val appContext = context.applicationContext
        WatchWifi.release(appContext)
        ending.launch { WearRemoteClient.send(appContext, RemoteCommand.CloseWay) }
    }

    private fun newToken(): String = UUID.randomUUID().toString().replace("-", "").take(16)

    /** The relay of the phone, over a Wi-Fi that both share. Null leaves the other ways to be tried. */
    private fun openWay(
        context: Context,
        plan: StreamPlan,
        mode: WearTransportMode,
        hotspotByItself: Boolean,
        startup: StartupResources,
        onStatus: (String) -> Unit,
    ): Pair<ScrcpyByteStreams, ScreenRoute>? {
        val asks = when {
            mode == WearTransportMode.HOTSPOT -> listOf(true)
            mode == WearTransportMode.AUTO && hotspotByItself -> listOf(false, true)
            else -> listOf(false)
        }
        for (hotspot in asks) {
            onStatus(context.getString(if (hotspot) R.string.remote_way_hotspot else R.string.remote_way_phone))
            val outcome = runBlocking { WearRemoteClient.send(context, RemoteCommand.OpenWay(hotspot)) }
            val reply = (outcome as? RemoteOutcome.Answered)?.reply ?: return null
            // Without a relay, a hotspot would be of no use.
            if (reply.status != RemoteStatus.WAY && reply.status != RemoteStatus.NO_WIFI) return null
            val way = reply.way ?: continue
            val failed = outOfReach
            val isHopeless = failed != null && failed.first == way.hosts &&
                SystemClock.elapsedRealtime() - failed.second < FORGET_FAILURE_MS
            if (mode == WearTransportMode.AUTO && !hotspot && isHopeless) continue
            onStatus(context.getString(if (way.hotspot) R.string.remote_way_joining_hotspot else R.string.remote_way_wifi))
            val streams = join(context, way, plan, startup)
            if (streams != null) {
                outOfReach = null
                return streams to if (way.hotspot) ScreenRoute.HOTSPOT else ScreenRoute.WIFI
            }
            outOfReach = way.hosts to SystemClock.elapsedRealtime()
            // It was on already: asking for it would only lead there again.
            if (way.hotspot) return null
        }
        return null
    }

    private fun join(context: Context, way: PhoneWay, plan: StreamPlan, startup: StartupResources): ScrcpyByteStreams? {
        val end = SystemClock.elapsedRealtime() + if (way.hotspot) JOIN_HOTSPOT_MS else JOIN_MS
        while (true) {
            val network = WatchWifi.await(context, end - SystemClock.elapsedRealtime()) ?: return null
            for (host in way.hosts) {
                tryOpenLanTcp(
                    host = host,
                    port = way.port,
                    token = newToken(),
                    options = plan.options,
                    wmSize = plan.wmSize,
                    startup = startup,
                    tlsEnabled = true,
                    authSecret = way.secret,
                    certFingerprint = way.fingerprint,
                    // Bluetooth stays the network the watch uses for the rest.
                    newSocket = { network.socketFactory.createSocket() },
                )?.let { return it }
            }
            // The watch may have joined another one first.
            if (SystemClock.elapsedRealtime() + TRY_AGAIN_MS > end) return null
            Thread.sleep(TRY_AGAIN_MS)
        }
    }

    internal fun wakePhoneCompanion(context: Context, nodeId: String): String? {
        val messageClient = Wearable.getMessageClient(context)
        val latch = CountDownLatch(1)
        val reply = AtomicReference<String?>(null)
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.sourceNodeId == nodeId && event.path == DirectBridgeProtocol.WEAR_PATH_READY) {
                reply.set(String(event.data, Charsets.UTF_8))
                latch.countDown()
            }
        }
        return try {
            Tasks.await(messageClient.addListener(listener), 3, TimeUnit.SECONDS)
            Tasks.await(
                messageClient.sendMessage(nodeId, DirectBridgeProtocol.WEAR_PATH_WAKE, ByteArray(0)),
                3,
                TimeUnit.SECONDS,
            )
            latch.await(6, TimeUnit.SECONDS)
            reply.get()
        } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
            Log.w(TAG, "Wake message failed, falling back to ChannelClient", t)
            null
        } finally {
            runCatching { messageClient.removeListener(listener) }
        }
    }

    internal fun parseEndpoint(reply: String?): Pair<String, Int>? {
        if (reply.isNullOrBlank()) return null
        val idx = reply.lastIndexOf(':')
        if (idx <= 0) return null
        val host = reply.substring(0, idx).trim()
        val port = reply.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || host == "127.0.0.1" || port !in 1..65535) return null
        return host to port
    }

    private fun tryOpenLanTcp(
        host: String,
        port: Int,
        token: String,
        options: ScrcpyOptions,
        wmSize: String?,
        startup: StartupResources,
        tlsEnabled: Boolean = false,
        authSecret: String? = null,
        certFingerprint: String? = null,
        newSocket: () -> Socket = { Socket() },
    ): ScrcpyByteStreams? = try {
        ScrcpySession.openDirectTcpStreams(
            host = host,
            port = port,
            token = token,
            options = options,
            wmSize = wmSize,
            connectTimeoutMs = 1_500,
            // The phone starts the picture before it answers.
            socketTimeoutMs = 8_000,
            startup = startup,
            tlsEnabled = tlsEnabled,
            authSecret = authSecret,
            certFingerprint = certFingerprint,
            newSocket = newSocket,
        )
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.d(TAG, "Direct LAN TCP failed ($host:$port), will use Data Layer", t)
        null
    }

    private fun openBluetoothChannels(
        context: Context,
        nodeId: String,
        token: String,
        options: ScrcpyOptions,
        wmSize: String?,
        startup: StartupResources,
    ): ScrcpyByteStreams {
        val channelClient = Wearable.getChannelClient(context)

        var videoChannel: ChannelClient.Channel? = null
        var controlChannel: ChannelClient.Channel? = null
        try {
            val vChan = Tasks.await(
                channelClient.openChannel(nodeId, DirectBridgeProtocol.WEAR_PATH_VIDEO),
                10,
                TimeUnit.SECONDS,
            )
            videoChannel = vChan
            val vCloseable = Closeable { runCatching { channelClient.close(vChan) } }
            startup.trackTransport(vCloseable)

            val vOut = Tasks.await(channelClient.getOutputStream(vChan), 5, TimeUnit.SECONDS)
            val vIn = Tasks.await(channelClient.getInputStream(vChan), 5, TimeUnit.SECONDS)
            DirectBridgeProtocol.performVideoHandshake(
                input = vIn,
                output = vOut,
                token = token,
                options = options,
                wmSize = wmSize,
                errorFallback = "Phone refused video channel",
            )

            val cChan = Tasks.await(
                channelClient.openChannel(nodeId, DirectBridgeProtocol.WEAR_PATH_CONTROL),
                10,
                TimeUnit.SECONDS,
            )
            controlChannel = cChan
            val cCloseable = Closeable { runCatching { channelClient.close(cChan) } }
            startup.trackTransport(cCloseable)

            val cOut = Tasks.await(channelClient.getOutputStream(cChan), 5, TimeUnit.SECONDS)
            val cIn = Tasks.await(channelClient.getInputStream(cChan), 5, TimeUnit.SECONDS)
            DirectBridgeProtocol.performControlHandshake(
                input = cIn,
                output = cOut,
                token = token,
                errorFallback = "Phone refused control channel",
            )

            return ScrcpyByteStreams(
                videoInput = vIn,
                controlInput = cIn,
                controlOutput = cOut,
                closeables = listOf(vCloseable, cCloseable),
                fallbackDeviceName = "Phone (BT)",
            )
        } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
            videoChannel?.let { runCatching { channelClient.close(it) } }
            controlChannel?.let { runCatching { channelClient.close(it) } }
            throw t
        }
    }
}
