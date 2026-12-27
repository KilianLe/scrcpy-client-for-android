package com.scrcpy.remote.companion

import android.content.Context
import android.content.Intent
import com.scrcpy.remote.watch.StoredShortcut
import com.scrcpy.remote.watch.StoredShortcuts
import java.text.Collator

internal data class InstalledApp(val packageName: String, val label: String)

/** The shortcuts shown on the watch, chosen on the phone. */
internal class RemoteShortcutStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("watch_remote_prefs", Context.MODE_PRIVATE)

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

    private companion object {
        const val KEY_SHORTCUTS = "shortcuts"
    }
}
