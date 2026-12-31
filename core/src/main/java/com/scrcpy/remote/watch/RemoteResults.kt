package com.scrcpy.remote.watch

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URISyntaxException
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

private val deezerIdPattern = Regex("[1-9][0-9]{0,14}")
private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val suggestionIdPattern = Regex("[0-9a-f]{16}")

/**
 * What a list can hold: a YouTube video, one of the four things Deezer has a link for, or a video
 * that YouTube itself suggests, which has no address, see [Suggestions].
 */
enum class ResultKind {
    ARTIST, TRACK, ALBUM, PLAYLIST, VIDEO, SUGGESTION;

    val isVideo: Boolean get() = this == VIDEO || this == SUGGESTION

    fun isValidId(id: String): Boolean = when (this) {
        VIDEO -> videoIdPattern
        SUGGESTION -> suggestionIdPattern
        else -> deezerIdPattern
    }.matches(id)
}

/** One row of a search as the watch shows it. */
data class RemoteResult(
    val kind: ResultKind,
    val id: String,
    val title: String,
    /** The artist or the channel; empty when there is none. */
    val subtitle: String = "",
    /** A small JPEG picture in Base64. */
    val picture: String? = null,
)

/**
 * Deezer has no link for the moods of its Flow, only for the Flow itself. The others open the
 * playlist that Deezer's own editors keep for that mood.
 */
enum class DeezerMood(internal val path: String) {
    FLOW("user/me/flow"),
    CHILL("playlist/1925105902"),
    GOOD_MOOD("playlist/2268939442"),
    PARTY("playlist/1061059991"),
    MOTIVATION("playlist/7421024704"),
    FOCUS("playlist/8749343942"),
    ROMANCE("playlist/5163340024"),
    MELANCHOLY("playlist/1075547691"),
}

/** Addresses that open a result, except a suggestion, which has none. Built here from a checked id, never received from the watch. */
object ResultLinks {
    /** Null for the page that has no address: it is wherever YouTube was left. */
    fun youTubePage(page: VideoPage): String? = when (page) {
        VideoPage.HOME -> "https://www.youtube.com/"
        VideoPage.RELATED -> null
        VideoPage.HISTORY -> "https://www.youtube.com/feed/history"
        VideoPage.SUBSCRIPTIONS -> "https://www.youtube.com/feed/subscriptions"
        VideoPage.WATCH_LATER -> "https://www.youtube.com/playlist?list=WL"
    }

    fun app(kind: ResultKind, id: String): String =
        if (kind == ResultKind.VIDEO) video(id) else deezerApp(pathOf(kind, id))

    fun web(kind: ResultKind, id: String): String =
        if (kind == ResultKind.VIDEO) video(id) else deezerWeb(pathOf(kind, id))

    fun app(mood: DeezerMood): String = deezerApp(mood.path)

    fun web(mood: DeezerMood): String = deezerWeb(mood.path)

    private fun pathOf(kind: ResultKind, id: String) = "${kind.name.lowercase(Locale.ROOT)}/$id"

    /** Starts at [fromMs] when it is a whole second or more. */
    fun video(id: String, fromMs: Long = 0): String {
        val seconds = fromMs / 1_000
        return "https://www.youtube.com/watch?v=$id" + if (seconds > 0) "&t=${seconds}s" else ""
    }

    /** The form Deezer's own app registers for. */
    private fun deezerApp(path: String) = "deezer://www.deezer.com/$path?autoplay=true"

    private fun deezerWeb(path: String) = "https://www.deezer.com/$path"
}

/** [pictureUrl] stays on the phone, which sends the picture itself. */
data class FoundResult(val result: RemoteResult, val pictureUrl: String?)

/** Reads the answers of Deezer's and YouTube's catalogues; anything unexpected is left out. */
object CatalogueAnswers {
    fun deezer(kind: ResultKind, answer: String): List<FoundResult> = rows(answer, "data").mapNotNull { row ->
        val artist = row.child("artist")?.text("name").orEmpty()
        val picture = when (kind) {
            ResultKind.TRACK -> row.child("album")?.text("cover_small")
            ResultKind.ALBUM -> row.text("cover_small")
            else -> row.text("picture_small")
        }
        found(
            kind = kind,
            id = (row["id"] as? JsonPrimitive)?.content,
            title = row.text(if (kind == ResultKind.ARTIST) "name" else "title"),
            subtitle = if (kind == ResultKind.TRACK || kind == ResultKind.ALBUM) artist else "",
            pictureUrl = picture,
        )
    }

