package com.scrcpy.remote.wear

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.Lyrics
import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import kotlinx.coroutines.delay

/**
 * What is playing on the phone, with the words of the song under the buttons when they are known.
 * The progress runs along the edge, and the crown is the volume.
 */
@Composable
internal fun WearMediaScreen(
    view: MediaView,
    lyrics: List<LyricLine>,
    onAction: (MediaAction) -> Unit,
    onVolume: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val crown = remember { CrownSteps() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onRotaryScrollEvent { event ->
                val steps = crown.add(event.verticalScrollPixels)
                if (steps != 0) onVolume(steps)
                true
            }
            .focusRequester(focusRequester)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        when (view) {
            MediaView.Loading -> {
                val loading = stringResource(R.string.remote_loading)
                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
            }
            is MediaView.Unavailable -> Column(
                modifier = Modifier.padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(view.message.text),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                CompactChip(onClick = onClose, label = { Text(stringResource(R.string.remote_ok)) })
            }
            is MediaView.Playing -> Player(view, lyrics, onAction)
        }
    }
}

@Composable
private fun Player(view: MediaView.Playing, lyrics: List<LyricLine>, onAction: (MediaAction) -> Unit) {
    val media = view.media
    val position = currentPosition(view, tickMs = if (lyrics.isEmpty()) 1_000L else 250L)
    if (media.durationMs > 0) {
        CircularProgressIndicator(
            progress = position.toFloat() / media.durationMs,
            modifier = Modifier.fillMaxSize().padding(2.dp),
            strokeWidth = 4.dp,
        )
    }
    if (lyrics.isNotEmpty() && media.playing) KeepScreenOn()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Line(media.app, 84.dp, MaterialTheme.typography.caption3, MaterialTheme.colors.primary)
        Line(
            media.title.ifEmpty { stringResource(R.string.remote_untitled) },
            128.dp,
            MaterialTheme.typography.button,
            MaterialTheme.colors.onBackground,
        )
        Line(media.artist, 144.dp, MaterialTheme.typography.caption3, MaterialTheme.colors.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediaButton(media, MediaAction.PREVIOUS, WearIcons.SkipPrevious, R.string.remote_previous, 40.dp, onAction)
            MediaButton(
                media,
                MediaAction.PLAY_PAUSE,
                if (media.playing) WearIcons.Pause else Icons.Default.PlayArrow,
                if (media.playing) R.string.remote_pause else R.string.remote_play,
                48.dp,
                onAction,
            )
            MediaButton(media, MediaAction.NEXT, WearIcons.SkipNext, R.string.remote_next, 40.dp, onAction)
        }
        Spacer(Modifier.height(4.dp))
        if (lyrics.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                MediaButton(media, MediaAction.REWIND, WearIcons.FastRewind, R.string.remote_rewind, 34.dp, onAction)
                MediaButton(media, MediaAction.FORWARD, WearIcons.FastForward, R.string.remote_forward, 34.dp, onAction)
            }
        } else {
            LyricsLines(lyrics, position)
        }
    }
}

/** The line being sung, then a glimpse of the next one. Always as tall, so that nothing moves. */
@Composable
private fun LyricsLines(lyrics: List<LyricLine>, position: Long) {
    val index = Lyrics.indexAt(lyrics, position)
    Column(Modifier.height(46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            lyrics.getOrNull(index)?.text.orEmpty().ifEmpty { "♪" },
            modifier = Modifier.width(136.dp),
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.primary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Line(
            lyrics.getOrNull(index + 1)?.text.orEmpty(),
            96.dp,
            MaterialTheme.typography.caption3,
            MaterialTheme.colors.onSurfaceVariant,
        )
    }
}

/** Moves on by itself between two answers of the phone. */
@Composable
private fun currentPosition(view: MediaView.Playing, tickMs: Long): Long {
    var now by remember(view) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(view, tickMs) {
        while (view.media.playing) {
            delay(tickMs)
            now = SystemClock.elapsedRealtime()
        }
    }
    return positionAt(view.media, now - view.receivedAt)
}

/** Lyrics are read without touching the watch, which would otherwise turn its screen off. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** The round screen leaves less room to the lines further from its middle, hence [width]. */
@Composable
private fun Line(text: String, width: Dp, style: TextStyle, color: Color) {
    Text(
        text,
        modifier = Modifier.width(width),
        style = style,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Leaves its place empty when the playing app does not offer [action], so nothing else moves. */
@Composable
private fun MediaButton(
    media: MediaState,
    action: MediaAction,
    picture: ImageVector,
    @StringRes label: Int,
    size: Dp,
    onAction: (MediaAction) -> Unit,
) {
    if (action !in media.actions) {
        Spacer(Modifier.size(size))
        return
    }
    Button(
        onClick = { onAction(action) },
        modifier = Modifier.size(size),
        colors = if (action == MediaAction.PLAY_PAUSE) {
            ButtonDefaults.primaryButtonColors()
        } else {
            ButtonDefaults.secondaryButtonColors()
        },
    ) {
        Icon(picture, contentDescription = stringResource(label), modifier = Modifier.size(size * 0.55f))
    }
}

/** Turns the crown's pixels into whole volume steps and keeps the remainder for the next turn. */
internal class CrownSteps {
    private var pixels = 0f

    fun add(delta: Float): Int {
        // Turning back starts afresh instead of first undoing the remainder.
        if (delta * pixels < 0) pixels = 0f
        pixels += delta
        val steps = (pixels / PIXELS_PER_STEP).toInt()
        pixels -= steps * PIXELS_PER_STEP
        return steps
    }

    private companion object {
        const val PIXELS_PER_STEP = 48f
    }
}
