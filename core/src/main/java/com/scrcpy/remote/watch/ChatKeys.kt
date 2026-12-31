package com.scrcpy.remote.watch

/**
 * What tells a conversation from the others of its app. Apps do not always give the same [shortcut]
 * or the same [notification] for one conversation, and some give no shortcut at all at times.
 */
data class ChatKey(
    /** Empty when it is only the name of whoever wrote last in a group without a name. */
    val title: String,
    /** Null when the notification does not say. */
    val isGroup: Boolean?,
    val shortcuts: Set<String>,
    val notification: String,
    /** The ids of its messages. */
    val lines: Set<String> = emptySet(),
)

object ChatKeys {
    /** WhatsApp counts there the messages that are not read: "La famille (2 messages)". */
    private val count = Regex("\\s*\\(\\d+ [^()]*messages?[^()]*\\)\\s*(:.*)?$", RegexOption.IGNORE_CASE)

    fun titleOf(title: String): String = title.replace(count, "").trim()

    /**
     * Which of [known], by their ids, is the conversation that [told] is about, or null for a new one.
     * Two people may have the same name: without anything more to tell, they stay apart, so that no
     * answer goes to the wrong one. Two groups of an app that have the same name are taken for one.
     */
    fun find(told: ChatKey, known: Map<String, ChatKey>): String? {
        known.entries.firstOrNull { (_, key) -> key.shortcuts.any { it in told.shortcuts } }?.let { return it.key }
        val namesakes = known.filterValues { isNamesake(told, it) }
        val same = known.entries.firstOrNull { (id, key) ->
            key.notification == told.notification && (id in namesakes || (told.shortcuts.isEmpty() && key.shortcuts.isEmpty()))
        }
        if (same != null) return same.key
        return namesakes.entries.filter { (_, key) ->
            told.isGroup == true || key.isGroup == true || told.shortcuts.isEmpty() || key.shortcuts.isEmpty() ||
                key.lines.any { it in told.lines }
        }.singleOrNull()?.key
    }

    private fun isNamesake(one: ChatKey, other: ChatKey): Boolean =
        one.title.isNotEmpty() && one.title.equals(other.title, ignoreCase = true) &&
            (one.isGroup == null || other.isGroup == null || one.isGroup == other.isGroup)
}
