package com.scrcpy.remote.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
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
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.ChatSearch
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.MessageFinder
import com.scrcpy.remote.watch.MessageRows
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.PictureNote
import com.scrcpy.remote.watch.Reaction
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RowPlace
import com.scrcpy.remote.watch.ScreenMessages
import kotlinx.coroutines.flow.first
import java.util.Date
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The colour people know each app by. */
private fun colorOf(app: String): Color = when {
    app == "Messenger" -> Color(0xFF8B5CF6)
    app == "WhatsApp" -> Color(0xFF1FA855)
    // A yellow dark enough for a white text.
    app == "Snapchat" -> Color(0xFF857500)
    app == "Instagram" -> Color(0xFFC13584)
    // From another phone, as "Microsoft Teams" or "Teams".
    "Teams" in app -> Color(0xFF5B5FC7)
    "Outlook" in app -> Color(0xFF0F6CBD)
    app == "Gmail" -> Color(0xFFC5402F)
    else -> Color(0xFF3B6FD4)
}

@Composable
internal fun WearChatsScreen(chats: List<Chat>, onPick: (Chat) -> Unit, onFind: () -> Unit, onHome: () -> Unit) {
    AskToNotify()
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_messages)) }
        item { ClaudeChip(stringResource(R.string.remote_find), Icons.Default.Search, onClick = onFind) }
        if (chats.isEmpty()) item { PromptText(stringResource(R.string.remote_chats_none)) }
        for (chat in chats) {
            item(key = chat.id) {
                ChatRow(chat) { onPick(chat) }
            }
        }
    }
}

@Composable
private fun ChatRow(chat: Chat, onClick: () -> Unit) {
    val last = chat.lines.last()
    val weight = if (chat.unread > 0) FontWeight.Bold else FontWeight.Normal
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(chat.title, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                startOf(chat, last),
                fontWeight = weight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        icon = { Monogram(chat.title, chat.app, chat.unread) },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

/** First the app, then the name, dictated or typed. */
@Composable
internal fun WearFindChatScreen(
    page: RemoteUiState.FindChat,
    onApp: (RemoteShortcut) -> Unit,
    onDictate: () -> Unit,
    onWrite: () -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(page.app?.label ?: stringResource(R.string.remote_find)) }
        if (page.app == null) {
            for (app in page.apps) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onApp(app) },
                        label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        icon = { Monogram(app.label, app.label) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
            }
        } else {
            item { PromptText(stringResource(R.string.remote_find_prompt)) }
            findAgain(R.string.remote_dictate, onDictate, onWrite)
        }
    }
}

private fun ScalingLazyListScope.findAgain(@StringRes dictate: Int, onDictate: () -> Unit, onWrite: () -> Unit) {
    item { ClaudeChip(stringResource(dictate), WearIcons.Mic, primary = true, onClick = onDictate) }
    item { ClaudeChip(stringResource(R.string.remote_write), Icons.Default.Edit, onClick = onWrite) }
}

/** [onPhone]: looks in the app too, when only what is here was shown. */
@Composable
internal fun WearFoundChatsScreen(
    page: RemoteUiState.FoundChats,
    onChat: (Chat) -> Unit,
    onRow: (PageRow) -> Unit,
    onPhone: () -> Unit,
    onDictate: () -> Unit,
    onWrite: () -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(page.query) }
        for (chat in page.known) item { ChatRow(chat) { onChat(chat) } }
        val rows = page.rows
        if (rows == null) {
            item { ClaudeChip(stringResource(R.string.remote_find_on_phone, page.app.label), Icons.Default.Search, onClick = onPhone) }
        } else {
            if (rows.isEmpty()) item { PromptText(stringResource(R.string.remote_no_results)) }
            for (row in rows) {
                item {
                    val name = ChatSearch.nameIn(row.text, page.query)
                    val rest = PhonePages.partsOf(row.text).filter { it != name }.joinToString(" \u00B7 ")
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onRow(row) },
                        label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = if (rest.isEmpty()) null else ({ Text(rest, maxLines = 1, overflow = TextOverflow.Ellipsis) }),
                        icon = { Monogram(name, page.app.label) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
            }
        }
        findAgain(R.string.remote_dictate_again, onDictate, onWrite)
    }
}

