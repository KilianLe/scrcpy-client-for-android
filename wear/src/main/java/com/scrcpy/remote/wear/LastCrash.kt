package com.scrcpy.remote.wear

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context

/**
 * Why the app last closed by itself, for the user to read out. It only holds the names of the
 * error and of the code: an error's own message could hold what was dictated.
 */
internal object LastCrash {
    private const val PREFS = "wear_last_crash"
    private const val KEY_CRASH = "crash"
    private const val KEY_SEEN_EXIT = "seen_exit"
    private const val MAX_FRAMES = 3
    private var watching = false

    fun watch(context: Context) {
        if (watching) return
        watching = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Written at once: the process is about to end.
            runCatching { prefs.edit().putString(KEY_CRASH, describe(error)).commit() }
            system?.uncaughtException(thread, error)
        }
    }

    /** Null when there is nothing new to say. */
    fun take(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val crash = prefs.getString(KEY_CRASH, null)
        val exit = context.getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(null, 0, 1)
            ?.firstOrNull()
            ?.takeIf { it.timestamp > prefs.getLong(KEY_SEEN_EXIT, 0) }
        prefs.edit().apply {
            remove(KEY_CRASH)
            if (exit != null) putLong(KEY_SEEN_EXIT, exit.timestamp)
        }.apply()
        return crash ?: when (exit?.reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            else -> null
        }
    }

    internal fun describe(error: Throwable): String {
        val root = generateSequence(error) { it.cause }.take(10).last()
        val frames = root.stackTrace
        val own = frames.filter { it.className.startsWith("com.scrcpy.remote") }
        val shown = (frames.take(1) + own).distinct().take(MAX_FRAMES)
        return (listOf(root.javaClass.simpleName) + shown.map {
            "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
        }).joinToString("\n")
    }
}
