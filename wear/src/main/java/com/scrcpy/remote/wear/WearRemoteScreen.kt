package com.scrcpy.remote.wear

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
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
import androidx.wear.compose.material.TimeTextDefaults
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.ShortcutKind
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Voice remote: the time and the microphone in the middle, the shortcuts around them. Works over
 * Bluetooth without Watch Host. The mirroring screens stay behind the "Screen" button.
 */
@Composable
internal fun WearRemoteScreen(
    viewModel: WearRemoteViewModel,
    dictateNow: Boolean,
    onDictationStarted: () -> Unit,
    onOpenMirroring: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val shortcuts by viewModel.shortcuts.collectAsState()
    val prompt = stringResource(R.string.remote_dictation_prompt)
    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onDictated(
                result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull(),
            )
        }
    }
    val dictate: () -> Unit = {
        try {
            dictation.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt),
            )
        } catch (_: ActivityNotFoundException) {
            viewModel.onDictationUnavailable()
        }
    }

    LaunchedEffect(dictateNow) {
        if (dictateNow) {
            onDictationStarted()
            dictate()
        }
    }
    BackHandler(enabled = state != RemoteUiState.Home) { viewModel.goHome() }

    when (val current = state) {
        RemoteUiState.Home -> RemoteRing(
            shortcuts = shortcuts,
            onDictate = dictate,
            onShortcut = { viewModel.send(RemoteCommand.OpenShortcut(it.id)) },
            onOpenMirroring = onOpenMirroring,
        )
        is RemoteUiState.Confirm -> ConfirmSearch(
            query = current.query,
            onSend = viewModel::send,
            onDictateAgain = dictate,
            onCancel = viewModel::goHome,
        )
        RemoteUiState.Sending -> Box(
            Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val sending = stringResource(R.string.remote_sending)
            CircularProgressIndicator(Modifier.semantics { contentDescription = sending })
        }
        is RemoteUiState.Result -> ResultMessage(current.message, onClose = viewModel::goHome)
    }
}

@Composable
private fun RemoteRing(
    shortcuts: List<RemoteShortcut>,
    onDictate: () -> Unit,
    onShortcut: (RemoteShortcut) -> Unit,
    onOpenMirroring: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val radius = (min(maxWidth, maxHeight) - RING_BUTTON_SIZE) / 2 - RING_MARGIN
        val count = shortcuts.size + 1
        shortcuts.forEachIndexed { index, shortcut ->
            RingButton(shortcut.label, pictureFor(shortcut.kind), ringOffset(index, count, radius)) {
                onShortcut(shortcut)
            }
        }
        RingButton(
            label = stringResource(R.string.remote_screen),
            picture = WearIcons.PhoneAndroid,
            modifier = ringOffset(shortcuts.size, count, radius),
            onClick = onOpenMirroring,
        )

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = TimeTextDefaults.timeSource(TimeTextDefaults.timeFormat()).currentTime,
                style = MaterialTheme.typography.caption1,
                maxLines = 1,
            )
            Button(
                onClick = onDictate,
                modifier = Modifier.size(MIC_BUTTON_SIZE),
                colors = ButtonDefaults.primaryButtonColors(),
            ) {
                Icon(
                    WearIcons.Mic,
                    contentDescription = stringResource(R.string.remote_dictate),
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    }
}

@Composable
private fun RingButton(label: String, picture: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.size(RING_BUTTON_SIZE).semantics { contentDescription = label },
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        if (picture != null) {
            Icon(picture, contentDescription = null, modifier = Modifier.size(24.dp))
        } else {
            Text(monogram(label), Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.button)
        }
    }
}

/** Places button [index] of [count] on the circle, the first one at the top, then clockwise. */
private fun ringOffset(index: Int, count: Int, radius: Dp): Modifier {
    val angle = 2 * PI * index / count - PI / 2
    return Modifier.offset(x = radius * cos(angle).toFloat(), y = radius * sin(angle).toFloat())
}

private fun pictureFor(kind: ShortcutKind): ImageVector? = when (kind) {
    ShortcutKind.YOUTUBE -> Icons.Default.PlayArrow
    ShortcutKind.WEB -> Icons.Default.Search
    ShortcutKind.DEEZER -> WearIcons.MusicNote
    ShortcutKind.CLAUDE, ShortcutKind.SNCF, ShortcutKind.APP -> null
}

@Composable
private fun ConfirmSearch(
    query: String,
    onSend: (RemoteCommand) -> Unit,
    onDictateAgain: () -> Unit,
    onCancel: () -> Unit,
) {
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
        ) {
            item {
                Text(
                    text = query,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                )
            }
            item { SearchChip("YouTube", Icons.Default.PlayArrow) { onSend(RemoteCommand.SearchYouTube(query)) } }
            item {
                SearchChip(stringResource(R.string.remote_web), Icons.Default.Search) {
                    onSend(RemoteCommand.SearchWeb(query))
                }
            }
            item { SearchChip("Deezer", WearIcons.MusicNote) { onSend(RemoteCommand.SearchDeezer(query)) } }
            item {
                CompactChip(
                    onClick = onDictateAgain,
                    label = { Text(stringResource(R.string.remote_dictate_again)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                CompactChip(
                    onClick = onCancel,
                    label = { Text(stringResource(R.string.remote_cancel)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

@Composable
private fun SearchChip(label: String, picture: ImageVector, onClick: () -> Unit) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(label) },
        icon = { Icon(picture, contentDescription = null) },
        colors = ChipDefaults.primaryChipColors(),
    )
}

@Composable
private fun ResultMessage(message: RemoteMessage, onClose: () -> Unit) {
    LaunchedEffect(message) {
        if (message.done) {
            delay(RESULT_DISPLAY_MS)
            onClose()
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(message.text),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.body1,
            textAlign = TextAlign.Center,
        )
        if (!message.done) {
            Spacer(Modifier.height(8.dp))
            CompactChip(onClick = onClose, label = { Text(stringResource(R.string.remote_ok)) })
        }
    }
}

private val RING_BUTTON_SIZE = 48.dp
private val RING_MARGIN = 4.dp
private val MIC_BUTTON_SIZE = 56.dp
private const val RESULT_DISPLAY_MS = 2_000L
