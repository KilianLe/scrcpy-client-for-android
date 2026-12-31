package com.scrcpy.remote.wear

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ClaudePage

/** How far the crown is turned, in [pixels], to change the volume by one step. */
internal enum class CrownPace(@param:StringRes val label: Int, val pixels: Float) {
    SLOW(R.string.remote_crown_slow, 96f),
    NORMAL(R.string.remote_normal, 48f),
    FAST(R.string.remote_crown_fast, 24f),
}

/** What the watch face shows before the rest. */
internal enum class FaceFirst(@param:StringRes val label: Int) {
    /** What is most useful at that moment. */
    AUTO(R.string.remote_automatic),
    MESSAGES(R.string.remote_messages),
    PLAYING(R.string.remote_media),
    TICKET(R.string.remote_tickets),
}

/** What the user has chosen in the settings of the watch. */
internal data class WatchChoices(
    val lyricsFirst: Boolean = false,
    val movesTitles: Boolean = true,
    val crown: CrownPace = CrownPace.NORMAL,
    val loadsPictures: Boolean = true,
    /** Reading a conversation opens it on the phone, to show all of it. */
    val opensChats: Boolean = true,
    /** The others see that a conversation was read here. */
    val tellsRead: Boolean = true,
    val faceFirst: FaceFirst = FaceFirst.AUTO,
    val claudeFirst: ClaudePage = ClaudePage.CODE,
) {
    fun opens(chat: Chat): Boolean = opensChats && opensByItself(chat)
}

internal class WatchSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_settings", Context.MODE_PRIVATE)

    fun load(): WatchChoices {
        val usual = WatchChoices()
        return WatchChoices(
            lyricsFirst = prefs.getBoolean(KEY_LYRICS, usual.lyricsFirst),
            movesTitles = prefs.getBoolean(KEY_TITLES, usual.movesTitles),
            crown = prefs.choice(KEY_CROWN, usual.crown),
            loadsPictures = prefs.getBoolean(KEY_PICTURES, usual.loadsPictures),
            opensChats = prefs.getBoolean(KEY_OPENS, usual.opensChats),
            tellsRead = prefs.getBoolean(KEY_TELLS_READ, usual.tellsRead),
            faceFirst = prefs.choice(KEY_FACE, usual.faceFirst),
            claudeFirst = prefs.choice(KEY_CLAUDE, usual.claudeFirst),
        )
    }

    fun save(choices: WatchChoices) {
        prefs.edit()
            .putBoolean(KEY_LYRICS, choices.lyricsFirst)
            .putBoolean(KEY_TITLES, choices.movesTitles)
            .putString(KEY_CROWN, choices.crown.name)
            .putBoolean(KEY_PICTURES, choices.loadsPictures)
            .putBoolean(KEY_OPENS, choices.opensChats)
            .putBoolean(KEY_TELLS_READ, choices.tellsRead)
            .putString(KEY_FACE, choices.faceFirst.name)
            .putString(KEY_CLAUDE, choices.claudeFirst.name)
            .apply()
    }

    private companion object {
        const val KEY_LYRICS = "lyrics"
        const val KEY_TITLES = "titles"
        const val KEY_CROWN = "crown"
        const val KEY_PICTURES = "pictures"
        const val KEY_OPENS = "opens"
        const val KEY_TELLS_READ = "tells_read"
        const val KEY_FACE = "face"
        const val KEY_CLAUDE = "claude"
    }
}

/** What was saved under [key], unless there is nothing or something else there. */
private inline fun <reified T : Enum<T>> SharedPreferences.choice(key: String, usual: T): T =
    getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: usual

/** The choice after this one, and the first one after the last. */
internal inline fun <reified T : Enum<T>> T.following(): T = enumValues<T>().let { it[(ordinal + 1) % it.size] }
