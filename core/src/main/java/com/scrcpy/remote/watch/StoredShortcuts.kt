package com.scrcpy.remote.watch

/** A shortcut as the phone keeps it. The package name never leaves the phone. */
data class StoredShortcut(
    val id: String,
    val kind: ShortcutKind,
    val label: String,
    /** Null only for [ShortcutKind.WEB], which opens the default browser. */
    val packageName: String?,
) {
    fun toRemote() = RemoteShortcut(id, kind, label)
}

/** The user's ordered shortcut list, and its text form in the preferences. */
object StoredShortcuts {
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val DEEZER_PACKAGE = "deezer.android.app"
    const val CLAUDE_PACKAGE = "com.anthropic.claude"
    const val SNCF_PACKAGE = "com.vsct.vsc.mobile.horaireetresa.android"

    /** Proposed until the user changes the list; the phone leaves out the apps it does not have. */
    val defaults: List<StoredShortcut> = listOf(
        StoredShortcut("youtube", ShortcutKind.YOUTUBE, "YouTube", YOUTUBE_PACKAGE),
        StoredShortcut("web", ShortcutKind.WEB, "Web", null),
        StoredShortcut("deezer", ShortcutKind.DEEZER, "Deezer", DEEZER_PACKAGE),
        StoredShortcut("claude", ShortcutKind.CLAUDE, "Claude", CLAUDE_PACKAGE),
        StoredShortcut("sncf", ShortcutKind.SNCF, "SNCF Connect", SNCF_PACKAGE),
    )

    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    /** [newId] is only used for an app that is not one of the known ones. */
    fun forApp(packageName: String, label: String, newId: () -> String): StoredShortcut {
        defaults.firstOrNull { it.packageName == packageName }?.let { return it }
        return StoredShortcut(
            id = newId(),
            kind = ShortcutKind.APP,
            label = WatchRemoteProtocol.cleanLabel(label) ?: WatchRemoteProtocol.cleanLabel(packageName) ?: "App",
            packageName = packageName,
        )
    }

    fun add(list: List<StoredShortcut>, shortcut: StoredShortcut): List<StoredShortcut> = when {
        list.size >= WatchRemoteProtocol.MAX_SHORTCUTS -> list
        list.any { it.id == shortcut.id || it.packageName == shortcut.packageName } -> list
        else -> list + shortcut
    }

    /** Moves a shortcut one place up (-1) or down (+1); the list is unchanged at its ends. */
    fun move(list: List<StoredShortcut>, id: String, offset: Int): List<StoredShortcut> {
        val from = list.indexOfFirst { it.id == id }
        val to = from + offset
        if (from < 0 || to !in list.indices) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun encode(list: List<StoredShortcut>): String =
        list.joinToString("\n") { "${it.id}\t${it.kind.name}\t${it.packageName.orEmpty()}\t${it.label}" }

    /** Drops the rows it cannot read, so that one damaged row does not lose the others. */
    fun decode(text: String): List<StoredShortcut> = text.split('\n')
        .mapNotNull(::parse)
        .distinctBy { it.id }
        .take(WatchRemoteProtocol.MAX_SHORTCUTS)

    private fun parse(row: String): StoredShortcut? {
        val fields = row.split('\t')
        if (fields.size != 4) return null
        val (id, kindName, packageField, label) = fields
        val kind = ShortcutKind.entries.firstOrNull { it.name == kindName } ?: return null
        val packageName = packageField.ifEmpty { null }
        if (!WatchRemoteProtocol.isValidShortcutId(id)) return null
        if (WatchRemoteProtocol.cleanLabel(label) != label) return null
        if (packageName == null && kind != ShortcutKind.WEB) return null
        if (packageName != null && !packagePattern.matches(packageName)) return null
        return StoredShortcut(id, kind, label, packageName)
    }
}