/** The conversation that was searched for, as the phone's screen shows it: no notification tells about it yet. */
@Composable
internal fun WearFoundTalkScreen(
    page: RemoteUiState.PhoneText,
    found: FoundChat,
    actions: PageActions,
    onReply: () -> Unit,
    onScreen: () -> Unit,
) {
    val talk = page.talk
    val isGroup = talk.rows.filter { it.place == RowPlace.START && it.sender.isNotEmpty() }.distinctBy { it.sender }.size > 1
    TalkList(
        title = found.name,
        // Nothing was ever written there, or the phone shows something else.
        talk = if (talk.rows.isEmpty() || page.problem != null) talk.copy(isAtEnd = true, hasOlder = false) else talk,
        onScroll = { older -> actions.onCommand(RemoteCommand.ScrollPage(down = !older)) },
        onMic = onReply,
        micLabel = stringResource(R.string.remote_write),
        onHome = actions.onHome,
        row = { _, row, before ->
            val press = { actions.onCommand(RemoteCommand.PressOnPage(row.id)) }
            if (row.kind == PageRowKind.TEXT) {
                val sender = row.sender.takeIf { isGroup && row.place == RowPlace.START && it != before?.sender }.orEmpty()
                WholeBubble(row, colorOf(found.app), sender, reaction = null, onClick = null)
            } else {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    contentAlignment = if (row.place == RowPlace.END) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    when (row.kind) {
                        PageRowKind.PICTURE -> PictureToCome(PictureNote.of(row.text), R.string.remote_chat_picture_see, onScreen)
                        PageRowKind.CHOICE, PageRowKind.CHOSEN ->
                            PollAnswer(row.text, isChosen = row.kind == PageRowKind.CHOSEN, isBusy = page.busy, onClick = press)
                        PageRowKind.VOICE -> VoiceButton(row.text, isBusy = page.busy, onClick = press)
                        else -> SmallChip(row.text, press)
                    }
                }
            }
        },
    ) {
        page.problem?.let { problem ->
            item { PromptText(stringResource(problem.text)) }
            item { SmallChip(stringResource(R.string.remote_page_reopen), actions.onReopen) }
        }
        item { SmallChip(stringResource(R.string.remote_page_screen), onScreen) }
        item { SmallChip(stringResource(R.string.remote_page_list), actions.onList) }
        item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
    }
}

/** The last message, after who wrote it when the title does not say it. */
@Composable
private fun startOf(chat: Chat, last: ChatLine): String {
    val text = last.text.ifEmpty { stringResource(R.string.remote_chat_picture) }
    return when {
        last.sender.isEmpty() -> stringResource(R.string.remote_chat_mine, text)
        last.sender != chat.title -> stringResource(R.string.remote_chat_from, last.sender.substringBefore(' '), text)
        else -> text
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
private fun Monogram(name: String, app: String, unreadCount: Int = 0) {
    Box(Modifier.size(30.dp).background(colorOf(app), CircleShape), contentAlignment = Alignment.Center) {
        Text(monogram(name), Modifier.clearAndSetSemantics { }, color = Color.White, fontSize = 12.sp)
        if (unreadCount > 0) {
            val unread = pluralStringResource(R.plurals.remote_unread, unreadCount, unreadCount)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 3.dp, y = (-3).dp)
                    .size(12.dp)
                    .background(MaterialTheme.colors.surface, CircleShape)
                    .padding(2.dp)
                    .background(MaterialTheme.colors.primary, CircleShape)
                    .semantics { contentDescription = unread },
            )
        }
    }
}

