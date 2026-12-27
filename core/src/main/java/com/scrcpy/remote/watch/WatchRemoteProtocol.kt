package com.scrcpy.remote.watch

import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** What the watch may ask for. A closed list: never a URL, a package name or an intent. */
sealed interface RemoteCommand {
    data class SearchYouTube(val query: String) : RemoteCommand
    data class SearchWeb(val query: String) : RemoteCommand
    data class SearchDeezer(val query: String) : RemoteCommand
    data class OpenShortcut(val id: String) : RemoteCommand
    data object ListShortcuts : RemoteCommand
}

data class RemoteRequest(val requestId: String, val command: RemoteCommand)

enum class RemoteStatus {
    /** The app was started on the phone. */
    OPENED,

    /** Android did not let the phone app open anything; a notification is waiting for a tap. */
    NEEDS_TAP,

    /** Neither the overlay nor the notification permission is granted on the phone. */
    NO_PERMISSION,
    LOCKED,
    NOT_FOUND,
    INVALID,
    ERROR,

    /** Answer to [RemoteCommand.ListShortcuts]. */
    SHORTCUTS,
}

/** Decides the picture on the watch and, for the known apps, how the phone opens them. */
enum class ShortcutKind { YOUTUBE, WEB, DEEZER, CLAUDE, SNCF, APP }

/** A shortcut as the watch sees it. */
data class RemoteShortcut(val id: String, val kind: ShortcutKind, val label: String)

data class RemoteReply(
    val requestId: String,
    val status: RemoteStatus,
    val shortcuts: List<RemoteShortcut> = emptyList(),
)

/**
 * Messages exchanged over the Wear OS Data Layer by the voice remote. Text lines, first the
 * version, then the request id, then the command or status, then its argument if it has one.
 * Decoding is strict: anything unexpected gives null rather than a repaired message.
 */
object WatchRemoteProtocol {
    const val PATH_COMMAND = "/scrcpy/remote/command"
    const val PATH_REPLY = "/scrcpy/remote/reply"

    const val MAX_QUERY_LENGTH = 200
    const val MAX_LABEL_LENGTH = 30

    /** The watch adds its own "Screen" button, which makes seven around the microphone. */
    const val MAX_SHORTCUTS = 6

    private const val VERSION = "1"
    private const val MAX_MESSAGE_BYTES = 4096
    private const val SEARCH_YOUTUBE = "SEARCH_YOUTUBE"
    private const val SEARCH_WEB = "SEARCH_WEB"
    private const val SEARCH_DEEZER = "SEARCH_DEEZER"
    private const val OPEN_SHORTCUT = "OPEN_SHORTCUT"
    private const val LIST_SHORTCUTS = "LIST_SHORTCUTS"

    private val requestIdPattern = Regex("[0-9a-f]{16}")
    private val shortcutIdPattern = Regex("[a-z0-9_]{1,40}")

    fun isValidShortcutId(id: String): Boolean = shortcutIdPattern.matches(id)

    /** One line of printable text of at most [MAX_QUERY_LENGTH] characters, or null if empty. */
    fun cleanQuery(raw: String): String? = cleanLine(raw, MAX_QUERY_LENGTH)

    fun cleanLabel(raw: String): String? = cleanLine(raw, MAX_LABEL_LENGTH)

    fun encodeRequest(request: RemoteRequest): ByteArray {
        val (name, argument) = when (val command = request.command) {
            is RemoteCommand.SearchYouTube -> SEARCH_YOUTUBE to command.query
            is RemoteCommand.SearchWeb -> SEARCH_WEB to command.query
            is RemoteCommand.SearchDeezer -> SEARCH_DEEZER to command.query
            is RemoteCommand.OpenShortcut -> OPEN_SHORTCUT to command.id
            RemoteCommand.ListShortcuts -> LIST_SHORTCUTS to null
        }
        return listOfNotNull(VERSION, request.requestId, name, argument)
            .joinToString("\n")
            .toByteArray(Charsets.UTF_8)
    }

