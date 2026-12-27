package com.scrcpy.remote.watch

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.Normalizer
import java.util.Locale

/** An artist or a track of the Deezer catalogue. Only its number is taken from Deezer's answer. */
data class DeezerItem(val kind: Kind, val id: Long) {
    enum class Kind(val path: String) { ARTIST("artist"), TRACK("track") }

    /** The form Deezer's own app registers for; it has none for a text search. */
    fun appUrl(): String = "deezer://www.deezer.com/${kind.path}/$id?autoplay=true"

    fun webUrl(): String = "https://www.deezer.com/${kind.path}/$id"
}

object DeezerSearch {
    /** The artist when the query is exactly a name, otherwise the first track; null if none fits. */
    fun bestMatch(query: String, answer: String): DeezerItem? {
        val root = try {
            Json.parseToJsonElement(answer) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        val tracks = (root?.get("data") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val wanted = simplify(query)
        val artist = tracks.mapNotNull { it["artist"] as? JsonObject }
            .firstOrNull { simplify((it["name"] as? JsonPrimitive)?.content.orEmpty()) == wanted }
        artist?.let(::idOf)?.let { return DeezerItem(DeezerItem.Kind.ARTIST, it) }
        return tracks.firstNotNullOfOrNull(::idOf)?.let { DeezerItem(DeezerItem.Kind.TRACK, it) }
    }

    private fun idOf(item: JsonObject): Long? = (item["id"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }

    /** Dictation writes "Édith Piaf" where the catalogue has "Edith Piaf". */
    private fun simplify(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}
