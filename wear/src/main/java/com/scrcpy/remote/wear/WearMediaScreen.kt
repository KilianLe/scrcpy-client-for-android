package com.scrcpy.remote.wear

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.AdState
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.Lyrics
import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.ShortcutKind
import kotlinx.coroutines.delay

/** What the playback page can ask for. */
internal class PlayerActions(
    val onAction: (MediaAction) -> Unit,
    val onVolume: (Int) -> Unit,
    val onSeek: (Long) -> Unit,
    val onLyrics: (Boolean) -> Unit,
    val onSearch: () -> Unit,
    val onQueue: () -> Unit,
    val onMoods: () -> Unit,
    val onSuggestions: () -> Unit,
    val onWatch: () -> Unit,
    val onChapters: () -> Unit,
    val onSkipAd: () -> Unit,
    val onMore: () -> Unit,
    val onOpen: () -> Unit,
    val onHome: () -> Unit,
)

/**
 * What is playing on the phone, with the words of the song under the buttons when they are known.
 * The progress runs along the edge, where it can be dragged, and the crown is the volume.
 * [kind] is null when the playing app is not one of the shortcuts. An ad has a page of its own, so
 * that ending it cannot be mistaken for leaving the video.
 */
@Composable
internal fun WearMediaScreen(
    view: MediaView.Playing,
    kind: ShortcutKind?,
    lyrics: List<LyricLine>,
    lyricsOn: Boolean,
    choices: WatchChoices,
    actions: PlayerActions,
) {
    val media = view.media
    val showLyrics = lyricsOn && lyrics.isNotEmpty()
    val position = currentPosition(view, tickMs = if (showLyrics) 250L else 1_000L)
    val ad = media.ad != AdState.NONE
    val played = if (media.durationMs > 0) position.toFloat() / media.durationMs else 0f
    var dragged by remember { mutableStateOf<Float?>(null) }
    val focusRequester = remember { FocusRequester() }
    val crown = remember(choices.crown) { CrownSteps(choices.crown.pixels) }
    var volumeTurns by remember { mutableIntStateOf(0) }
    var showVolume by remember { mutableStateOf(false) }
    LaunchedEffect(volumeTurns) {
        if (volumeTurns == 0) return@LaunchedEffect
        showVolume = true
        delay(VOLUME_SHOWN_MS)
        showVolume = false
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    if (showLyrics && media.playing) KeepScreenOn()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .playerGestures(
                fraction = played,
                seekable = media.seekable && !ad,
                onDrag = { dragged = it },
                onSeek = { actions.onSeek((it * media.durationMs).toLong()) },
                onSwipeUp = actions.onHome,
            )
            .onRotaryScrollEvent { event ->
                val steps = crown.add(event.verticalScrollPixels)
                if (steps != 0) {
                    volumeTurns++
                    actions.onVolume(steps)
                }
                true
            }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        val target = dragged
        if (ad) {
            AdPage(media, actions)
        } else if (target == null) {
            Player(media, position, kind, if (lyricsOn) lyrics else null, choices.movesTitles, actions)
            PageButtons(media, kind, actions)
        } else {
            SeekTarget(media, (target * media.durationMs).toLong())
        }
        if (media.durationMs > 0 && !ad) ProgressRing(target ?: played, media.seekable, dragged = target != null)
        // Some apps have a volume that cannot be changed from here.
        if (showVolume && media.maxVolume > 0) VolumeArc(media.volume.toFloat() / media.maxVolume)
    }
}

