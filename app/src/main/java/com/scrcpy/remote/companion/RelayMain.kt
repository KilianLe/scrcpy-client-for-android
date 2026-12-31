package com.scrcpy.remote.companion

import com.scrcpy.remote.scrcpy.Relay
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/**
 * The [Relay], started by the watch from a debugging session with [Relay.startCommand]. It ends
 * when the app asks for it, when the app is removed, and when the phone restarts. After an update,
 * it starts the one of the new version in its place.
 */
object RelayMain {
    private const val SERVER_FILE = "/data/local/tmp/scrcpy-relay-server.jar"

    /** The relay before this one may still be closing its port. */
    private const val START_TRIES = 10
    private const val START_PAUSE_MS = 300L

    /** For an update, which takes the old file away before the new one is known. */
    private const val UPDATE_TRIES = 12
    private const val UPDATE_PAUSE_MS = 5_000L

    /** How many minutes in a row nobody may look at the screen before the hotspot goes off. */
    private const val IDLE_MINUTES = 2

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
        val hotspot = Hotspot()
        val idle = AtomicInteger()
        val bridge = ScrcpyTcpBridge(
            serverJarPath = SERVER_FILE,
            port = Relay.PORT,
            relaySecret = secret,
            onRelayRequest = { request ->
                val done = when (request) {
                    Relay.HOTSPOT_ON -> {
                        idle.set(0)
                        hotspot.turnOn()
                    }
                    Relay.HOTSPOT_OFF -> hotspot.turnOff()
                    else -> {
                        stopAsked.countDown()
                        true
                    }
                }
                if (done) Relay.DONE else "ERR"
            },
        )
        val started = (1..START_TRIES).any { attempt ->
            if (attempt > 1) Thread.sleep(START_PAUSE_MS)
            bridge.start() > 0
        }
        if (!started) exitProcess(1)
        // An update or a removal takes the file away.
        while (apk.exists()) {
            if (stopAsked.await(1, TimeUnit.MINUTES)) break
            // The watch may have gone without a word.
            if (bridge.activeClientCount() > 0) idle.set(0) else idle.incrementAndGet()
            if (idle.get() > IDLE_MINUTES) hotspot.turnOff()
        }
        bridge.stop()
        hotspot.turnOff()
        if (stopAsked.count > 0) args.getOrNull(1)?.let { startNext(it, secret) }
        exitProcess(0)
    }

    /** The command also ends this process. Does nothing for an app that is gone. */
    private fun startNext(packageName: String, secret: String) {
        try {
            repeat(UPDATE_TRIES) {
                val path = ProcessBuilder("pm", "path", packageName).redirectErrorStream(true).start()
                    .inputStream.bufferedReader().use { it.readText() }
                if (path.startsWith("package:")) {
                    ProcessBuilder("sh", "-c", Relay.startCommand(packageName, secret)).start().waitFor()
                    return
                }
                Thread.sleep(UPDATE_PAUSE_MS)
            }
        } catch (e: IOException) {
            System.err.println("The next relay could not be started: $e")
        }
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
