package com.scrcpy.remote.wear

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListAnchorType
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.DeezerMood
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.LyricLine
import com.scrcpy.remote.watch.QueueItem
import com.scrcpy.remote.watch.RemoteResult
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.ResultKind
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.VideoAction
import com.scrcpy.remote.watch.VideoPage

/** A black, round-screen list that the crown scrolls. */
@Composable
internal fun RemoteList(
    onHome: (() -> Unit)? = null,
    /** The row to open on, the title being 0. */
    startAt: Int = 0,
    // The way home is above the title, which stays the first thing to be read.
    listState: ScalingLazyListState = rememberScalingLazyListState(initialCenterItemIndex = startAt + if (onHome == null) 0 else 1),
    /** A row is brought to the middle by its top, for those that are higher than the screen. */
    opensOnTop: Boolean = false,
    content: ScalingLazyListScope.() -> Unit,
) {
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
            anchorType = if (opensOnTop) ScalingLazyListAnchorType.ItemStart else ScalingLazyListAnchorType.ItemCenter,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (onHome != null) item { HomeButton(onHome) }
            content()
        }
    }
}

@Composable
private fun HomeButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(36.dp),
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(
            Icons.Default.Home,
            contentDescription = stringResource(R.string.remote_home),
            modifier = Modifier.size(20.dp),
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

/** What can be started in an app that is not playing. */
@Composable
internal fun WearIdleScreen(
    shortcut: RemoteShortcut,
    problem: RemoteMessage?,
    /** The video to go on with; null when there is none. */
    last: MediaState?,
    onSearch: () -> Unit,
    onMoods: () -> Unit,
    onVideos: (VideoPage) -> Unit,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onHome: () -> Unit,
) {
    if (shortcut.kind == ShortcutKind.YOUTUBE) {
        RemoteList(onHome) {
            item {
                if (problem == null) ListTitle(shortcut.label) else ListTitle(stringResource(problem.text))
            }
            if (last != null) item { ResumeChip(last, onResume) }
            item {
                ActionChip(stringResource(R.string.remote_search), Icons.Default.Search, primary = last == null, onClick = onSearch)
            }
            items(VideoPage.entries - VideoPage.RELATED) { page ->
                ActionChip(stringResource(labelOf(page)), pictureOf(page)) { onVideos(page) }
            }
            item { ActionChip(stringResource(R.string.remote_open), WearIcons.PhoneAndroid, onClick = onOpen) }
        }
        return
    }
    AsDrawn { IdleChips(shortcut, problem, onSearch, onMoods, onOpen) }
}

/** Which video, and from where: YouTube's own screen is not there to tell. */
@Composable
private fun ResumeChip(video: MediaState, onClick: () -> Unit) {
    val seconds = video.positionMs / 1_000
    val from = if (seconds == 0L) {
        stringResource(R.string.remote_resume)
    } else {
        stringResource(R.string.remote_resume_at, DateUtils.formatElapsedTime(seconds))
    }
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(video.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(from, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
        colors = ChipDefaults.primaryChipColors(),
    )
}

@Composable
private fun IdleChips(
    shortcut: RemoteShortcut,
    problem: RemoteMessage?,
    onSearch: () -> Unit,
    onMoods: () -> Unit,
    onOpen: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (problem == null) shortcut.label else stringResource(problem.text),
            modifier = Modifier.width(130.dp),
            style = if (problem == null) MaterialTheme.typography.button else MaterialTheme.typography.caption3,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val row = Modifier.width(154.dp).height(42.dp)
        // An app that only has a page because it was playing has nothing to search in.
        if (shortcut.kind in searchable) {
            ActionChip(stringResource(R.string.remote_search), Icons.Default.Search, row, primary = true, onClick = onSearch)
        }
        if (shortcut.kind == ShortcutKind.DEEZER) {
            ActionChip(stringResource(R.string.remote_moods), WearIcons.MusicNote, row, onClick = onMoods)
        }
        CompactChip(
            onClick = onOpen,
            label = { Text(stringResource(R.string.remote_open)) },
            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp)) },
            colors = ChipDefaults.secondaryChipColors(),
        )
    }
}