/** What a conversation page can do. */
internal class ChatActions(
    val onLine: (ChatLine) -> Unit,
    val onPicture: (ImageBitmap) -> Unit,
    /** Asks for the picture of a message, or null when they come by themselves. */
    val onLoad: ((ChatLine) -> Unit)?,
    val onReply: () -> Unit,
    /** The last message has been seen. */
    val onRead: () -> Unit,
    /** Presses a row on the phone. True when it opens a page of its own there. */
    val onPress: (Int, Boolean) -> Unit,
    /** Asks for the picture of a row, again or because they do not come by themselves. */
    val onRetry: (Int) -> Unit,
    val onReading: (Int?) -> Unit,
    /** True for older messages, and false for the latest ones. */
    val onScroll: (Boolean) -> Unit,
    val onRefresh: () -> Unit,
    val onOptions: () -> Unit,
    /** Opens it on the phone, when it does not by itself, and reads it there when the rest is here already. */
    val onOpen: () -> Unit,
    val onScreen: () -> Unit,
    val onHome: () -> Unit,
)

/**
 * A tap on a message is to react to it. What the notifications told is there at once, and the whole
 * conversation takes its place as soon as the phone shows it. Both open on the first message that was
 * not read yet, and the last one being seen is what makes them read. [opens]: on the phone too.
 */
@Composable
internal fun WearChatScreen(
    chat: Chat,
    whole: WholeChat?,
    pictures: Map<String, ImageBitmap>,
    opens: Boolean,
    actions: ChatActions,
) {
    val known = whole?.takeIf { it.id == chat.id && opens }
    if (known != null && known.talk.rows.isNotEmpty()) {
        WholeTalk(chat, known, pictures, actions)
        return
    }
    val group = isGroup(chat)
    // The phone may count them as read as soon as it opens the conversation.
    val unread = remember(chat.id) { chat.unread }
    val isOpening = opens && known?.problem == null
    key(chat.lines.size) {
        val count = chat.lines.size
        val firstNew = if (unread in 1..count) count - unread + 1 else if (unread > 0) 1 else count
        // The way home comes first, then the title.
        val listState = rememberScalingLazyListState(initialCenterItemIndex = firstNew + 1)
        LaunchedEffect(chat.unread, isOpening) {
            // While it opens, there may be more to read than what is here.
            if (chat.unread == 0 || isOpening || count < minOf(chat.unread, Chats.MAX_LINES)) return@LaunchedEffect
            snapshotFlow { listState.centerItemIndex }.first { it >= count + 1 }
            actions.onRead()
        }
        RemoteList(actions.onHome, listState = listState) {
            item { ListTitle(chat.title) }
            for (line in chat.lines) {
                item { Bubble(chat, line, group, pictures[line.id], actions) }
            }
            if (opens || !chat.isWhole) {
                item {
                    val unopened = if (opensByItself(chat)) R.string.remote_chat_unopened_choice else R.string.remote_chat_unopened
                    WholeStatus(known, if (opens) R.string.remote_chat_opening else unopened)
                }
            }
            if (chat.canReply) {
                item {
                    ClaudeChip(stringResource(R.string.remote_chat_reply), WearIcons.Mic, primary = true, onClick = actions.onReply)
                }
            }
            chatFooter(known, opens, actions, chat.isWhole)
        }
    }
}

