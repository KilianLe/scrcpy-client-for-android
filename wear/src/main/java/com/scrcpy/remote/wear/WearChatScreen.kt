package com.scrcpy.remote.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RowPlace
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The colour people know each app by. */
private fun colorOf(app: String): Color = when (app) {
    "Messenger" -> Color(0xFF8B5CF6)
    "WhatsApp" -> Color(0xFF1FA855)
    // A yellow dark enough for a white text.
    "Snapchat" -> Color(0xFF857500)
    else -> Color(0xFF3B6FD4)
}

@Composable
internal fun WearChatsScreen(chats: List<Chat>, onPick: (Chat) -> Unit, onHome: () -> Unit) {
    AskToNotify()
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_messages)) }
        if (chats.isEmpty()) item { PromptText(stringResource(R.string.remote_chats_none)) }
        for (chat in chats) {
            item(key = chat.id) {
                val last = chat.lines.last()
                val weight = if (chat.unread > 0) FontWeight.Bold else FontWeight.Normal
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onPick(chat) },
                    label = { Text(chat.title, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = {
                        Text(
                            last.text.ifEmpty { stringResource(R.string.remote_chat_picture) },
                            fontWeight = weight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = { Monogram(chat) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

/** Without it, a message only shows once this app is open. Android stops asking after two refusals. */
@Composable
private fun AskToNotify() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) request.launch(permission)
    }
}

@Composable
private fun Monogram(chat: Chat) {
    Box(Modifier.size(30.dp).background(colorOf(chat.app), CircleShape), contentAlignment = Alignment.Center) {
        Text(monogram(chat.title), Modifier.clearAndSetSemantics { }, color = Color.White, fontSize = 12.sp)
    }
}

/** What a conversation page can do. */
internal class ChatActions(
    val onLine: (ChatLine) -> Unit,
    val onPicture: (ImageBitmap) -> Unit,
    val onReply: () -> Unit,
    val onRead: () -> Unit,
    /** True for older messages, and false for the latest ones. */
    val onScroll: (Boolean) -> Unit,
    val onRefresh: () -> Unit,
    val onOptions: () -> Unit,
    /** Opens it on the phone, when it does not by itself. */
    val onOpen: () -> Unit,
    val onScreen: () -> Unit,
    val onHome: () -> Unit,
)

/**
 * A tap on a message is to react to it. What the notifications told is there at once, and the whole
 * conversation takes its place as soon as the phone shows it.
 */
@Composable
internal fun WearChatScreen(chat: Chat, whole: WholeChat?, pictures: Map<String, ImageBitmap>, actions: ChatActions) {
    val known = whole?.takeIf { it.id == chat.id && opensByItself(chat) }
    if (known != null && known.talk.rows.isNotEmpty()) {
        WholeTalk(chat, known, pictures, actions)
        return
    }
    val group = isGroup(chat)
    key(chat.lines.size) {
        RemoteList(actions.onHome, startAt = chat.lines.size) {
            item { ListTitle(chat.title) }
            for (line in chat.lines) {
                item { Bubble(chat, line, group, pictures[line.id], actions) }
            }
            item { WholeStatus(known, opensByItself(chat)) }
            if (chat.canReply) {
                item {
                    ClaudeChip(stringResource(R.string.remote_chat_reply), WearIcons.Mic, primary = true, onClick = actions.onReply)
                }
            }
            chatFooter(chat, known, actions)
        }
    }
}

@Composable
private fun WholeStatus(whole: WholeChat?, opens: Boolean = true) {
    val text = whole?.problem?.text ?: if (opens) R.string.remote_chat_opening else R.string.remote_chat_unopened
    Text(
        stringResource(text),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        style = MaterialTheme.typography.caption3,
        color = MaterialTheme.colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

private fun ScalingLazyListScope.chatFooter(chat: Chat, whole: WholeChat?, actions: ChatActions) {
    if (whole?.problem != null) item { SmallChip(stringResource(R.string.remote_page_refresh), actions.onRefresh) }
    if (chat.unread > 0) item { SmallChip(stringResource(R.string.remote_chat_mark_read), actions.onRead) }
    if (opensByItself(chat)) {
        item { SmallChip(stringResource(R.string.remote_chat_options), actions.onOptions) }
    } else {
        item { SmallChip(stringResource(R.string.remote_open_on_phone), actions.onOpen) }
        item { SmallChip(stringResource(R.string.remote_page_screen), actions.onScreen) }
    }
}

@Composable
private fun WholeTalk(chat: Chat, whole: WholeChat, pictures: Map<String, ImageBitmap>, actions: ChatActions) {
    val group = isGroup(chat)
    // Once the phone is locked, the next messages only come with its notifications.
    val since = if (whole.problem == null) emptyList() else chat.lines.filter { it.atMs > whole.readAtMs }
    val last = chat.lines.last()
    TalkList(
        title = chat.title,
        talk = whole.talk,
        onScroll = actions.onScroll,
        onMic = actions.onReply.takeIf { chat.canReply },
        micLabel = stringResource(R.string.remote_chat_reply),
        onHome = actions.onHome,
        row = { row, before ->
            val line = chat.lines.lastOrNull { it.text.isNotEmpty() && MessageFinder.shows(row.text, it.text) }
            WholeBubble(
                row,
                color = colorOf(chat.app),
                // Said once for all that somebody writes in a row.
                sender = row.sender.takeIf { group && row.place == RowPlace.START && it != before?.sender }.orEmpty(),
                reaction = line?.reaction,
                onClick = line?.takeIf { chat.canReact }?.let { { actions.onLine(it) } },
            )
        },
    ) {
        for (line in since) item { Bubble(chat, line, group, pictures[line.id], actions) }
        val picture = pictures[last.id]
        if (since.isEmpty() && picture != null) item { Picture(picture, actions.onPicture) }
        if (whole.problem != null) item { WholeStatus(whole) }
        chatFooter(chat, whole, actions)
    }
}

@Composable
private fun WholeBubble(row: PageRow, color: Color, sender: String, reaction: Reaction?, onClick: (() -> Unit)?) {
    if (row.place == RowPlace.CENTER) {
        Text(
            row.text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            style = MaterialTheme.typography.caption3,
            color = MaterialTheme.colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }
    val mine = row.place == RowPlace.END
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (sender.isNotEmpty()) SenderName(sender)
            BubbleText(row.text, if (mine) color else MaterialTheme.colors.surface, onClick)
            reaction?.let { Text(it.emoji, fontSize = 14.sp) }
        }
    }
}

@Composable
private fun SenderName(name: String) {
    Text(
        name,
        style = MaterialTheme.typography.caption3,
        color = MaterialTheme.colors.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun BubbleText(text: String, color: Color, onClick: (() -> Unit)?) {
    val react = if (onClick == null) {
        Modifier
    } else {
        Modifier.clickable(onClickLabel = stringResource(R.string.remote_chat_react), role = Role.Button, onClick = onClick)
    }
    Text(
        text,
        modifier = Modifier
            .widthIn(max = 160.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(color)
            .then(react)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        color = Color.White,
        style = MaterialTheme.typography.body2,
    )
}

@Composable
private fun Picture(picture: ImageBitmap, onClick: (ImageBitmap) -> Unit) {
    Image(
        picture,
        contentDescription = stringResource(R.string.remote_chat_picture),
        modifier = Modifier.widthIn(max = 150.dp).clip(RoundedCornerShape(14.dp)).clickable { onClick(picture) },
        contentScale = ContentScale.Fit,
    )
}

/** What the options of a conversation do. */
internal class ChatOptionActions(
    val onPicture: (ImageBitmap) -> Unit,
    val onRefresh: () -> Unit,
    val onScreen: () -> Unit,
    val onList: () -> Unit,
    val onReport: () -> Unit,
    val onHome: () -> Unit,
)

@Composable
internal fun WearChatOptionsScreen(chat: Chat, pictures: Map<String, ImageBitmap>, actions: ChatOptionActions) {
    val shown = chat.lines.mapNotNull { pictures[it.id] }
    RemoteList(actions.onHome) {
        item { ListTitle(chat.title) }
        item { ClaudeChip(stringResource(R.string.remote_page_refresh), Icons.Default.Refresh, onClick = actions.onRefresh) }
        item { ClaudeChip(stringResource(R.string.remote_page_screen), WearIcons.PhoneAndroid, onClick = actions.onScreen) }
        item { ClaudeChip(stringResource(R.string.remote_page_list), WearIcons.QueueMusic, onClick = actions.onList) }
        item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
        if (shown.isNotEmpty()) item { ListTitle(stringResource(R.string.remote_chat_pictures)) }
        for (picture in shown) item { Picture(picture, actions.onPicture) }
    }
}

@Composable
private fun Bubble(chat: Chat, line: ChatLine, group: Boolean, picture: ImageBitmap?, actions: ChatActions) {
    val mine = line.sender.isEmpty()
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (group && !mine) SenderName(line.sender)
            if (picture != null) Picture(picture, actions.onPicture)
            if (line.text.isNotEmpty() || picture == null) {
                BubbleText(
                    line.text.ifEmpty { stringResource(R.string.remote_chat_picture) },
                    color = if (mine) colorOf(chat.app) else MaterialTheme.colors.surface,
                    onClick = if (chat.canReact && line.text.isNotEmpty()) ({ actions.onLine(line) }) else null,
                )
            }
            line.reaction?.let { Text(it.emoji, fontSize = 14.sp) }
        }
    }
}

/** Messenger's own reactions around the message they are for. */
@Composable
internal fun WearReactScreen(line: ChatLine, onReact: (Reaction) -> Unit) {
    val names = stringArrayResource(R.array.remote_reactions)
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text(
            line.text,
            modifier = Modifier.widthIn(max = 84.dp),
            style = MaterialTheme.typography.caption2,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Reaction.entries.forEachIndexed { index, reaction ->
            val angle = 2 * PI * index / Reaction.entries.size - PI / 2
            val name = names.getOrElse(index) { reaction.emoji }
            Box(
                Modifier
                    .offset(x = REACTION_RADIUS * cos(angle).toFloat(), y = REACTION_RADIUS * sin(angle).toFloat())
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colors.surface)
                    .clickable(role = Role.Button) { onReact(reaction) }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Text(reaction.emoji, Modifier.clearAndSetSemantics { }, fontSize = 22.sp)
            }
        }
    }
}

private val REACTION_RADIUS = 68.dp

/** Messenger only takes a reaction on a phone that is unlocked. */
@Composable
internal fun WearLockedReactionScreen(reaction: Reaction, onLater: () -> Unit, onMessage: () -> Unit, onCancel: () -> Unit) {
    val later = stringResource(R.string.remote_react_later, reaction.emoji)
    val message = stringResource(R.string.remote_react_message, reaction.emoji)
    RemoteList {
        item { PromptText(stringResource(R.string.remote_react_locked)) }
        item { ClaudeChip(later, picture = null, primary = true, onClick = onLater) }
        item { ClaudeChip(message, picture = null, onClick = onMessage) }
        item { SmallChip(stringResource(R.string.remote_cancel), onCancel) }
    }
}

@Composable
internal fun WearReplyScreen(title: String, onDictate: () -> Unit, onWrite: () -> Unit, onText: (String) -> Unit) {
    val answers = stringArrayResource(R.array.remote_message_answers)
    RemoteList {
        item { ListTitle(title) }
        item { ClaudeChip(stringResource(R.string.remote_dictate), WearIcons.Mic, primary = true, onClick = onDictate) }
        item { ClaudeChip(stringResource(R.string.remote_write), Icons.Default.Edit, onClick = onWrite) }
        for (answer in answers) item { ClaudeChip(answer, picture = null) { onText(answer) } }
    }
}

/** What was understood, whole, before it is sent. */
@Composable
internal fun WearConfirmReplyScreen(text: String, onSend: () -> Unit, onDictate: () -> Unit, onWrite: () -> Unit, onCancel: () -> Unit) {
    RemoteList {
        item { PromptText(text) }
        item {
            ClaudeChip(stringResource(R.string.remote_chat_send), Icons.AutoMirrored.Filled.Send, primary = true, onClick = onSend)
        }
        item { SmallChip(stringResource(R.string.remote_dictate_again), onDictate) }
        item { SmallChip(stringResource(R.string.remote_write), onWrite) }
        item { SmallChip(stringResource(R.string.remote_cancel), onCancel) }
    }
}

@Composable
internal fun WearChatPictureScreen(picture: ImageBitmap) {
    Image(
        picture,
        contentDescription = stringResource(R.string.remote_chat_picture),
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(12.dp),
        contentScale = ContentScale.Fit,
    )
}

/** What the page of an app on the phone can do from here. */
internal class PageActions(
    val onCommand: (RemoteCommand) -> Unit,
    val onDictate: () -> Unit,
    val onWrite: () -> Unit,
    val onReopen: () -> Unit,
    val onScreen: () -> Unit,
    val onHome: () -> Unit,
    val onSession: (PageRow) -> Unit,
    val onList: () -> Unit,
    val onAllSessions: () -> Unit,
    val onReport: () -> Unit,
)

/**
 * The texts and the buttons on the phone's screen. What is written goes in its field; sending it is
 * one more tap, on the app's own button, which is in the list like the others.
 */
@Composable
internal fun WearPhoneTextScreen(page: RemoteUiState.PhoneText, actions: PageActions) {
    if (page.rows.isEmpty() && page.problem == null) {
        Loading()
        return
    }
    // A page to write in is read from its end, as a conversation is; a list from its start.
    val writes = page.rows.any { it.kind == PageRowKind.FIELD }
    key(page.turn, page.rows.isEmpty()) {
        RemoteList(actions.onHome, startAt = if (writes) page.rows.size else 1) {
            item {
                ClaudeChip(stringResource(R.string.remote_page_up), Icons.Default.KeyboardArrowUp) {
                    actions.onCommand(RemoteCommand.ScrollPage(down = false))
                }
            }
            for (row in page.rows) item { PhoneRow(row, page.busy, actions) }
            page.problem?.let { problem -> item { PromptText(stringResource(problem.text)) } }
            page.unwritten?.let { text ->
                item {
                    ClaudeChip(stringResource(R.string.remote_page_write_again, text), Icons.Default.Refresh) {
                        actions.onCommand(RemoteCommand.WriteOnPage(text))
                    }
                }
            }
            if (page.problem != null) {
                item {
                    ClaudeChip(
                        stringResource(R.string.remote_page_reopen), Icons.Default.Refresh, primary = true, onClick = actions.onReopen,
                    )
                }
            } else {
                item { ClaudeChip(stringResource(R.string.remote_dictate), WearIcons.Mic, primary = true, onClick = actions.onDictate) }
                item { SmallChip(stringResource(R.string.remote_write), actions.onWrite) }
            }
            item {
                ClaudeChip(stringResource(R.string.remote_page_down), Icons.Default.KeyboardArrowDown) {
                    actions.onCommand(RemoteCommand.ScrollPage(down = true))
                }
            }
            item { SmallChip(stringResource(R.string.remote_page_screen), actions.onScreen) }
            item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
        }
    }
}

@Composable
private fun PhoneRow(row: PageRow, busy: Boolean, actions: PageActions) {
    when (row.kind) {
        PageRowKind.TEXT -> Text(
            row.text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            style = MaterialTheme.typography.body2,
        )
        PageRowKind.BUTTON -> ClaudeChip(row.text, picture = null, enabled = !busy) {
            actions.onCommand(RemoteCommand.PressOnPage(row.id))
        }
        PageRowKind.FIELD -> Text(
            row.text.ifEmpty { stringResource(R.string.remote_page_field) },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colors.surface)
                .clickable(role = Role.Button, onClick = actions.onDictate)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.body2,
            color = if (row.text.isEmpty()) MaterialTheme.colors.onSurfaceVariant else MaterialTheme.colors.primaryVariant,
        )
    }
}
