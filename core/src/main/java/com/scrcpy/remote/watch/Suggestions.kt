package com.scrcpy.remote.watch

import java.security.MessageDigest

/** [timed] is true when the text gives a length or a number of views, and nothing an ad or a Short says. */
data class Suggestion(val id: String, val title: String, val subtitle: String, val timed: Boolean)

/**
 * Reads the text YouTube gives screen readers for each video it suggests: one line with the
 * title, the length, the channel, the views and the age, such as "Title - 4 minutes, 5 seconds -
 * Go to channel - Name - 2M views - 3 days ago - play video". Its words change with the language
 * and its format with the version, so only its shape is relied on.
 */
object Suggestions {
    private val dashes = Regex("[\\s\\u00A0][-\u2013\u2014\u00B7\u2022][\\s\\u00A0]")
    private val commas = Regex(",\\s")
    private val amount = Regex("\\d[\\d.,\\s\\u00A0\\u202F]*\\p{L}.*|\\d+(:\\d\\d)+")

    /** A whole part of the text of an ad, in English and in French. */
    private val ad = Regex(
        "(sponsored|sponsoris\u00E9e?s?|ad|annonce|publicit\u00E9|install|installer|download|t\u00E9l\u00E9charger|learn more|en savoir plus)",
        RegexOption.IGNORE_CASE,
    )
    private val short = Regex("\\bshort\\b", RegexOption.IGNORE_CASE)

    /** Null for anything that does not look like a video. */
    fun read(description: String): Suggestion? {
        val line = WatchRemoteProtocol.cleanQuery(description.replace('\n', ' ').take(MAX_DESCRIPTION)) ?: return null
        val parts = split(line, dashes) ?: split(line, commas) ?: return null
        // A title may hold a dash, but the length is the first part that starts with a number.
        val length = (1 until parts.size).firstOrNull { amount.matches(parts[it]) }
        val title = WatchRemoteProtocol.cleanMediaText(
            if (length == null) parts.first() else parts.take(length).joinToString(" - "),
        ).ifEmpty { return null }
        val channel = if (length == null) null else {
            parts.drop(length + 1).takeWhile { !amount.matches(it) }.take(2).lastOrNull()
        }
        val subtitle = WatchRemoteProtocol.cleanMediaText(
            listOfNotNull(channel, length?.let(parts::get)).joinToString(" \u00B7 "),
        )
        val timed = length != null && parts.none { ad.matches(it) } && !short.containsMatchIn(parts.last())
        return Suggestion(idOf(title, channel.orEmpty()), title, subtitle, timed)
    }

    private fun split(line: String, separator: Regex): List<String>? =
        line.split(separator).map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.size >= 3 }

    /** The same for the same video, wherever the page has been scrolled to. */
    private fun idOf(title: String, channel: String): String =
        MessageDigest.getInstance("SHA-256").digest("$title\n$channel".toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }

    /** What [WatchRemoteProtocol.cleanQuery] keeps. */
    private const val MAX_DESCRIPTION = 400
}
