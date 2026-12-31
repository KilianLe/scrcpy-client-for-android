package com.scrcpy.remote.companion

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import com.scrcpy.remote.R
import com.scrcpy.remote.watch.BeeperChats
import com.scrcpy.remote.watch.BeeperMedia
import com.scrcpy.remote.watch.BeeperMessage
import com.scrcpy.remote.watch.BeeperNetwork
import com.scrcpy.remote.watch.BeeperRoom
import com.scrcpy.remote.watch.ChatKeys
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.WatchRemoteProtocol

/**
 * Reads the conversations of Beeper, and writes in them, through what Beeper opens to the other apps of
 * the phone: https://developers.beeper.com/android/content-providers. Beeper says that this may still
 * change, so whatever it does not answer as expected is taken for no answer at all, and the
 * conversations are then read as if it was not there.
 */
internal object BeeperSource {
    private const val TAG = "BeeperSource"
    private const val AUTHORITY = "com.beeper.api"
    private const val READ = "com.beeper.android.permission.READ_PERMISSION"
    private const val SEND = "com.beeper.android.permission.SEND_PERMISSION"
    private const val MAX_ROOMS = 30

    /** Beeper does not say in which order it gives the messages. */
    private const val LATEST_MS = 60_000L

    /** Android asks the user for them. */
    val permissions = arrayOf(READ, SEND)

    fun isInstalled(context: Context): Boolean = context.packageManager.resolveContentProvider(AUTHORITY, 0) != null

    fun canRead(context: Context): Boolean = isAllowed(context, READ)

    fun canSend(context: Context): Boolean = isAllowed(context, SEND)

    private fun isAllowed(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The latest conversations, or null when Beeper gives none. */
    fun rooms(context: Context): List<BeeperRoom>? {
        val uri = uriOf("chats", "limit" to "$MAX_ROOMS", "isArchived" to "0", "isLowPriority" to "0")
        return read(context, uri) { row ->
            BeeperRoom(
                id = row.text("roomId")?.ifEmpty { null } ?: return@read null,
                network = BeeperNetwork.of(row.text("protocol").orEmpty()),
                title = ChatKeys.titleOf(WatchRemoteProtocol.cleanMediaText(row.text("title"))),
                isOneToOne = row.flag("oneToOne"),
                isMuted = row.flag("isMuted"),
                unread = row.number("unreadCount").toInt(),
                atMs = row.number("timestamp"),
            )
        }?.ifEmpty { null }
    }

    /** The latest messages of [room], or null when Beeper gives none. */
    fun messages(context: Context, room: BeeperRoom): List<BeeperMessage>? {
        val first = page(context, room, 0) ?: return null
        if (first.size < Chats.MAX_LINES || first.maxOf { it.atMs } >= room.atMs - LATEST_MS) return first
        val uri = uriOf("messages/count", "roomIds" to room.id)
        val count = read(context, uri) { it.number("count").toInt() }?.firstOrNull() ?: 0
        val last = if (count > Chats.MAX_LINES) page(context, room, count - Chats.MAX_LINES) else null
        return listOfNotNull(first, last).maxByOrNull { messages -> messages.maxOf { it.atMs } }
    }

    private fun page(context: Context, room: BeeperRoom, offset: Int): List<BeeperMessage>? {
        val uri = uriOf("messages", "roomIds" to room.id, "limit" to "${Chats.MAX_LINES}", "offset" to "$offset")
        return read(context, uri) { row ->
            val media = BeeperMedia.of(row.text("type").orEmpty())
            val name = if (room.isOneToOne) room.title else WatchRemoteProtocol.cleanMediaText(row.text("displayName"))
            BeeperMessage(
                id = row.text("originalId")?.ifEmpty { null } ?: return@read null,
                atMs = row.number("timestamp"),
                sender = if (row.flag("isSentByMe")) "" else name.ifEmpty { "?" },
                text = BeeperChats.textOf(row.text("text_content"), media),
                stand = media?.let { context.getString(nameOf(it)) }.orEmpty(),
                isDeleted = row.flag("isDeleted"),
                reaction = BeeperChats.reactionOf(row.text("reactions")),
            )
        }?.ifEmpty { null }
    }

    @StringRes
    private fun nameOf(media: BeeperMedia): Int = when (media) {
        BeeperMedia.PHOTO -> R.string.watch_remote_beeper_photo
        BeeperMedia.VIDEO -> R.string.watch_remote_beeper_video
        BeeperMedia.VOICE -> R.string.watch_remote_beeper_voice
        BeeperMedia.STICKER -> R.string.watch_remote_beeper_sticker
        BeeperMedia.FILE -> R.string.watch_remote_beeper_file
    }

    /** False when Beeper has not taken the message. */
    fun send(context: Context, room: BeeperRoom, text: String): Boolean = try {
        context.contentResolver.insert(uriOf("messages", "roomId" to room.id, "text" to text), ContentValues()) != null
    } catch (e: RuntimeException) {
        Log.w(TAG, "Beeper did not send: ${e.javaClass.simpleName}")
        false
    }

    private var observer: ContentObserver? = null

    /** Calls [onChanged] whenever something moves in a conversation, for as long as this process lives. */
    @Synchronized
    fun follow(context: Context, onChanged: () -> Unit) {
        if (observer != null || !canRead(context)) return
        val watcher = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = onChanged()
        }
        try {
            context.applicationContext.contentResolver.registerContentObserver(uriOf("chats"), true, watcher)
            observer = watcher
        } catch (e: RuntimeException) {
            Log.w(TAG, "Beeper cannot be followed: ${e.javaClass.simpleName}")
        }
    }

    private fun uriOf(path: String, vararg parameters: Pair<String, String>): Uri {
        val builder = Uri.Builder().scheme("content").authority(AUTHORITY).appendEncodedPath(path)
        for ((name, value) in parameters) builder.appendQueryParameter(name, value)
        return builder.build()
    }

    /** Another app answers here: anything may go wrong with it, and none of it is to stop this one. */
    private fun <T : Any> read(context: Context, uri: Uri, rowOf: (Cursor) -> T?): List<T>? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val rows = mutableListOf<T>()
            while (cursor.moveToNext()) rowOf(cursor)?.let { rows += it }
            rows
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Beeper did not answer: ${e.javaClass.simpleName}")
        null
    }

    private fun Cursor.text(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let { getString(it) }

    private fun Cursor.number(column: String): Long = getColumnIndex(column).takeIf { it >= 0 }?.let { getLong(it) } ?: 0

    private fun Cursor.flag(column: String): Boolean = text(column).let { it == "1" || it.equals("true", ignoreCase = true) }
}