@Composable
private fun WholeStatus(whole: WholeChat?, @StringRes otherwise: Int = R.string.remote_chat_opening) {
    Text(
        stringResource(whole?.problem?.text ?: otherwise),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        style = MaterialTheme.typography.caption3,
        color = MaterialTheme.colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** [isWhole]: only the pictures and the like are left to see on the phone. */
private fun ScalingLazyListScope.chatFooter(whole: WholeChat?, opens: Boolean, actions: ChatActions, isWhole: Boolean = false) {
    if (whole?.problem != null) item { SmallChip(stringResource(R.string.remote_page_refresh), actions.onRefresh) }
    if (opens) {
        item { SmallChip(stringResource(R.string.remote_chat_options), actions.onOptions) }
    } else {
        val open = if (isWhole) R.string.remote_chat_see_all else R.string.remote_open_on_phone
        item { SmallChip(stringResource(open), actions.onOpen) }
        item { SmallChip(stringResource(R.string.remote_page_screen), actions.onScreen) }
        item { SmallChip(stringResource(R.string.remote_chat_options), actions.onOptions) }
    }
}

@Composable
private fun WholeTalk(chat: Chat, whole: WholeChat, pictures: Map<String, ImageBitmap>, actions: ChatActions) {
    val group = isGroup(chat)
    // Once the phone is locked, the next messages only come with its notifications.
    // The user's own answers are not to be missed when the phone's screen does not say whose they are.
    val unseen = remember(whole.talk.rows, chat.lines) { ScreenMessages.unseen(whole.talk.rows, chat.lines) }
    val since = if (whole.problem == null) {
        emptyList()
    } else {
        chat.lines.filter { line -> line.atMs > whole.readAtMs && unseen.values.none { line in it } }
    }
    val last = chat.lines.last()
    var isAtEnd by remember(whole.talk.turn) { mutableStateOf(false) }
    // Also for the messages that come while the end is on the screen.
    LaunchedEffect(isAtEnd, chat.unread) { if (isAtEnd && chat.unread > 0) actions.onRead() }
    TalkList(
        title = chat.title,
        // Once the phone is not followed any more, this is all there is of it.
        talk = if (whole.problem == null) whole.talk else whole.talk.copy(isAtEnd = true, isEndKnown = true, hasOlder = false),
        onScroll = actions.onScroll,
        onMic = actions.onReply.takeIf { chat.canReply },
        micLabel = stringResource(R.string.remote_chat_reply),
        onHome = actions.onHome,
        startAt = whole.startAt,
        onReading = actions.onReading,
        onEnd = { isAtEnd = it },
        row = { number, row, before ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (row.kind == PageRowKind.TEXT) {
                    val line = chat.lines.lastOrNull { it.text.isNotEmpty() && MessageFinder.shows(row.text, it.text) }
                    WholeBubble(
                        row,
                        color = colorOf(chat.app),
                        // Said once for all that somebody writes in a row.
                        sender = row.sender.takeIf { group && row.place == RowPlace.START && it != before?.sender }.orEmpty(),
                        reaction = line?.reaction,
                        onClick = line?.takeIf { chat.canReact }?.let { { actions.onLine(it) } },
                    )
                } else {
                    SpecialRow(row, number, whole, actions)
                }
                for (line in unseen[number - whole.talk.first].orEmpty()) Bubble(chat, line, group, pictures[line.id], actions)
            }
        },
    ) {
        for (line in since) item { Bubble(chat, line, group, pictures[line.id], actions) }
        val picture = pictures[last.id]
        // For the apps whose pictures are not seen on the phone's screen.
        val isShown = whole.talk.rows.any { it.kind == PageRowKind.PICTURE }
        if (since.isEmpty() && picture != null && !isShown) item { Picture(picture, actions.onPicture) }
        if (whole.problem != null) item { WholeStatus(whole) }
        chatFooter(whole, opens = true, actions)
    }
}

/** What is not a text in a conversation: a picture, an answer of a poll or one of its buttons. */
@Composable
private fun SpecialRow(row: PageRow, number: Int, whole: WholeChat, actions: ChatActions) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        contentAlignment = if (row.place == RowPlace.END) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        when (row.kind) {
            PageRowKind.PICTURE -> {
                val seen = whole.pictures[number]
                if (seen != null) {
                    Picture(seen.picture, actions.onPicture)
                } else {
                    val text = when {
                        number in whole.missed || whole.problem != null -> R.string.remote_chat_picture_retry
                        whole.wanted?.contains(number) == false -> R.string.remote_chat_picture_ask
                        else -> null
                    }
                    PictureToCome(PictureNote.of(row.text), text) { actions.onRetry(number) }
                }
            }
            PageRowKind.CHOICE, PageRowKind.CHOSEN -> PollAnswer(
                row.text,
                isChosen = row.kind == PageRowKind.CHOSEN,
                isBusy = whole.pressed == number,
                onClick = { actions.onPress(number, false) },
            )
            PageRowKind.VOICE -> VoiceButton(row.text, isBusy = whole.pressed == number) { actions.onPress(number, false) }
            else -> SmallChip(row.text) { actions.onPress(number, true) }
        }
    }
}