    fun decodeRequest(data: ByteArray): RemoteRequest? {
        val lines = readLines(data) ?: return null
        val requestId = readRequestId(lines) ?: return null
        val name = lines.getOrNull(2) ?: return null
        val argument = lines.getOrNull(3)
        if (lines.size > 4) return null
        val command = when (name) {
            SEARCH_YOUTUBE -> validQuery(argument)?.let(RemoteCommand::SearchYouTube)
            SEARCH_WEB -> validQuery(argument)?.let(RemoteCommand::SearchWeb)
            SEARCH_DEEZER -> validQuery(argument)?.let(RemoteCommand::SearchDeezer)
            OPEN_SHORTCUT -> argument?.takeIf(::isValidShortcutId)?.let(RemoteCommand::OpenShortcut)
            LIST_SHORTCUTS -> if (argument == null) RemoteCommand.ListShortcuts else null
            else -> null
        } ?: return null
        return RemoteRequest(requestId, command)
    }

    /** The id of a message whose command was refused, so the watch can still be answered. */
    fun requestIdOf(data: ByteArray): String? = readLines(data)?.let(::readRequestId)

    fun encodeReply(reply: RemoteReply): ByteArray {
        val rows = reply.shortcuts.take(MAX_SHORTCUTS).map { "${it.id}\t${it.kind.name}\t${it.label}" }
        return (listOf(VERSION, reply.requestId, reply.status.name) + rows)
            .joinToString("\n")
            .toByteArray(Charsets.UTF_8)
    }

    fun decodeReply(data: ByteArray): RemoteReply? {
        val lines = readLines(data) ?: return null
        val requestId = readRequestId(lines) ?: return null
        val status = RemoteStatus.entries.firstOrNull { it.name == lines.getOrNull(2) } ?: return null
        val rows = lines.drop(3)
        if (rows.isNotEmpty() && status != RemoteStatus.SHORTCUTS) return null
        if (rows.size > MAX_SHORTCUTS) return null
        val shortcuts = rows.map { parseShortcut(it) ?: return null }
        return RemoteReply(requestId, status, shortcuts)
    }

    private fun parseShortcut(row: String): RemoteShortcut? {
        val fields = row.split('\t')
        if (fields.size != 3) return null
        val (id, kindName, label) = fields
        val kind = ShortcutKind.entries.firstOrNull { it.name == kindName } ?: return null
        if (!isValidShortcutId(id) || cleanLabel(label) != label) return null
        return RemoteShortcut(id, kind, label)
    }

    private fun validQuery(argument: String?): String? = argument?.takeIf { cleanQuery(it) == it }

    private fun readRequestId(lines: List<String>): String? =
        if (lines.first() != VERSION) null else lines.getOrNull(1)?.takeIf(requestIdPattern::matches)

    private fun readLines(data: ByteArray): List<String>? {
        if (data.isEmpty() || data.size > MAX_MESSAGE_BYTES) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data))
                .toString()
                .split('\n')
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun cleanLine(raw: String, maxLength: Int): String? {
        val printable = buildString(raw.length) {
            var index = 0
            while (index < raw.length) {
                val codePoint = raw.codePointAt(index)
                index += Character.charCount(codePoint)
                when (Character.getType(codePoint).toByte()) {
                    // Half of a surrogate pair cannot be encoded.
                    Character.SURROGATE -> Unit
                    Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> append(' ')
                    else -> appendCodePoint(codePoint)
                }
            }
        }
        val line = printable.replace(Regex("\\s+"), " ").trim()
        val end = if (line.length <= maxLength) {
            line.length
        } else if (Character.isHighSurrogate(line[maxLength - 1])) {
            maxLength - 1
        } else {
            maxLength
        }
        return line.substring(0, end).trim().ifEmpty { null }
    }
}

/** Addresses opened for a search. The query only ever travels percent-encoded. */
object WatchSearchUrls {
    fun youTube(query: String): String = "https://www.youtube.com/results?search_query=${encode(query)}"

    fun web(query: String): String = "https://www.google.com/search?q=${encode(query)}"

    fun deezer(query: String): String = "https://www.deezer.com/search/${encode(query)}"

    // URLEncoder writes a space as "+", which only means a space in a query string.
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
