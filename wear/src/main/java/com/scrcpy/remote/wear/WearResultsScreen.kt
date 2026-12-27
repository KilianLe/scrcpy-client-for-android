package com.scrcpy.remote.wear

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.DeezerMood
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.ShortcutKind

/** A black, round-screen list that the crown scrolls. */
@Composable
internal fun RemoteList(content: ScalingLazyListScope.() -> Unit) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = listState) }) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .rotaryScrollable(
                    behavior = RotaryScrollableDefaults.behavior(scrollableState = listState),
                    focusRequester = focusRequester,
                ),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
internal fun ListTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.title3,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/** What the watch can do with an app that plays: control it, search in it, start a mood or open it. */
@Composable
internal fun WearAppScreen(
    shortcut: RemoteShortcut,
    logo: ImageBitmap?,
    media: MediaView,
    onOpenMedia: () -> Unit,
    onSearch: () -> Unit,
    onMood: (DeezerMood) -> Unit,
    onOpenApp: () -> Unit,
) {
    RemoteList {
        item { ListTitle(shortcut.label) }
        item {
            ActionChip(
                label = stringResource(R.string.remote_controls),
                picture = Icons.Default.PlayArrow,
                detail = (media as? MediaView.Playing)?.media?.title?.ifEmpty { null },
                primary = true,
                onClick = onOpenMedia,
            )
        }
        item { ActionChip(stringResource(R.string.remote_search), Icons.Default.Search, onClick = onSearch) }
        if (shortcut.kind == ShortcutKind.DEEZER) {
            items(DeezerMood.entries) { mood ->
                ActionChip(stringResource(moodLabel(mood)), WearIcons.MusicNote, onClick = { onMood(mood) })
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenApp,
                label = { Text(stringResource(R.string.remote_open_app, shortcut.label)) },
                icon = {
                    if (logo != null) {
                        Image(logo, contentDescription = null, modifier = Modifier.size(28.dp).clip(CircleShape))
                    } else {
                        Icon(WearIcons.PhoneAndroid, contentDescription = null)
                    }
                },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    picture: ImageVector,
    detail: String? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = detail?.let { text -> { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        icon = { Icon(picture, contentDescription = null) },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
    )
}

/** The rows of a search. On an artist's own page, the artist's row plays them instead of leading there. */
@Composable
internal fun WearResultsScreen(state: RemoteUiState.Results, onPick: (ResultItem) -> Unit) {
    RemoteList {
        item { ListTitle(state.title) }
        items(state.items) { item ->
            ResultChip(item, plays = state.artistPage && item.result.kind == ResultKind.ARTIST) { onPick(item) }
        }
    }
}

@Composable
private fun ResultChip(item: ResultItem, plays: Boolean, onClick: () -> Unit) {
    val result = item.result
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = {
            Text(
                if (plays) stringResource(R.string.remote_play_artist) else result.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = { Text(detailOf(result), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = {
            if (item.picture != null) {
                Image(
                    item.picture,
                    contentDescription = null,
                    modifier = when (result.kind) {
                        ResultKind.ARTIST -> Modifier.size(32.dp).clip(CircleShape)
                        ResultKind.VIDEO -> Modifier.size(width = 44.dp, height = 25.dp).clip(RoundedCornerShape(4.dp))
                        else -> Modifier.size(32.dp).clip(RoundedCornerShape(4.dp))
                    },
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(
                    if (result.kind == ResultKind.VIDEO) Icons.Default.PlayArrow else WearIcons.MusicNote,
                    contentDescription = null,
                )
            }
        },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

@Composable
private fun detailOf(result: RemoteResult): String {
    val kind = when (result.kind) {
        ResultKind.VIDEO -> return result.subtitle
        ResultKind.ARTIST -> R.string.remote_artist
        ResultKind.TRACK -> R.string.remote_track
        ResultKind.ALBUM -> R.string.remote_album
        ResultKind.PLAYLIST -> R.string.remote_playlist
    }
    return if (result.subtitle.isEmpty()) stringResource(kind) else "${stringResource(kind)} · ${result.subtitle}"
}

@StringRes
private fun moodLabel(mood: DeezerMood): Int = when (mood) {
    DeezerMood.FLOW -> R.string.remote_mood_flow
    DeezerMood.CHILL -> R.string.remote_mood_chill
    DeezerMood.GOOD_MOOD -> R.string.remote_mood_good
    DeezerMood.PARTY -> R.string.remote_mood_party
    DeezerMood.MOTIVATION -> R.string.remote_mood_motivation
    DeezerMood.FOCUS -> R.string.remote_mood_focus
    DeezerMood.ROMANCE -> R.string.remote_mood_romance
    DeezerMood.MELANCHOLY -> R.string.remote_mood_melancholy
}