/** Plays a voice message on the phone, whose app keeps the sound for itself. */
@Composable
private fun VoiceButton(name: String, isBusy: Boolean, onClick: () -> Unit) {
    val isPlaying = MessageRows.isPlaying(name)
    val action = stringResource(if (isPlaying) R.string.remote_pause else R.string.remote_play)
    Row(
        Modifier
            .width(PICTURE_WIDTH)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(enabled = !isBusy, onClickLabel = action, role = Role.Button, onClick = onClick)
            .padding(6.dp)
            .alpha(if (isBusy) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(32.dp).background(MaterialTheme.colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                if (isPlaying) WearIcons.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colors.onPrimary,
            )
        }
        Column {
            Text(stringResource(R.string.remote_chat_voice), style = MaterialTheme.typography.body2)
            Text(
                stringResource(R.string.remote_chat_voice_where),
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * Takes the room of the picture until it is there, so that nothing moves under the finger. [text]
 * tells why it is to be tapped, and is null while the picture is on its way.
 */
@Composable
private fun PictureToCome(note: PictureNote?, @StringRes text: Int?, onAsk: () -> Unit) {
    val shape = if (note == null || note.height == 0) 1f else (note.width.toFloat() / note.height).coerceIn(0.5f, 2f)
    Box(
        Modifier
            .width(PICTURE_WIDTH)
            .aspectRatio(shape)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colors.surface)
            .clickable(enabled = text != null, role = Role.Button, onClick = onAsk),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (text == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Text(
                stringResource(text ?: R.string.remote_chat_picture_loading),
                modifier = Modifier.padding(horizontal = 8.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.caption3,
                color = MaterialTheme.colors.onSurfaceVariant,
            )
        }
    }
}

/** A tap votes at once, as on the phone, and one more takes the vote back. */
@Composable
private fun PollAnswer(text: String, isChosen: Boolean, isBusy: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colors.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colors.surface)
            .toggleable(value = isChosen, enabled = !isBusy, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .alpha(if (isBusy) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(20.dp).border(2.dp, accent, CircleShape).background(if (isChosen) accent else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (isChosen) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colors.onPrimary,
                )
            }
        }
        Text(text, style = MaterialTheme.typography.body2)
    }
}

private val PICTURE_WIDTH = 150.dp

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
        modifier = Modifier.width(PICTURE_WIDTH).clip(RoundedCornerShape(14.dp)).clickable { onClick(picture) },
        contentScale = ContentScale.FillWidth,
    )
}

/** What the options of a conversation do. */
internal class ChatOptionActions(
    val onMute: (Boolean) -> Unit,
    val onPicture: (ImageBitmap) -> Unit,
    val onRefresh: () -> Unit,
    val onScreen: () -> Unit,
    val onList: () -> Unit,
    val onReport: () -> Unit,
    val onHome: () -> Unit,
)

