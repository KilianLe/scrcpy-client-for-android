package com.scrcpy.remote.companion

import android.content.Context
import android.content.Intent
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.PhoneSetting
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.StoredShortcut
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.text.Collator

internal data class InstalledApp(val packageName: String, val label: String)

/** The shortcuts shown on the watch, chosen on the phone. */
internal class RemoteShortcutStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("watch_remote_prefs", Context.MODE_PRIVATE)

    /** The user's own key to YouTube's search. Kept out of backups, like everything in this file. */
    var youTubeKey: String?
        get() = prefs.getString(KEY_YOUTUBE_KEY, null)
        set(value) = prefs.edit().putString(KEY_YOUTUBE_KEY, value).remove(KEY_YOUTUBE_REFUSED).apply()

    /** YouTube turned the key down at the last search: wrong key, or no more searches today. */
    var youTubeKeyRefused: Boolean
        get() = prefs.getBoolean(KEY_YOUTUBE_REFUSED, false)
        set(value) = prefs.edit().putBoolean(KEY_YOUTUBE_REFUSED, value).apply()

    /** Whether the phone may turn wireless debugging back on when the watch asks for its screen. */
    var switchesDebugging: Boolean
        get() = prefs.getBoolean(KEY_SWITCHES_DEBUGGING, false)
        set(value) = prefs.edit().putBoolean(KEY_SWITCHES_DEBUGGING, value).apply()

    /** Known to this app, to the watch and to the relay. Null when the user wants no relay. */
    var relaySecret: String?
        get() = prefs.getString(KEY_RELAY_SECRET, null)
        set(value) = prefs.edit().putString(KEY_RELAY_SECRET, value).apply()

    /** The apps whose messages go to the watch: none until the user chooses them, one by one. */
    var messageApps: Set<String>
        get() = prefs.getStringSet(KEY_MESSAGE_APPS, null).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet(KEY_MESSAGE_APPS, value).apply()

    /** Those whose pages may be read on the screen too: Snapchat only gives its notifications. */
    val readApps: Set<String> get() = messageApps - SNAPCHAT

    /** Chosen on the watch. */
    fun isOn(setting: PhoneSetting): Boolean = prefs.getBoolean(keyOf(setting), true)

    fun change(setting: PhoneSetting, on: Boolean) = prefs.edit().putBoolean(keyOf(setting), on).apply()

    private fun keyOf(setting: PhoneSetting) = "setting_" + setting.name

    /** Where wireless debugging was last found, or 0. */
    var debugPort: Int
        get() = prefs.getInt(KEY_DEBUG_PORT, 0)
        set(value) = prefs.edit().putInt(KEY_DEBUG_PORT, value).apply()

    /** See [LastVideo]. */
    var lastVideo: MediaState?
        get() = prefs.getString(KEY_LAST_VIDEO, null)
            ?.let { WatchRemoteProtocol.decodeReply(it.toByteArray(Charsets.UTF_8)) }?.media
        set(value) {
            val row = value?.let { RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.LAST_VIDEO, media = it) }
                ?.let { WatchRemoteProtocol.encodeReply(it).toString(Charsets.UTF_8) }
            prefs.edit().putString(KEY_LAST_VIDEO, row).apply()
        }

    /** The saved list, or the default one, without the apps this phone does not have. */
    fun load(): List<StoredShortcut> {
        val stored = prefs.getString(KEY_SHORTCUTS, null)?.let(StoredShortcuts::decode) ?: StoredShortcuts.defaults
        return stored.filter { shortcut ->
            shortcut.packageName?.let { appContext.packageManager.getLaunchIntentForPackage(it) != null } ?: true
        }
    }

    fun save(shortcuts: List<StoredShortcut>) {
        prefs.edit().putString(KEY_SHORTCUTS, StoredShortcuts.encode(shortcuts)).apply()
    }

    fun reset() {
        prefs.edit().remove(KEY_SHORTCUTS).apply()
    }

    fun installedApps(): List<InstalledApp> {
        val packageManager = appContext.packageManager
        val launchers = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launchers, 0)
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .filter { it.packageName != appContext.packageName }
            .distinctBy { it.packageName }
            .sortedWith(compareBy<InstalledApp, String>(Collator.getInstance()) { it.label })
    }

    companion object {
        /** Its messages and its snaps may go away once seen, and it locks the accounts of those who use tools on it. */
        private const val SNAPCHAT = "com.snapchat.android"

        private const val KEY_SHORTCUTS = "shortcuts"
        private const val KEY_YOUTUBE_KEY = "youtube_key"
        private const val KEY_YOUTUBE_REFUSED = "youtube_key_refused"
        private const val KEY_SWITCHES_DEBUGGING = "switches_debugging"
        private const val KEY_RELAY_SECRET = "relay_secret"
        private const val KEY_DEBUG_PORT = "debug_port"
        private const val KEY_MESSAGE_APPS = "message_apps"
        private const val KEY_LAST_VIDEO = "last_video"
        private val youTubeKeyPattern = Regex("[A-Za-z0-9._-]{20,200}")

        fun isYouTubeKey(text: String): Boolean = youTubeKeyPattern.matches(text)
    }
}
