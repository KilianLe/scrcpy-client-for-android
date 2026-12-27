package com.scrcpy.remote.wear

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.io.File
import java.io.IOException

/** What the phone last sent, so the app and the tile can show it at once and out of reach. */
internal class WearRemoteStore(context: Context) {
    private val prefs = context.getSharedPreferences("wear_remote", Context.MODE_PRIVATE)
    private val iconDir = File(context.filesDir, "remote_icons")

    /** Set once the phone has shown what it is playing, and cleared when it says it may not. */
    var mediaAllowed: Boolean
        get() = prefs.getBoolean(KEY_MEDIA_ALLOWED, false)
        set(value) = prefs.edit().putBoolean(KEY_MEDIA_ALLOWED, value).apply()

    fun shortcuts(): List<RemoteShortcut> =
        prefs.getString(KEY_SHORTCUTS, null)
            ?.let { WatchRemoteProtocol.decodeReply(it.toByteArray(Charsets.UTF_8)) }
            ?.takeIf { it.status == RemoteStatus.SHORTCUTS }
            ?.shortcuts
            ?: StoredShortcuts.defaults.map { it.toRemote() }

    fun saveShortcuts(reply: RemoteReply) {
        val text = WatchRemoteProtocol.encodeReply(reply).toString(Charsets.UTF_8)
        prefs.edit().putString(KEY_SHORTCUTS, text).apply()
        val kept = reply.shortcuts.map { iconFile(it.id).name }.toSet()
        iconDir.listFiles()?.filter { it.name !in kept }?.forEach { it.delete() }
    }

    fun icon(id: String): ByteArray? = try {
        iconFile(id).takeIf { it.isFile }?.readBytes()
    } catch (_: IOException) {
        null
    }

    /** Icons are asked for again after a week, in case the app has changed its own. */
    fun needsIcon(id: String): Boolean =
        System.currentTimeMillis() - iconFile(id).lastModified() !in 0L..ICON_LIFETIME_MS

    fun saveIcon(id: String, base64: String): Boolean {
        val png = try {
            Base64.decode(base64, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(png, 0, png.size, size)
        if (size.outWidth !in 1..MAX_ICON_PX || size.outHeight !in 1..MAX_ICON_PX) return false
        return try {
            iconDir.mkdirs()
            val partial = File(iconDir, "$id.part")
            partial.writeBytes(png)
            partial.renameTo(iconFile(id))
        } catch (_: IOException) {
            false
        }
    }

    /** Changes with the icons, which is how Wear OS knows that a tile has new pictures. */
    fun iconsVersion(): String =
        shortcuts().joinToString(",") { "${it.id}:${iconFile(it.id).lastModified()}" }.hashCode().toString()

    // The protocol only lets lowercase letters, digits and underscores through in an id.
    private fun iconFile(id: String) = File(iconDir, "$id.png")

    private companion object {
        const val KEY_SHORTCUTS = "shortcuts"
        const val KEY_MEDIA_ALLOWED = "media_allowed"
        const val ICON_LIFETIME_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_ICON_PX = 256
    }
}