/** Without what goes to another video, which is not what is meant during an ad. */
@Composable
private fun BoxScope.AdPage(media: MediaState, actions: PlayerActions) {
    Column(
        modifier = Modifier.align(Alignment.Center),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.remote_ad), style = MaterialTheme.typography.title3)
        if (media.ad == AdState.SKIPPABLE) {
            Chip(
                modifier = Modifier.width(150.dp),
                onClick = actions.onSkipAd,
                label = { Text(stringResource(R.string.remote_skip_ad), maxLines = 1) },
                icon = { Icon(WearIcons.SkipNext, contentDescription = null) },
                colors = ChipDefaults.primaryChipColors(),
            )
        } else {
            Text(
                stringResource(R.string.remote_ad_waiting),
                modifier = Modifier.width(140.dp).height(AD_BUTTON_HEIGHT),
                style = MaterialTheme.typography.caption1,
                color = MaterialTheme.colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaButton(
                media,
                MediaAction.PLAY_PAUSE,
                if (media.playing) WearIcons.Pause else Icons.Default.PlayArrow,
                if (media.playing) R.string.remote_pause else R.string.remote_play,
                38.dp,
                actions,
            )
            Button(
                onClick = actions.onWatch,
                modifier = Modifier.size(38.dp),
                colors = ButtonDefaults.secondaryButtonColors(),
            ) {
                Icon(
                    WearIcons.Visibility,
                    contentDescription = stringResource(R.string.remote_watch_video),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** [lyrics] is null when the user turned them off. */
@Composable
private fun BoxScope.Player(
    media: MediaState,
    position: Long,
    kind: ShortcutKind?,
    lyrics: List<LyricLine>?,
    movesTitle: Boolean,
    actions: PlayerActions,
) {
    Column(
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Title(media.title.ifEmpty { stringResource(R.string.remote_untitled) }, movesTitle)
        Line(
            listOf(media.artist, media.app).filter { it.isNotEmpty() }.joinToString(" · "),
            134.dp,
            MaterialTheme.typography.caption3,
            MaterialTheme.colors.primaryVariant,
        )
    }
    // Each row has its own place, so that the space is shared out over the whole height.
    Row(
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 53.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MediaButton(
            media, MediaAction.PREVIOUS, WearIcons.SkipPrevious, R.string.remote_previous, BUTTON, actions,
            pairedWith = MediaAction.NEXT,
        )
        MediaButton(
            media,
            MediaAction.PLAY_PAUSE,
            if (media.playing) WearIcons.Pause else Icons.Default.PlayArrow,
            if (media.playing) R.string.remote_pause else R.string.remote_play,
            44.dp,
            actions,
        )
        MediaButton(
            media, MediaAction.NEXT, WearIcons.SkipNext, R.string.remote_next, BUTTON, actions,
            pairedWith = MediaAction.PREVIOUS,
        )
    }
    Box(Modifier.align(Alignment.TopCenter).padding(top = 97.dp)) {
        if (!lyrics.isNullOrEmpty()) {
            LyricsLines(lyrics, position, onClick = { actions.onLyrics(false) })
        } else {
            Row(
                modifier = Modifier.height(LYRICS_HEIGHT),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                MediaButton(media, MediaAction.REWIND, WearIcons.FastRewind, R.string.remote_rewind, BUTTON, actions)
                // Videos have no lyrics to turn back on, but they can be seen.
                if (kind == ShortcutKind.YOUTUBE) {
                    PageButton(WearIcons.Visibility, R.string.remote_watch_video, Modifier, actions.onWatch)
                    if (media.seekable) {
                        PageButton(WearIcons.Chapters, R.string.remote_chapters, Modifier, actions.onChapters)
                    }
                } else if (lyrics == null) {
                    Text(
                        stringResource(R.string.remote_lyrics),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colors.surface)
                            .clickable { actions.onLyrics(true) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.caption3,
                        maxLines = 1,
                    )
                } else {
                    Spacer(Modifier.width(12.dp))
                }
                MediaButton(media, MediaAction.FORWARD, WearIcons.FastForward, R.string.remote_forward, BUTTON, actions)
            }
        }
    }
}

/**
 * Search, what plays next and the phone, along the bottom of the round screen. YouTube has too many
 * pages for that: the last button leads to the others.
 */
@Composable
private fun BoxScope.PageButtons(media: MediaState, kind: ShortcutKind?, actions: PlayerActions) {
    Row(
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val raised = Modifier.offset(y = (-10).dp)
        if (kind == ShortcutKind.YOUTUBE || kind == ShortcutKind.DEEZER || kind == ShortcutKind.WEB) {
            PageButton(Icons.Default.Search, R.string.remote_search, raised, actions.onSearch)
        }
        when {
            kind == ShortcutKind.YOUTUBE ->
                PageButton(WearIcons.Video, R.string.remote_suggestions, Modifier, actions.onSuggestions)
            media.hasQueue -> PageButton(WearIcons.QueueMusic, R.string.remote_queue, Modifier, actions.onQueue)
            kind == ShortcutKind.DEEZER ->
                PageButton(WearIcons.MusicNote, R.string.remote_moods, Modifier, actions.onMoods)
        }
        if (kind == ShortcutKind.YOUTUBE) {
            PageButton(WearIcons.MoreHoriz, R.string.remote_more, raised, actions.onMore)
        } else if (kind != null) {
            PageButton(WearIcons.PhoneAndroid, R.string.remote_open, raised, actions.onOpen)
        }
    }
}

@Composable
private fun PageButton(picture: ImageVector, @StringRes label: Int, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.size(BUTTON),
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(picture, contentDescription = stringResource(label), modifier = Modifier.size(BUTTON * 0.55f))
    }
}

/** Shown alone while the ring is dragged, large enough to be read next to a finger. */
@Composable
private fun BoxScope.SeekTarget(media: MediaState, positionMs: Long) {
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        Line(media.title, 124.dp, MaterialTheme.typography.caption2, MaterialTheme.colors.onSurfaceVariant)
        Text(clock(positionMs), style = MaterialTheme.typography.display2)
        Text(
            clock(media.durationMs),
            style = MaterialTheme.typography.caption1,
            color = MaterialTheme.colors.onSurfaceVariant,
        )
    }
}

/** The line being sung, then a glimpse of the next one. Always as tall, so that nothing moves. */
@Composable
private fun LyricsLines(lyrics: List<LyricLine>, position: Long, onClick: () -> Unit) {
    val index = Lyrics.indexAt(lyrics, position)
    val hide = stringResource(R.string.remote_hide_lyrics)
    Column(
        modifier = Modifier.height(LYRICS_HEIGHT).clickable(onClickLabel = hide, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            lyrics.getOrNull(index)?.text.orEmpty().ifEmpty { "♪" },
            modifier = Modifier.width(138.dp),
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.primaryVariant,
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

/** A title too long for the round screen goes by, over and over, so that all of it can be read, unless the user wants it still. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Title(text: String, moves: Boolean) {
    Text(
        text,
        modifier = Modifier.width(98.dp).then(if (moves) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
        style = MaterialTheme.typography.button,
        color = MaterialTheme.colors.onBackground,
        textAlign = TextAlign.Center,
        maxLines = 1,
        softWrap = false,
        overflow = if (moves) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

/**
 * An [action] the playing app does not offer is not shown, unless the one it is [pairedWith] is: it
 * is then dimmed, or the row would have a hole on one side.
 */
@Composable
private fun MediaButton(
    media: MediaState,
    action: MediaAction,
    picture: ImageVector,
    @StringRes label: Int,
    size: Dp,
    actions: PlayerActions,
    pairedWith: MediaAction? = null,
) {
    val offered = action in media.actions
    if (!offered && pairedWith !in media.actions) return
    Button(
        onClick = { actions.onAction(action) },
        enabled = offered,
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

/** "3:24", or "1:02:07" from an hour on. */
internal fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    val tail = (seconds % 60).toString().padStart(2, '0')
    val minutes = seconds / 60
    return if (minutes < 60) "$minutes:$tail" else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail"
}

/** Turns the crown's pixels into whole volume steps and keeps the remainder for the next turn. */
internal class CrownSteps(private val pixelsPerStep: Float = CrownPace.NORMAL.pixels) {
    private var pixels = 0f

    fun add(delta: Float): Int {
        // Turning back starts afresh instead of first undoing the remainder.
        if (delta * pixels < 0) pixels = 0f
        pixels += delta
        val steps = (pixels / pixelsPerStep).toInt()
        pixels -= steps * pixelsPerStep
        return steps
    }
}

private val LYRICS_HEIGHT = 42.dp

/** All but the one that plays and pauses. */
private val BUTTON = 34.dp

/** The one of a chip, so that nothing moves when the ad can be skipped. */
private val AD_BUTTON_HEIGHT = 52.dp
private const val VOLUME_SHOWN_MS = 1_500L
