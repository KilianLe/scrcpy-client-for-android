package com.scrcpy.remote.companion

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.DirectBridgeTls
import com.scrcpy.remote.scrcpy.copyFlushing
import com.scrcpy.remote.watch.PhoneWay
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Lets the watch reach the relay over a Wi-Fi that both share, be it the phone's own hotspot, which
 * carries many times more than Bluetooth. The relay itself only listens on the phone: this opens a
 * port for the time of one look at the screen, encrypted, and with a secret that the watch has just
 * been given over Bluetooth and that nobody will be given again.
 */
internal object ScreenGate {
    private const val TAG = "ScreenGate"
    private const val HANDSHAKE_MS = 8_000
    private const val POLL_MS = 10_000

    /** For the watch to join the Wi-Fi, or to come back to it. */
    private const val IDLE_MS = 60_000L

    /** The picture and the touches, and the same again while the ones before are closing. */
    private const val MAX_CLIENTS = 4
    private const val MAX_REFUSALS = 5

    /** For the hotspot to have its address. */
    private const val ADDRESS_TRIES = 12
    private const val ADDRESS_PAUSE_MS = 400L

    /** What phones call the network of their own hotspot. */
    private val hotspotName = Regex("(?:wlan|swlan|ap|softap|wifi).*")

    private class Gate(val server: ServerSocket, val secret: String, val hosts: List<String>) {
        val clients: MutableSet<Socket> = CopyOnWriteArraySet()
        val refusals = AtomicInteger()

        @Volatile var lastUse = SystemClock.elapsedRealtime()

        fun close() {
            runCatching { server.close() }
            clients.forEach { runCatching { it.close() } }
        }
    }

    private var gate: Gate? = null

    /** Takes the place of the way opened before. */
    suspend fun open(context: Context, requestId: String, hotspot: Boolean): RemoteReply = withContext(Dispatchers.IO) {
        if (!RelayLink.isRunning(context)) return@withContext RemoteReply(requestId, RemoteStatus.NOT_FOUND)
        var own = hotspotAddress(context)
        if (hotspot && own == null && RelayLink.turnHotspot(context, on = true)) {
            for (attempt in 1..ADDRESS_TRIES) {
                own = hotspotAddress(context)
                if (own != null) break
                delay(ADDRESS_PAUSE_MS)
            }
        }
        val wifi = DebugLink.wifiAddress(context)
        val hosts = listOfNotNull(own, wifi).distinct().let { if (hotspot) it else it.reversed() }
        if (hosts.isEmpty()) return@withContext RemoteReply(requestId, RemoteStatus.NO_WIFI)
        val way = try {
            start(context.applicationContext, hosts, isHotspot = own != null)
        } catch (e: IOException) {
            Log.w(TAG, "No way over Wi-Fi", e)
            null
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "No way over Wi-Fi", e)
            null
        }
        if (way == null) RemoteReply(requestId, RemoteStatus.ERROR) else RemoteReply(requestId, RemoteStatus.WAY, way = way)
    }

    /** The hotspot goes off as well, unless the user is the one who had turned it on. */
    suspend fun close(context: Context) = withContext(Dispatchers.IO) {
        replace(null)
        RelayLink.turnHotspot(context, on = false)
    }

    @Synchronized
    private fun replace(next: Gate?) {
        gate?.close()
        gate = next
    }

    private fun start(context: Context, hosts: List<String>, isHotspot: Boolean): PhoneWay {
        val identity = DirectBridgeTls.generateServerIdentity()
        val server = identity.sslContext.serverSocketFactory.createServerSocket()
        server.bind(InetSocketAddress(0))
        server.soTimeout = POLL_MS
        val opened = Gate(server, DirectBridgeTls.generateAuthSecret(), hosts)
        replace(opened)
        thread(name = "screen-gate", isDaemon = true) { receive(context, opened) }
        return PhoneWay(hosts, server.localPort, opened.secret, identity.certFingerprintSha256, isHotspot)
    }

    private fun receive(context: Context, gate: Gate) {
        while (!gate.server.isClosed) {
            val client = try {
                gate.server.accept()
            } catch (_: SocketTimeoutException) {
                val idle = SystemClock.elapsedRealtime() - gate.lastUse
                if (gate.clients.isEmpty() && idle > IDLE_MS) break
                continue
            } catch (_: IOException) {
                break
            }
            // The port is also open on the side of the mobile network, where nobody has any business.
            if (client.localAddress?.hostAddress !in gate.hosts || gate.clients.size >= MAX_CLIENTS) {
                runCatching { client.close() }
                continue
            }
            gate.clients += client
            thread(name = "screen-gate-client", isDaemon = true) {
                try {
                    serve(context, gate, client)
                } catch (e: IOException) {
                    Log.i(TAG, "Closed: $e")
                } finally {
                    runCatching { client.close() }
                    gate.lastUse = SystemClock.elapsedRealtime()
                    gate.clients -= client
                }
            }
        }
        gate.close()
    }

    private fun serve(context: Context, gate: Gate, client: Socket) {
        client.tcpNoDelay = true
        client.soTimeout = HANDSHAKE_MS
        (client as? SSLSocket)?.startHandshake()
        val input = client.getInputStream()
        val output = client.getOutputStream()
        val said = DirectBridgeProtocol.readUtf8Line(input).toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(said, "AUTH ${gate.secret}".toByteArray(Charsets.UTF_8))) {
            if (gate.refusals.incrementAndGet() >= MAX_REFUSALS) gate.close()
            return
        }
        val relay = RelayLink.connect(context) ?: return
        relay.use {
            output.write("OK\n".toByteArray(Charsets.UTF_8))
            output.flush()
            client.soTimeout = 0
            // Either side that ends takes the other one with it.
            thread(name = "screen-gate-up", isDaemon = true) {
                try {
                    copyFlushing(input, relay.getOutputStream())
                } catch (_: IOException) {
                    // Closed from the other side.
                } finally {
                    runCatching { relay.close() }
                    runCatching { client.close() }
                }
            }
            copyFlushing(relay.getInputStream(), output)
        }
    }

    /** Null while it is off. Android tells apps about the networks the phone uses, and not about the one it makes. */
    private fun hotspotAddress(context: Context): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        // Its replacement only answers later, through a callback.
        @Suppress("DEPRECATION")
        val used = connectivity.allNetworks.mapNotNull { connectivity.getLinkProperties(it)?.interfaceName }
        return try {
            NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
                .filter { it.name !in used && hotspotName.matches(it.name) && it.isUp }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: SocketException) {
            Log.w(TAG, "The networks cannot be listed", e)
            null
        }
    }
}