    fun youTube(answer: String): List<FoundResult> = rows(answer, "items").mapNotNull { row ->
        val snippet = row.child("snippet") ?: return@mapNotNull null
        found(
            kind = ResultKind.VIDEO,
            id = row.child("id")?.text("videoId"),
            title = snippet.text("title")?.let(::unescape),
            subtitle = snippet.text("channelTitle")?.let(::unescape).orEmpty(),
            pictureUrl = snippet.child("thumbnails")?.let { it.child("medium") ?: it.child("default") }?.text("url"),
        )
    }

    fun videos(answer: String): List<VideoDetails> = rows(answer, "items").mapNotNull { row ->
        val snippet = row.child("snippet") ?: return@mapNotNull null
        VideoDetails(
            title = snippet.text("title") ?: return@mapNotNull null,
            durationMs = row.child("contentDetails")?.text("duration")?.let(::isoDuration) ?: return@mapNotNull null,
            description = snippet.text("description").orEmpty(),
        )
    }

    /** The one that is playing: other videos can have its title, but hardly its length too. */
    fun playing(videos: List<VideoDetails>, title: String, durationMs: Long): VideoDetails? =
        videos.firstOrNull { simplify(it.title) == simplify(title) && abs(it.durationMs - durationMs) <= 2_000 }

    /** Whether [name] is this [title], which either side may have cut. */
    fun isCalled(name: String, title: String): Boolean {
        val (short, long) = listOf(simplify(name), simplify(title)).sortedBy { it.length }
        return short.isNotEmpty() && (short == long || (short.length >= MIN_CUT_TITLE && long.startsWith(short)))
    }

    /** The id of the one with this [title], which either side may have cut. */
    fun called(found: List<FoundResult>, title: String): String? {
        val wanted = simplify(title).ifEmpty { return null }
        return found.firstOrNull { simplify(it.result.title) == wanted }?.result?.id
            ?: found.firstOrNull {
                val name = simplify(it.result.title)
                minOf(name.length, wanted.length) >= MIN_CUT_TITLE && (name.startsWith(wanted) || wanted.startsWith(name))
            }?.result?.id
    }

    /** Shorter titles start like too many others. */
    private const val MIN_CUT_TITLE = 30

    /** "PT1H2M3S". */
    private fun isoDuration(text: String): Long? {
        val match = Regex("P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?").matchEntire(text) ?: return null
        val (days, hours, minutes, seconds) = match.destructured.toList().map { it.toLongOrNull() ?: 0L }
        return (((days * 24 + hours) * 60 + minutes) * 60 + seconds) * 1_000
    }

    /** An artist comes first when the search is exactly their name, otherwise the tracks do. */
    fun arrange(
        query: String,
        artists: List<FoundResult>,
        tracks: List<FoundResult>,
        albums: List<FoundResult>,
        playlists: List<FoundResult>,
    ): List<FoundResult> {
        val named = artists.filter { simplify(it.result.title) == simplify(query) }.take(1)
        return (named + tracks + (artists - named.toSet()).take(2) + albums + playlists)
            .distinctBy { it.result.kind to it.result.id }
            .take(WatchRemoteProtocol.MAX_RESULTS)
    }

    /** Pictures are only fetched from the two services' own picture servers. */
    fun isPictureAddress(url: String): Boolean = try {
        val uri = URI(url)
        val host = uri.host.orEmpty()
        uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            (host == "i.ytimg.com" || host.endsWith(".dzcdn.net"))
    } catch (_: URISyntaxException) {
        false
    }

