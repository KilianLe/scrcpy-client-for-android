package com.scrcpy.remote.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.scrcpy.remote.watch.CatalogueAnswers
import com.scrcpy.remote.watch.Chapters
import com.scrcpy.remote.watch.FoundResult
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.VideoDetails
import com.scrcpy.remote.watch.WatchRemoteProtocol
import com.scrcpy.remote.watch.WatchSearchUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Short requests to the public services behind the watch remote. Blocking: not for the main thread. */
internal object RemoteHttp {
    class Answer(val code: Int, val body: ByteArray) {
        val ok get() = code == HttpURLConnection.HTTP_OK
        fun text() = body.toString(Charsets.UTF_8)
    }

    fun get(
        address: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = 512 * 1024,
        timeoutMs: Int = 2_500,
    ): Answer {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            val code = connection.responseCode
            return Answer(code, if (code == HttpURLConnection.HTTP_OK) read(connection, maxBytes) else ByteArray(0))
        } finally {
            connection.disconnect()
        }
    }

    private fun read(connection: HttpURLConnection, maxBytes: Int): ByteArray = connection.inputStream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxBytes) throw IOException("Answer too long")
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
}

/**
 * Looks a dictated search up so that the watch can offer a choice: Deezer's public catalogue, and
 * YouTube's official one with the user's own key. Null means the service could not be asked.
 */
internal object SearchCatalogue {
    private const val TAG = "SearchCatalogue"
    private const val PICTURE_TIMEOUT_MS = 1_500

    /** They fill the width of the watch, but twelve of them have to fit in one message. */
    private const val VIDEO_WIDTH = 160
    private const val MAX_PICTURE_BYTES = 64 * 1024

    suspend fun deezer(query: String): List<RemoteResult>? = coroutineScope {
        val (artists, tracks, albums, playlists) = listOf(
            ResultKind.ARTIST to 3,
            ResultKind.TRACK to 6,
            ResultKind.ALBUM to 2,
            ResultKind.PLAYLIST to 2,
        ).map { (kind, limit) ->
            async(Dispatchers.IO) { askDeezer(kind, WatchSearchUrls.deezerCatalogue(kind, query, limit)) }
        }.awaitAll()
        if (artists == null && tracks == null && albums == null && playlists == null) return@coroutineScope null
        withPictures(
            CatalogueAnswers.arrange(
                query, artists.orEmpty(), tracks.orEmpty(), albums.orEmpty(), playlists.orEmpty(),
            ),
        )
    }

    suspend fun artist(id: String): List<RemoteResult>? = coroutineScope {
        val tracks = async(Dispatchers.IO) { askDeezer(ResultKind.TRACK, WatchSearchUrls.deezerArtistTracks(id, 7)) }
        val albums = async(Dispatchers.IO) { askDeezer(ResultKind.ALBUM, WatchSearchUrls.deezerArtistAlbums(id, 4)) }
        val foundTracks = tracks.await()
        val foundAlbums = albums.await()
        if (foundTracks == null && foundAlbums == null) return@coroutineScope null
        withPictures(foundTracks.orEmpty() + foundAlbums.orEmpty())
    }

    /** Remembers in [store] whether YouTube turned the key down, for the settings screen to say so. */
    suspend fun youTube(query: String, key: String, store: RemoteShortcutStore): List<RemoteResult>? {
        val answer = withContext(Dispatchers.IO) {
            ask { RemoteHttp.get(WatchSearchUrls.youTubeCatalogue(query), youTubeHeaders(key)) }
        } ?: return null
        store.youTubeKeyRefused = answer.code in keyRefusals
        return if (answer.ok) withPictures(CatalogueAnswers.youTube(answer.text())) else null
    }

    /** The id of a video that YouTube suggested, and named without giving its address. */
    suspend fun videoCalled(video: RemoteResult, key: String, store: RemoteShortcutStore): String? {
        val query = WatchRemoteProtocol.cleanQuery("${video.title} ${video.subtitle.substringBefore(" \u00B7 ")}") ?: return null
        val answer = withContext(Dispatchers.IO) {
            ask { RemoteHttp.get(WatchSearchUrls.youTubeCatalogue(query), youTubeHeaders(key)) }
        } ?: return null
        store.youTubeKeyRefused = answer.code in keyRefusals
        return if (answer.ok) CatalogueAnswers.called(CatalogueAnswers.youTube(answer.text()), video.title) else null
    }