/** What can be done with the video that plays, then YouTube's other lists. */
@Composable
internal fun WearVideoOptionsScreen(
    onVideo: (VideoAction) -> Unit,
    onVideos: (VideoPage) -> Unit,
    onOpen: () -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_this_video)) }
        item {
            ActionChip(stringResource(R.string.remote_keep), WearIcons.Clock, primary = true) {
                onVideo(VideoAction.WATCH_LATER)
            }
        }
        item { ActionChip(stringResource(R.string.remote_like), Icons.Default.ThumbUp) { onVideo(VideoAction.LIKE) } }
        item { ActionChip(stringResource(R.string.remote_open), WearIcons.PhoneAndroid, onClick = onOpen) }
        item { ListTitle(stringResource(R.string.remote_my_lists)) }
        items(VideoPage.entries - VideoPage.RELATED) { page ->
            ActionChip(stringResource(labelOf(page)), pictureOf(page)) { onVideos(page) }
        }
    }
}

private fun pictureOf(page: VideoPage): ImageVector = when (page) {
    VideoPage.HOME, VideoPage.RELATED -> WearIcons.Video
    VideoPage.HISTORY -> WearIcons.QueueMusic
    VideoPage.WATCH_LATER -> WearIcons.Clock
    VideoPage.SUBSCRIPTIONS -> WearIcons.Visibility
}

private val searchable = setOf(ShortcutKind.YOUTUBE, ShortcutKind.DEEZER, ShortcutKind.WEB)

@Composable
internal fun WearMoodsScreen(onMood: (DeezerMood) -> Unit, onHome: () -> Unit) {
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_moods)) }
        items(DeezerMood.entries) { mood ->
            ActionChip(stringResource(moodLabel(mood)), WearIcons.MusicNote, onClick = { onMood(mood) })
        }
    }
}

