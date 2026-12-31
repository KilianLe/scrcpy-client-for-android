package com.scrcpy.remote.wear

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.Chats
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

/** What a notification of a message can propose, in this order. */
internal enum class ChatButton(@param:StringRes val label: Int) {
    REACT(R.string.remote_chat_react),
    REPLY(R.string.remote_chat_reply),
    READ(R.string.remote_chat_read),
    MUTE(R.string.remote_chat_mute),
}

/**
 * How a new message is felt. Android ties it to a channel for good, so each one has its [channel].
 * [pattern] is in milliseconds, first of rest and then of vibration; null leaves it to the watch.
 */
internal enum class Buzz(@param:StringRes val label: Int, val channel: String, val pattern: List<Long>?) {
    NORMAL(R.string.remote_normal, "messages", null),
    SOFT(R.string.remote_buzz_soft, "messages_soft", listOf(0, 60)),
    STRONG(R.string.remote_buzz_strong, "messages_strong", listOf(0, 300, 150, 300, 150, 300)),
    NONE(R.string.remote_buzz_none, "messages_still", emptyList()),
}

/** The notifications of one app. */
internal data class AppAlerts(val buttons: Set<ChatButton> = ChatButton.entries.toSet(), val buzz: Buzz = Buzz.NORMAL) {
    fun with(button: ChatButton, on: Boolean): AppAlerts = copy(buttons = if (on) buttons + button else buttons - button)

    fun encode(): String = buttons.sorted().joinToString(",") { it.name } + "|" + buzz.name

    companion object {
        fun decode(text: String): AppAlerts {
            val names = text.substringBefore('|').split(',')
            return AppAlerts(
                buttons = ChatButton.entries.filter { it.name in names }.toSet(),
                buzz = Buzz.entries.firstOrNull { it.name == text.substringAfter('|') } ?: Buzz.NORMAL,
            )
        }
    }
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
    /** Answers ready to send, or null for those that come with the app. */
    val answers: List<String>? = null,
    /** By the names of the apps; the others have the usual ones. */
    val alerts: Map<String, AppAlerts> = emptyMap(),
) {
    fun alertsOf(app: String): AppAlerts = alerts[app] ?: AppAlerts()

    fun answers(context: Context): List<String> =
        answers ?: context.resources.getStringArray(R.array.remote_message_answers).toList()

    fun opens(chat: Chat): Boolean = opensChats && opensByItself(chat) && !chat.isWhole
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
            answers = prefs.getString(KEY_ANSWERS, null)?.split('\n')?.filter { it.isNotEmpty() },
            alerts = prefs.all.filterKeys { it.startsWith(KEY_APP) }
                .map { (key, text) -> key.removePrefix(KEY_APP) to AppAlerts.decode(text.toString()) }.toMap(),
        )
    }

    fun save(choices: WatchChoices) {
        val edit = prefs.edit()
        for ((app, alerts) in choices.alerts) edit.putString(KEY_APP + app, alerts.encode())
        edit.putString(KEY_ANSWERS, choices.answers?.joinToString("\n"))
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
        const val KEY_ANSWERS = "answers"
        const val KEY_APP = "app:"
    }
}

/** The conversations whose messages come without a word for a while, by their ids, which tell nothing of them. */
internal class MutedChats(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("muted", Context.MODE_PRIVATE)

    /** Until when each one is. */
    fun all(now: Long = System.currentTimeMillis()): Map<String, Long> =
        prefs.all.mapNotNull { (id, until) -> (until as? Long)?.takeIf { Chats.isValidId(id) && it > now }?.let { id to it } }.toMap()

    fun mute(id: String, now: Long = System.currentTimeMillis()) = save(all(now) + (id to now + MUTE_MS))

    fun unmute(id: String) = save(all() - id)

    private fun save(muted: Map<String, Long>) {
        val edit = prefs.edit().clear()
        muted.forEach { (id, until) -> edit.putLong(id, until) }
        edit.apply()
    }

    private companion object {
        const val MUTE_MS = 60 * 60_000L
    }
}

/** What was saved under [key], unless there is nothing or something else there. */
private inline fun <reified T : Enum<T>> SharedPreferences.choice(key: String, usual: T): T =
    getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: usual

/** The choice after this one, and the first one after the last. */
internal inline fun <reified T : Enum<T>> T.following(): T = enumValues<T>().let { it[(ordinal + 1) % it.size] }
