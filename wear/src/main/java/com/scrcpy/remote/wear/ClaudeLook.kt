package com.scrcpy.remote.wear

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RowPlace

/**
 * Blue is for the conversations and green for Claude Code, wherever they are. Orange is for what the
 * user does, and grey for the rest.
 */
internal enum class ClaudeLook(val page: ClaudePage, val color: Color, val text: Color, @param:StringRes val label: Int) {
    CHAT(ClaudePage.CHAT, Color(0xFF3B6FD4), Color(0xFF9DBEFF), R.string.remote_claude_chat),
    CODE(ClaudePage.CODE, Color(0xFF23805A), Color(0xFF7FDDB0), R.string.remote_claude_code),
    ;

    val icon: ImageVector get() = if (this == CHAT) WearIcons.Chat else WearIcons.Code

    /** Dark enough for a long text to be read on it. */
    val card: Color get() = color.copy(alpha = 0.32f)

    companion object {
        fun of(page: ClaudePage): ClaudeLook = entries.first { it.page == page }

        /** Null for the page of another app. */
        fun of(from: RemoteCommand): ClaudeLook? = (from as? RemoteCommand.OpenClaude)?.let { of(it.page) }
    }
}

/** What a card or a page is, at a glance. */
@Composable
internal fun ClaudeBadge(look: ClaudeLook, more: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(look.icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = look.text)
        Text(
            stringResource(look.label) + if (more.isEmpty()) "" else " \u00B7 $more",
            style = MaterialTheme.typography.caption3,
            fontWeight = FontWeight.Bold,
            color = look.text,
        )
    }
}

/** One of the two pages of Claude, half the width of the screen each. */
@Composable
internal fun ClaudeTile(look: ClaudeLook, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(look.color)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(look.icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = Color.White)
        Text(
            stringResource(look.label),
            style = MaterialTheme.typography.caption1,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/**
 * A button of the phone's page, by what it is for: a conversation of the list, an answer that Claude
 * waits for, or else one of the small buttons of the app.
 */
@Composable
internal fun PageButton(row: PageRow, busy: Boolean, look: ClaudeLook?, onClick: () -> Unit) {
    when {
        look != null && row.place == RowPlace.WIDE -> ConversationCard(row, busy, look, onClick)
        PhonePages.isAnswer(row.text) -> AnswerButton(row.text, busy, onClick)
        // The buttons of the other apps are all there is on their pages.
        look == null -> ClaudeChip(row.text, picture = null, enabled = !busy, onClick = onClick)
        else -> AppButton(row.text, busy, onClick)
    }
}

@Composable
private fun ConversationCard(row: PageRow, busy: Boolean, look: ClaudeLook, onClick: () -> Unit) {
    val said = PhonePages.partsOf(row.text)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(look.card)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .alpha(if (busy) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(28.dp).background(look.color, CircleShape), contentAlignment = Alignment.Center) {
            Icon(look.icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
        }
        Column {
            Text(said.first(), style = MaterialTheme.typography.button, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (said.size > 1) {
                Text(
                    said.drop(1).joinToString(" \u00B7 "),
                    style = MaterialTheme.typography.caption3,
                    color = look.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The largest: Claude does nothing more until one of them is chosen. */
@Composable
private fun AnswerButton(text: String, busy: Boolean, onClick: () -> Unit) {
    val isYes = PhonePages.isYes(text)
    val shape = RoundedCornerShape(24.dp)
    val accent = MaterialTheme.colors.primary
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (isYes) accent else Color.Transparent)
            .border(2.dp, accent, shape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .alpha(if (busy) 0.5f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.button,
            color = if (isYes) MaterialTheme.colors.onPrimary else accent,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The smallest a finger can still press, on one line. */
@Composable
private fun AppButton(text: String, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .alpha(if (busy) 0.5f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.caption2,
            color = MaterialTheme.colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
