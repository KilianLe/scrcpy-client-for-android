package com.scrcpy.remote.wear

import android.content.Context
import com.scrcpy.remote.watch.WatchRemoteProtocol

/** The last requests dictated for Claude, to send them again. Only on the watch, and in no backup. */
internal class PromptStore(context: Context) {
    private val prefs = context.getSharedPreferences("wear_prompts", Context.MODE_PRIVATE)

    /** The latest first. */
    fun load(): List<String> = prefs.getString(KEY_PROMPTS, null)?.split('\n').orEmpty()
        .filter { it.isNotEmpty() && WatchRemoteProtocol.cleanPrompt(it) == it }

    fun add(prompt: String): List<String> = withLatest(load(), prompt)
        .also { prefs.edit().putString(KEY_PROMPTS, it.joinToString("\n")).apply() }

    fun clear() = prefs.edit().clear().apply()

    companion object {
        private const val KEY_PROMPTS = "prompts"
        const val MAX_PROMPTS = 8

        fun withLatest(prompts: List<String>, prompt: String): List<String> =
            (listOf(prompt) + prompts.filter { it != prompt }).take(MAX_PROMPTS)
    }
}
