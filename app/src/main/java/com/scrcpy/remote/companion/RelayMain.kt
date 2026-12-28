package com.scrcpy.remote.companion

import com.scrcpy.remote.scrcpy.Relay
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/**
 * The [Relay], started by the watch from a debugging session with [Relay.startCommand]. It ends
 * when the app asks for it, when the app is updated or removed, and when the phone restarts.
 */
object RelayMain {
    private const val SERVER_FILE = "/data/local/tmp/scrcpy-relay-server.jar"

    /** The relay before this one may still be closing its port. */
    private const val START_TRIES = 10
    private const val START_PAUSE_MS = 300L

    @JvmStatic
    fun main(args: Array<String>) {
        val apk = File(args.firstOrNull() ?: exitProcess(2))
        val secret = readlnOrNull()?.trim()?.takeIf(Relay::isSecret) ?: exitProcess(2)
        try {
            unpackServer(apk)
        } catch (e: IOException) {
            System.err.println("The server could not be unpacked: $e")
            exitProcess(1)
        }
        val stopAsked = CountDownLatch(1)
        val bridge = ScrcpyTcpBridge(
            serverJarPath = SERVER_FILE,
            port = Relay.PORT,
            relaySecret = secret,
            onStopAsked = stopAsked::countDown,
        )
        val started = (1..START_TRIES).any { attempt ->
            if (attempt > 1) Thread.sleep(START_PAUSE_MS)
            bridge.start() > 0
        }
        if (!started) exitProcess(1)
        // An update or a removal takes the file away.
        while (apk.exists()) if (stopAsked.await(1, TimeUnit.MINUTES)) break
        bridge.stop()
        exitProcess(0)
    }

    private fun unpackServer(apk: File) {
        val server = ScrcpyServerVersion.DEFAULT
        val target = File(SERVER_FILE)
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("assets/${server.assetName}") ?: throw IOException("No server in the app")
            zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(target.readBytes())
        if (!digest.joinToString("") { "%02x".format(it) }.equals(server.sha256, ignoreCase = true)) {
            target.delete()
            throw IOException("Not the expected server")
        }
    }
}
