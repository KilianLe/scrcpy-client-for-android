package com.scrcpy.remote.wear

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.ClaudePage

/** Asks Claude something new or again, or opens the conversations to read them. */
@Composable
internal fun WearClaudeScreen(
    prompts: List<String>,
    onDictate: () -> Unit,
    onOpen: (ClaudePage) -> Unit,
    onPrompt: (String) -> Unit,
    onForget: () -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle("Claude") }
        item { ClaudeChip(stringResource(R.string.remote_claude_ask), WearIcons.Mic, primary = true, onClick = onDictate) }
        item {
            ClaudeChip(stringResource(R.string.remote_claude_chats), WearIcons.PhoneAndroid) { onOpen(ClaudePage.CHAT) }
        }
        item { ClaudeChip("Claude Code", WearIcons.PhoneAndroid) { onOpen(ClaudePage.CODE) } }
        if (prompts.isNotEmpty()) {
            item { ListTitle(stringResource(R.string.remote_claude_recent)) }
            for (prompt in prompts) item { ClaudeChip(prompt, picture = null) { onPrompt(prompt) } }
            item {
                CompactChip(
                    onClick = onForget,
                    label = { Text(stringResource(R.string.remote_claude_forget)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

/** What was understood, whole, before it goes anywhere. */
@Composable
internal fun WearAskClaudeScreen(
    prompt: String,
    onSend: (ClaudePage) -> Unit,
    onDictateAgain: () -> Unit,
    onCancel: () -> Unit,
) {
    RemoteList {
        item { PromptText(prompt) }
        item {
            ClaudeChip(stringResource(R.string.remote_claude_new_chat), Icons.AutoMirrored.Filled.Send, primary = true) {
                onSend(ClaudePage.CHAT)
            }
        }
        item { ClaudeChip("Claude Code", Icons.AutoMirrored.Filled.Send) { onSend(ClaudePage.CODE) } }
        item { SmallChip(stringResource(R.string.remote_dictate_again), onDictateAgain) }
        item { SmallChip(stringResource(R.string.remote_cancel), onCancel) }
    }
}

/**
 * Writes in the field that is selected on the phone's screen, by voice or with a short answer.
 * [dictated] is what was understood, to be checked first. Nothing is sent: the button for that is
 * on the phone's screen, which comes back.
 */
@Composable
internal fun WearWriteScreen(
    dictated: String?,
    onDictate: () -> Unit,
    onWrite: (String) -> Unit,
    onClose: () -> Unit,
) {
    val answers = stringArrayResource(R.array.remote_quick_answers)
    WearRemoteTheme {
        RemoteList {
            if (dictated == null) {
                item { PromptText(stringResource(R.string.remote_write_how)) }
                item { ClaudeChip(stringResource(R.string.remote_dictate), WearIcons.Mic, primary = true, onClick = onDictate) }
                for (answer in answers) item { ClaudeChip(answer, picture = null) { onWrite(answer) } }
            } else {
                item { PromptText(dictated) }
                item {
                    ClaudeChip(stringResource(R.string.remote_write), Icons.AutoMirrored.Filled.Send, primary = true) {
                        onWrite(dictated)
                    }
                }
                item { SmallChip(stringResource(R.string.remote_dictate_again), onDictate) }
            }
            item { SmallChip(stringResource(R.string.remote_cancel), onClose) }
        }
    }
}

@Composable
internal fun PromptText(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        style = MaterialTheme.typography.body2,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun SmallChip(label: String, onClick: () -> Unit) {
    CompactChip(onClick = onClick, label = { Text(label) }, colors = ChipDefaults.secondaryChipColors())
}

@Composable
internal fun ClaudeChip(
    label: String,
    picture: ImageVector?,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        enabled = enabled,
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        icon = picture?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(24.dp)) } },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
    )
}