    private fun found(
        kind: ResultKind,
        id: String?,
        title: String?,
        subtitle: String,
        pictureUrl: String?,
    ): FoundResult? {
        if (id == null || !kind.isValidId(id)) return null
        val cleanTitle = WatchRemoteProtocol.cleanMediaText(title).ifEmpty { return null }
        val result = RemoteResult(kind, id, cleanTitle, WatchRemoteProtocol.cleanMediaText(subtitle))
        return FoundResult(result, pictureUrl?.takeIf(::isPictureAddress))
    }

    private fun rows(answer: String, name: String): List<JsonObject> =
        (parseObject(answer)?.get(name) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    /** YouTube writes the titles of a search as HTML text. */
    private fun unescape(text: String): String = text
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

    /** Dictation writes "Édith Piaf" where the catalogue has "Edith Piaf". */
    private fun simplify(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}

/**
 * The chapters an author writes in the description of a video, one per line with its time. Those
 * YouTube works out by itself are not there. The conditions are YouTube's own: at least three,
 * in order, the first one at the very start.
 */
object Chapters {
    private val time = Regex("(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?!\\d)")
    private const val DASHES = " \t\u00A0-\u2013\u2014:|"
    private const val AROUND_TIME = "$DASHES()[]\u2022*.>"

    fun parse(description: String, durationMs: Long): List<LyricLine> {
        val chapters = mutableListOf<LyricLine>()
        for (row in description.lineSequence()) {
            val match = time.find(row) ?: continue
            val before = row.substring(0, match.range.first).trimEnd { it in AROUND_TIME }.trimStart { it in AROUND_TIME }
            val after = row.substring(match.range.last + 1).trimStart { it in AROUND_TIME }.trimEnd { it in DASHES }
            // A time in the middle of a sentence is not a chapter.
            if (before.isNotEmpty() && after.isNotEmpty() && !before.all { it.isDigit() }) continue
            val title = WatchRemoteProtocol.cleanLyric(after.ifEmpty { before })
            if (title.isEmpty()) continue
            val (hours, minutes, seconds) = match.destructured
            val atMs = ((hours.ifEmpty { "0" }.toLong() * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1_000
            if (chapters.isEmpty() && atMs != 0L) continue
            if (chapters.isNotEmpty() && atMs <= chapters.last().atMs) continue
            if (durationMs > 0 && atMs >= durationMs) break
            chapters += LyricLine(atMs, title)
        }
        return if (chapters.size >= 3) chapters.take(WatchRemoteProtocol.MAX_CHAPTERS) else emptyList()
    }
}

/** What YouTube's catalogue says of a video. */
data class VideoDetails(val title: String, val durationMs: Long, val description: String)

/** A line of a song, sung from [atMs] on, or a chapter of a video. An empty [text] is a pause. */
data class LyricLine(val atMs: Long, val text: String)

object Lyrics {
    /** Leaves room for the rest of the message, which the protocol limits. */
    private const val MAX_TOTAL_BYTES = 50_000

    private val timePattern = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")

    /** The timed lines of LRCLIB's answer; empty when it only has plain text, or none. */
    fun parse(answer: String): List<LyricLine> {
        val synced = parseObject(answer)?.text("syncedLyrics") ?: return emptyList()
        val lines = synced.split('\n').flatMap { row ->
            val times = timePattern.findAll(row).toList()
            val text = WatchRemoteProtocol.cleanLyric(row.replace(timePattern, ""))
            times.map { LyricLine(timeOf(it), text) }
        }.sortedBy { it.atMs }.take(WatchRemoteProtocol.MAX_LYRIC_LINES)
        var bytes = 0
        return lines.takeWhile {
            bytes += it.text.toByteArray(Charsets.UTF_8).size + 10
            bytes <= MAX_TOTAL_BYTES
        }
    }

    /** The line being sung at [positionMs], or -1 before the first one. */
    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int = lines.indexOfLast { it.atMs <= positionMs }

    private fun timeOf(match: MatchResult): Long {
        val (minutes, seconds, fraction) = match.destructured
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fraction.padEnd(3, '0').toLong()
    }
}

private fun parseObject(answer: String): JsonObject? = try {
    Json.parseToJsonElement(answer) as? JsonObject
} catch (_: SerializationException) {
    null
}

private fun JsonObject.child(name: String): JsonObject? = get(name) as? JsonObject

private fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
