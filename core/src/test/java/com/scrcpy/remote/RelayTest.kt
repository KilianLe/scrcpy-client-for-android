package com.scrcpy.remote

import com.scrcpy.remote.scrcpy.Relay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RelayTest {
    /** Runs both sides over a real connection; the app's side gives what it failed with, or null. */
    private fun meet(relay: (Socket) -> Boolean, app: (Socket) -> Unit): Pair<Boolean, Throwable?> {
        val pool = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val accepted = pool.submit(Callable {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        try {
                            relay(socket)
                        } catch (_: IOException) {
                            false
                        }
                    }
                })
                val failure = Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 5_000
                    runCatching { app(socket) }.exceptionOrNull()
                }
                return accepted.get(10, TimeUnit.SECONDS) to failure
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun Socket.greet(secret: String) = Relay.greet(getInputStream(), getOutputStream(), secret)
    private fun Socket.accept(secret: String) = Relay.accept(getInputStream(), getOutputStream(), secret)

    @Test fun theSameSecretOpensTheRelay() {
        val secret = Relay.newSecret()
        val (accepted, failure) = meet({ it.accept(secret) }, { it.greet(secret) })
        assertTrue(accepted)
        assertEquals(null, failure)
    }

    @Test fun anotherSecretOpensNothingOnEitherSide() {
        val (accepted, failure) = meet({ it.accept(Relay.newSecret()) }, { it.greet(Relay.newSecret()) })
        assertFalse(accepted)
        assertTrue("$failure", failure is IOException)
    }

    @Test fun anAppThatRepeatsWhatItHearsIsNotTheRelay() {
        val (_, failure) = meet({ socket ->
            val heard = socket.getInputStream().bufferedReader().readLine()
            socket.getOutputStream().write("$heard $heard\n".toByteArray())
            true
        }, { it.greet(Relay.newSecret()) })
        assertTrue("$failure", failure is IOException)
    }

    @Test fun onlyAPackageAndASecretGoIntoTheCommand() {
        val secret = Relay.newSecret()
        assertTrue(Relay.isSecret(secret))
        assertNotEquals(secret, Relay.newSecret())
        val command = Relay.startCommand("com.example.app", secret)
        assertTrue(command, "pm path com.example.app " in command && "echo $secret |" in command)
        // The relay needs the name to start the next one after an update.
        assertTrue(command, "\"\$apk\" com.example.app)" in command)
        for ((app, word) in listOf("com.example;reboot" to secret, "com.example.app" to "x; reboot", "app" to secret)) {
            assertThrows(IllegalArgumentException::class.java) { Relay.startCommand(app, word) }
        }
    }
}