/** What plays next. Deezer's moods are here too, as its controls have no room left for them. */
@Composable
internal fun WearQueueScreen(
    state: RemoteUiState.Queue,
    onPick: (QueueItem) -> Unit,
    onMoods: () -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_queue)) }
        if (state.shortcut?.kind == ShortcutKind.DEEZER) {
            item {
                CompactChip(
                    onClick = onMoods,
                    label = { Text(stringResource(R.string.remote_moods)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        items(state.items) { item ->
            ActionChip(
                label = item.title,
                picture = if (item.current) Icons.Default.PlayArrow else WearIcons.MusicNote,
                detail = item.subtitle.ifEmpty { null },
                primary = item.current,
                onClick = { onPick(item) },
            )
        }
    }
}

/** Opens on the chapter that is playing. */
@Composable
internal fun WearChaptersScreen(state: RemoteUiState.Chapters, onPick: (LyricLine) -> Unit, onHome: () -> Unit) {
    RemoteList(onHome, startAt = state.current + 1) {
        item { ListTitle(stringResource(R.string.remote_chapters)) }
        itemsIndexed(state.items) { index, chapter ->
            ActionChip(
                label = chapter.text,
                picture = if (index == state.current) Icons.Default.PlayArrow else WearIcons.Chapters,
                detail = clock(chapter.atMs),
                primary = index == state.current,
                onClick = { onPick(chapter) },
            )
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    picture: ImageVector,
    modifier: Modifier = Modifier.fillMaxWidth(),
    detail: String? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    Chip(
        modifier = modifier,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = detail?.let { text -> { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        icon = { Icon(picture, contentDescription = null) },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
    )
}

/** The rows of a search. On an artist's own page, the artist's row plays them instead of leading there. */
@Composable
internal fun WearResultsScreen(
    state: RemoteUiState.Results,
    keeping: Map<String, Keeping>,
    onKeep: (ResultItem) -> Unit,
    onPick: (ResultItem) -> Unit,
    onHome: () -> Unit,
    onSuggestions: (VideoPage) -> Unit,
    onScreen: () -> Unit,
    onPhoneSearch: (String) -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(state.title) }
        // Above the videos, or it would only be found by going through all of them.
        val other = if (state.videoPage == VideoPage.RELATED) VideoPage.HOME else VideoPage.RELATED
        if (state.videoPage != null) {
            item {
                CompactChip(
                    onClick = { onSuggestions(other) },
                    label = {
                        Text(
                            stringResource(
                                if (other == VideoPage.HOME) R.string.remote_youtube_home else R.string.remote_related,
                            ),
                        )
                    },
                    icon = {
                        Icon(
                            if (other == VideoPage.HOME) Icons.Default.Home else WearIcons.Video,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        items(state.items) { item ->
            if (item.result.kind.isVideo) {
                // The videos of a search are not on the phone's screen, where they could be kept.
                val keeps = item.result.kind == ResultKind.SUGGESTION && state.videoPage != VideoPage.WATCH_LATER
                VideoCard(item, keeping[item.result.id], onKeep = { onKeep(item) }.takeIf { keeps }) { onPick(item) }
            } else {
                ResultChip(item, plays = state.artistPage && item.result.kind == ResultKind.ARTIST) { onPick(item) }
            }
        }
        if (state.loading) {
            item {
                val loading = stringResource(R.string.remote_loading)
                CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = loading })
            }
        }
        if (state.phoneSearch != null) {
            item {
                ActionChip(stringResource(R.string.remote_search_on_phone), WearIcons.PhoneAndroid) {
                    onPhoneSearch(state.phoneSearch)
                }
            }
        }
        if (state.videoPage != null) {
            items(VideoPage.entries - setOf(state.videoPage, other, VideoPage.RELATED)) { page ->
                ActionChip(stringResource(labelOf(page)), pictureOf(page)) { onSuggestions(page) }
            }
            item {
                ActionChip(stringResource(R.string.remote_youtube_screen), WearIcons.PhoneAndroid, onClick = onScreen)
            }
        }
    }
}

/** As in YouTube, a video is recognised by its picture first. Its title tells it from the others, and is whole. */
@Composable
private fun VideoCard(item: ResultItem, keeping: Keeping?, onKeep: (() -> Unit)?, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(onClick = onClick),
    ) {
        if (item.picture != null) {
            Image(
                item.picture,
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                contentScale = ContentScale.Crop,
            )
        }
        Text(
            item.result.title,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp),
            style = MaterialTheme.typography.caption1,
            color = MaterialTheme.colors.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                item.result.subtitle,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onKeep != null) KeepButton(keeping, onKeep)
        }
    }
}

/** Keeps a video for later without leaving the list, and tells how it went. */
@Composable
private fun KeepButton(keeping: Keeping?, onClick: () -> Unit) {
    val label = stringResource(
        when (keeping) {
            null -> R.string.remote_keep
            Keeping.UNDER_WAY -> R.string.remote_sending
            Keeping.KEPT -> R.string.remote_kept
            Keeping.FAILED -> R.string.remote_keep_again
        },
    )
    Button(
        onClick = onClick,
        modifier = Modifier.size(34.dp),
        colors = ButtonDefaults.secondaryButtonColors(backgroundColor = MaterialTheme.colors.background),
    ) {
        if (keeping == Keeping.UNDER_WAY) {
            CircularProgressIndicator(Modifier.size(18.dp).semantics { contentDescription = label }, strokeWidth = 2.dp)
        } else {
            Icon(
                when (keeping) {
                    Keeping.KEPT -> Icons.Default.Check
                    Keeping.FAILED -> Icons.Default.Refresh
                    else -> WearIcons.Clock
                },
                contentDescription = label,
                modifier = Modifier.size(20.dp),
                tint = if (keeping == Keeping.KEPT) MaterialTheme.colors.primaryVariant else MaterialTheme.colors.onSurface,
            )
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
                    modifier = Modifier.size(32.dp)
                        .clip(if (result.kind == ResultKind.ARTIST) CircleShape else RoundedCornerShape(4.dp)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Icon(WearIcons.MusicNote, contentDescription = null)
            }
        },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

@Composable
private fun detailOf(result: RemoteResult): String {
    val kind = when (result.kind) {
        ResultKind.VIDEO, ResultKind.SUGGESTION -> return result.subtitle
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
