package com.scrcpy.remote.wear

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min

/** The width of the screen the pages that do not scroll are drawn for. */
private val DRAWN_FOR = 192.dp

/**
 * Makes [content] larger or smaller with the screen, texts included: pages laid out to the last dp
 * for one watch would leave a hole on a wider one, and overflow on a narrower one.
 */
@Composable
internal fun AsDrawn(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val scale = min(maxWidth, maxHeight) / DRAWN_FOR
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * scale, density.fontScale),
            content = content,
        )
    }
}
