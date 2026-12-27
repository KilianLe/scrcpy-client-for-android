package com.scrcpy.remote.companion

import android.util.Log
import com.scrcpy.remote.watch.DeezerItem
import com.scrcpy.remote.watch.DeezerSearch
import com.scrcpy.remote.watch.WatchSearchUrls
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks a dictated search up in Deezer's public catalogue, because the Deezer app has no link for a
 * search, only for an artist or a track. Only the dictated text is sent. Call it off the main thread.
 */
internal object DeezerCatalogue {
    private const val TAG = "DeezerCatalogue"
    private const val TIMEOUT_MS = 2_500
    private const val MAX_ANSWER_BYTES = 256 * 1024

    fun find(query: String): DeezerItem? = try {
        val connection = URL(WatchSearchUrls.deezerCatalogue(query)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                DeezerSearch.bestMatch(query, read(connection))
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        // The message can hold the address, and with it what was dictated.
        Log.w(TAG, "Deezer's catalogue could not be read: ${e.javaClass.simpleName}")
        null
    }

    private fun read(connection: HttpURLConnection): String = connection.inputStream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_ANSWER_BYTES) throw IOException("Answer too long")
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8")
    }
}