/** [opens]: the conversation is read on the phone's screen. [mutedUntil]: its notifications are kept back until then. */
@Composable
internal fun WearChatOptionsScreen(
    chat: Chat,
    pictures: Map<String, ImageBitmap>,
    opens: Boolean,
    mutedUntil: Long?,
    actions: ChatOptionActions,
) {
    val time = DateFormat.getTimeFormat(LocalContext.current)
    val shown = chat.lines.mapNotNull { pictures[it.id] }
    RemoteList(actions.onHome) {
        item { ListTitle(chat.title) }
        if (opens) {
            item { ClaudeChip(stringResource(R.string.remote_page_refresh), Icons.Default.Refresh, onClick = actions.onRefresh) }
            item { ClaudeChip(stringResource(R.string.remote_page_screen), WearIcons.PhoneAndroid, onClick = actions.onScreen) }
            item { ClaudeChip(stringResource(R.string.remote_page_list), WearIcons.QueueMusic, onClick = actions.onList) }
        }
        item {
            val label = if (mutedUntil == null) {
                stringResource(R.string.remote_chat_mute)
            } else {
                stringResource(R.string.remote_chat_unmute, time.format(Date(mutedUntil)))
            }
            ClaudeChip(label, Icons.Default.Notifications, primary = mutedUntil != null) { actions.onMute(mutedUntil == null) }
        }
        if (opens) item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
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
            val load = actions.onLoad?.takeIf { picture == null && line.hasPicture }
            if (load != null) SmallChip(stringResource(R.string.remote_chat_picture_see)) { load(line) }
            if (line.text.isNotEmpty() || (picture == null && load == null)) {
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
internal fun WearReplyScreen(
    title: String,
    answers: List<String>,
    onDictate: () -> Unit,
    onWrite: () -> Unit,
    onText: (String) -> Unit,
) {
    RemoteList {
        item { ListTitle(title) }
        item { ClaudeChip(stringResource(R.string.remote_dictate), WearIcons.Mic, primary = true, onClick = onDictate) }
        item { ClaudeChip(stringResource(R.string.remote_write), Icons.Default.Edit, onClick = onWrite) }
        for (answer in answers) item { ClaudeChip(answer, picture = null) { onText(answer) } }
    }
}

/** What was understood, whole, before it is sent. [to]: who gets it, when that was only just chosen. */
@Composable
internal fun WearConfirmReplyScreen(
    text: String,
    onSend: () -> Unit,
    onDictate: () -> Unit,
    onWrite: () -> Unit,
    onCancel: () -> Unit,
    to: String? = null,
) {
    RemoteList {
        if (to != null) item { ListTitle(to) }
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
    /** Claude's other page. */
    val onClaude: (ClaudePage) -> Unit,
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
    val look = ClaudeLook.of(page.from)
    key(page.turn, page.rows.isEmpty()) {
        RemoteList(actions.onHome, startAt = if (writes) page.rows.size else 1) {
            item { SmallChip(stringResource(R.string.remote_page_up)) { actions.onCommand(RemoteCommand.ScrollPage(down = false)) } }
            for (row in page.rows) item { PhoneRow(row, page.busy, look, actions) }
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
            item { SmallChip(stringResource(R.string.remote_page_down)) { actions.onCommand(RemoteCommand.ScrollPage(down = true)) } }
            item { SmallChip(stringResource(R.string.remote_page_screen), actions.onScreen) }
            item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
        }
    }
}

@Composable
private fun PhoneRow(row: PageRow, busy: Boolean, look: ClaudeLook?, actions: PageActions) {
    when (row.kind) {
        PageRowKind.TEXT -> Text(
            row.text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            style = MaterialTheme.typography.body2,
        )
        PageRowKind.BUTTON -> PageButton(row, busy, look) { actions.onCommand(RemoteCommand.PressOnPage(row.id)) }
        PageRowKind.VOICE, PageRowKind.CHOICE, PageRowKind.CHOSEN -> ClaudeChip(
            row.text,
            picture = if (row.kind == PageRowKind.CHOSEN) Icons.Default.Check else null,
            enabled = !busy,
        ) {
            actions.onCommand(RemoteCommand.PressOnPage(row.id))
        }
        PageRowKind.PICTURE -> Text(
            stringResource(R.string.remote_chat_picture),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            style = MaterialTheme.typography.caption3,
            color = MaterialTheme.colors.onSurfaceVariant,
        )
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
