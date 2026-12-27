package com.scrcpy.remote.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

/** Colours of the voice remote, as ARGB numbers because the tile does not use Compose. */
internal object RemotePalette {
    const val ACCENT = 0xFF8AB4FF.toInt()
    const val ON_ACCENT = 0xFF0A1F44.toInt()
    const val BUTTON = 0xFF2A2F3A.toInt()
    const val ON_BUTTON = 0xFFFFFFFF.toInt()
    const val SECONDARY_TEXT = 0xFFB8C0CF.toInt()
}

private val remoteColors = Colors(
    primary = Color(RemotePalette.ACCENT),
    primaryVariant = Color(RemotePalette.ACCENT),
    onPrimary = Color(RemotePalette.ON_ACCENT),
    surface = Color(RemotePalette.BUTTON),
    onSurface = Color(RemotePalette.ON_BUTTON),
    onSurfaceVariant = Color(RemotePalette.SECONDARY_TEXT),
)

@Composable
internal fun WearRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = remoteColors, content = content)
}