    /** The video the watch last opened, which spares a search when its chapters are asked for. */
    @Volatile
    var lastVideoId: String? = null

    private var chaptersOf: Pair<String, List<LyricLine>>? = null

    /** The chapters of the video called [title], which YouTube's app does not name any further. */
    suspend fun chapters(
        title: String,
        channel: String,
        durationMs: Long,
        key: String,
        store: RemoteShortcutStore,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        val video = "$title $durationMs"
        chaptersOf?.takeIf { it.first == video }?.let { return@withContext it.second }
        val found = lastVideoId?.let { details(listOf(it), key) }?.let { CatalogueAnswers.playing(it, title, durationMs) }
            ?: run {
                val answer = ask {
                    RemoteHttp.get(WatchSearchUrls.youTubeCatalogue("$title $channel".trim()), youTubeHeaders(key))
                } ?: return@withContext emptyList()
                store.youTubeKeyRefused = answer.code in keyRefusals
                if (!answer.ok) return@withContext emptyList()
                val ids = CatalogueAnswers.youTube(answer.text()).map { it.result.id }.ifEmpty { return@withContext emptyList() }
                val videos = details(ids, key) ?: return@withContext emptyList()
                CatalogueAnswers.playing(videos, title, durationMs)
            }
        val chapters = found?.let { Chapters.parse(it.description, durationMs) }.orEmpty()
        chaptersOf = video to chapters
        chapters
    }

    private fun details(ids: List<String>, key: String): List<VideoDetails>? =
        ask { RemoteHttp.get(WatchSearchUrls.youTubeVideos(ids), youTubeHeaders(key)) }
            ?.takeIf { it.ok }?.let { CatalogueAnswers.videos(it.text()) }

    private val keyRefusals = setOf(400, 403, 429)

    private fun youTubeHeaders(key: String) = mapOf("X-Goog-Api-Key" to key)

    private fun askDeezer(kind: ResultKind, address: String): List<FoundResult>? =
        ask { RemoteHttp.get(address) }?.takeIf { it.ok }?.let { CatalogueAnswers.deezer(kind, it.text()) }

    private inline fun ask(request: () -> RemoteHttp.Answer): RemoteHttp.Answer? = try {
        request()
    } catch (e: IOException) {
        // The message can hold the address, and with it what was dictated.
        Log.w(TAG, "A catalogue could not be read: ${e.javaClass.simpleName}")
        null
    }

    private suspend fun withPictures(found: List<FoundResult>): List<RemoteResult> = coroutineScope {
        found.take(WatchRemoteProtocol.MAX_RESULTS).map { row ->
            async(Dispatchers.IO) { row.result.copy(picture = row.pictureUrl?.let { picture(row.result.kind, it) }) }
        }.awaitAll()
    }

    private fun picture(kind: ResultKind, address: String): String? {
        val answer = ask {
            RemoteHttp.get(address, maxBytes = MAX_PICTURE_BYTES, timeoutMs = PICTURE_TIMEOUT_MS)
        }?.takeIf { it.ok } ?: return null
        val full = BitmapFactory.decodeByteArray(answer.body, 0, answer.body.size) ?: return null
        // YouTube's smallest pictures are 4:3, with black bands above and below the 16:9 video.
        val height = if (kind == ResultKind.VIDEO) minOf(full.height, full.width * 9 / 16) else full.height
        val cropped = Bitmap.createBitmap(full, 0, (full.height - height) / 2, full.width, height)
        val small = if (kind == ResultKind.VIDEO && cropped.width > VIDEO_WIDTH) {
            Bitmap.createScaledBitmap(cropped, VIDEO_WIDTH, VIDEO_WIDTH * 9 / 16, true)
        } else {
            cropped
        }
        return listOf(65, 50, 35, 20).firstNotNullOfOrNull { quality ->
            val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            Base64.encodeToString(jpeg, Base64.NO_WRAP).takeIf { it.length <= WatchRemoteProtocol.MAX_PICTURE_LENGTH }
        }
    }
}
