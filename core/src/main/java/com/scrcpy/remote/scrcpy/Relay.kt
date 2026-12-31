package com.scrcpy.remote.scrcpy

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What a debugging session can leave running on the phone, so that its screen can be sent over
 * Bluetooth once the Wi-Fi is gone: only a process started that way may copy the screen. It belongs
 * to the phone's app, listens on the phone itself and nowhere else, and obeys nobody but that app.
 *
 * Any app on the phone can reach a local port, or sit on it before the relay does. So each side
 * first proves that it knows the secret, without ever saying it.
 */
object Relay {
    const val PORT = 27184

    /** What is asked of it besides the commands of [DirectBridgeProtocol]. */
    const val STOP = "STOP"

    /** The phone's hotspot, which Android lets no app turn on by itself. It answers [DONE] or something else. */
    const val HOTSPOT_ON = "HOTSPOT_ON"
    const val HOTSPOT_OFF = "HOTSPOT_OFF"
    const val DONE = "OK"
    val requests = setOf(STOP, HOTSPOT_ON, HOTSPOT_OFF)

    private const val PROCESS = "scrcpy_relay"
    private const val MAIN_CLASS = "com.scrcpy.remote.companion.RelayMain"
    private const val APP = "app"
    private const val RELAY = "relay"
    private val secretPattern = Regex("[0-9a-f]{32}")
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun newSecret(): String = random()

    fun isSecret(text: String): Boolean = secretPattern.matches(text)

    /**
     * Starts the relay of [packageName] in the place of the one before. It has a session of its
     * own and ignores the hang-up, or it would end with the debugging connection.
     */
    fun startCommand(packageName: String, secret: String): String {
        require(packagePattern.matches(packageName) && isSecret(secret)) { "Not a relay" }
        return "trap '' HUP; apk=$(pm path $packageName | head -n 1); apk=\${apk#package:}; pkill $PROCESS; " +
            "(echo $secret | CLASSPATH=\"\$apk\" setsid app_process / --nice-name=$PROCESS $MAIN_CLASS " +
            "\"\$apk\" $packageName) " +
            ">/dev/null 2>&1 &"
    }

    /** The app's side. Throws when whoever answers is not the relay. */
    @Throws(IOException::class)
    fun greet(input: InputStream, output: OutputStream, secret: String) {
        val mine = random()
        output.writeLine(mine)
        val answer = DirectBridgeProtocol.readUtf8Line(input).split(' ')
        val theirs = answer.first()
        if (answer.size != 2 || !isSecret(theirs) || !same(answer[1], proof(secret, RELAY, mine, theirs))) {
            throw IOException("Not the relay")
        }
        output.writeLine(proof(secret, APP, mine, theirs))
        if (DirectBridgeProtocol.readUtf8Line(input) != "OK") throw IOException("Refused by the relay")
    }

    /** The relay's side. False when whoever calls is not the app. */
    @Throws(IOException::class)
    fun accept(input: InputStream, output: OutputStream, secret: String): Boolean {
        val theirs = DirectBridgeProtocol.readUtf8Line(input)
        if (!isSecret(theirs)) return false
        val mine = random()
        output.writeLine("$mine ${proof(secret, RELAY, theirs, mine)}")
        if (!same(DirectBridgeProtocol.readUtf8Line(input), proof(secret, APP, theirs, mine))) return false
        output.writeLine("OK")
        return true
    }

    private fun OutputStream.writeLine(line: String) {
        write("$line\n".toByteArray(Charsets.UTF_8))
        flush()
    }

    private fun proof(secret: String, side: String, app: String, relay: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return hex(mac.doFinal("$side $app $relay".toByteArray(Charsets.UTF_8)))
    }

    private fun same(one: String, other: String): Boolean =
        MessageDigest.isEqual(one.toByteArray(Charsets.UTF_8), other.toByteArray(Charsets.UTF_8))

    private fun random(): String = hex(ByteArray(16).also(SecureRandom()::nextBytes))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
