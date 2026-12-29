package com.scrcpy.remote.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import com.scrcpy.remote.watch.ShortcutKind

/** Colours of the voice remote, as ARGB numbers because the tile does not use Compose. */
internal object RemotePalette {
    const val ACCENT = 0xFF8AB4FF.toInt()
    const val ON_ACCENT = 0xFF0A1F44.toInt()
    const val BUTTON = 0xFF2A2F3A.toInt()
    const val ON_BUTTON = 0xFFFFFFFF.toInt()
    const val SECONDARY_TEXT = 0xFFB8C0CF.toInt()
}

/** [text] is a lighter [main], to be read on black. */
internal enum class RemoteAccent(val main: Color, val onMain: Color, val text: Color) {
    REMOTE(Color(RemotePalette.ACCENT), Color(RemotePalette.ON_ACCENT), Color(RemotePalette.ACCENT)),
    YOUTUBE(Color(0xFFE6002E), Color.White, Color(0xFFFF7A8A)),
    DEEZER(Color(0xFFA238FF), Color.White, Color(0xFFCBA3FF)),
    CLAUDE(Color(0xFFE08863), Color(0xFF1B0F08), Color(0xFFE08863)),
    ;

    companion object {
        fun of(kind: ShortcutKind?): RemoteAccent = when (kind) {
            ShortcutKind.YOUTUBE -> YOUTUBE
            ShortcutKind.DEEZER -> DEEZER
            ShortcutKind.CLAUDE -> CLAUDE
            else -> REMOTE
        }
    }
}

/** The variant of the main colour is the one for text. */
@Composable
internal fun WearRemoteTheme(accent: RemoteAccent = RemoteAccent.REMOTE, content: @Composable () -> Unit) {
    MaterialTheme(
        colors = Colors(
            primary = accent.main,
            primaryVariant = accent.text,
            onPrimary = accent.onMain,
            surface = Color(RemotePalette.BUTTON),
            onSurface = Color(RemotePalette.ON_BUTTON),
            onSurfaceVariant = Color(RemotePalette.SECONDARY_TEXT),
        ),
        content = content,
    )
}
