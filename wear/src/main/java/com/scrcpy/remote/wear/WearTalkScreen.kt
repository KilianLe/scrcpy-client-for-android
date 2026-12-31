package com.scrcpy.remote.wear

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.PageRow
import com.scrcpy.remote.watch.PageRowKind
import com.scrcpy.remote.watch.PhonePages
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RowPlace
import com.scrcpy.remote.watch.Talk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The way home and the title. */
private const val ROWS_ABOVE = 2

/** Rows left before the first one when older ones are asked for. */
private const val OLDER_MARGIN = 3
private const val LAYOUT_MS = 1_000L

/**
 * A conversation, opened on its end, with its title and the way to answer always in sight.
 * What comes before is asked for as the crown reaches its start.
 */
@Composable
internal fun TalkList(
    title: String,
    talk: Talk,
    /** True for older messages, and false for the latest ones. */
    onScroll: (Boolean) -> Unit,
    /** Null when there is no way to answer. */
    onMic: (() -> Unit)?,
    micLabel: String,
    onHome: () -> Unit,
    /** The number of a row, then the row and the one before it. */
    row: @Composable (Int, PageRow, PageRow?) -> Unit,
    /** The number of the row to open it on, instead of its end. */
    startAt: Int? = null,
    /** The number of the row that is read, or null at the end. */
    onReading: (Int?) -> Unit = {},
    /** Whether the user is at the very end, which the phone is then asked to make sure of. */
    onEnd: ((Boolean) -> Unit)? = null,
    /** Goes on to the next message as it comes. Otherwise there is only a word about it, for texts that are long to read. */
    follows: Boolean = true,
    /** What is under the conversation is what to see first. */
    startsUnder: Boolean = false,
    titleColor: Color = MaterialTheme.colors.primaryVariant,
    footer: ScalingLazyListScope.() -> Unit,
) {
    // Another conversation, or another part of it, is opened on its own end.
    key(talk.turn) {
        val last = talk.rows.size + ROWS_ABOVE - 1
        val end = talk.first + talk.rows.size
        val start = startAt?.let { (it - talk.first + ROWS_ABOVE).coerceIn(ROWS_ABOVE, last) } ?: last
        val listState = rememberScalingLazyListState(initialCenterItemIndex = if (startsUnder) last + 1 else start)
        val scope = rememberCoroutineScope()
        val scroll by rememberUpdatedState(onScroll)
        val reading by rememberUpdatedState(onReading)
        val atEnd by rememberUpdatedState(onEnd)
        var seenEnd by remember { mutableIntStateOf(end) }
        // The number of the row in the middle of the screen, once the list has been laid out.
        var middle by remember { mutableStateOf<Int?>(null) }
        // The crown moves this many times a second: only what changes something is to be told.
        val isAtStart by remember { derivedStateOf { middle != null && listState.centerItemIndex < ROWS_ABOVE + OLDER_MARGIN } }
        val isAtEnd by remember(last) { derivedStateOf { middle != null && listState.centerItemIndex >= last } }

        LaunchedEffect(talk.first, talk.hasOlder) {
            val before = middle
            if (before == null) {
                withTimeoutOrNull(LAYOUT_MS) { snapshotFlow { listState.centerItemIndex }.first { it >= start } }
            } else if (before - talk.first + ROWS_ABOVE != listState.centerItemIndex) {
                // Older ones have come above: the same row stays in the middle.
                listState.scrollToItem(before - talk.first + ROWS_ABOVE)
                withFrameNanos { }
            }
            var isAsked = false
            snapshotFlow { listState.centerItemIndex }.collect { center ->
                val number = talk.first + (center - ROWS_ABOVE).coerceAtLeast(0)
                middle = number
                reading(number.takeIf { center < last })
                val wantsOlder = talk.hasOlder && center < ROWS_ABOVE + OLDER_MARGIN
                if (wantsOlder && !isAsked) scroll(true)
                isAsked = wantsOlder
            }
        }
        LaunchedEffect(isAtEnd, isAtStart, talk) {
            val hasMore = !talk.isAtEnd || (onEnd != null && !talk.isEndKnown)
            // One way at a time, when all of it is short.
            if (isAtEnd && hasMore && !(isAtStart && talk.hasOlder)) scroll(false)
        }
        LaunchedEffect(isAtEnd, talk.isAtEnd, talk.isEndKnown) { atEnd?.invoke(isAtEnd && talk.isAtEnd && talk.isEndKnown) }
        LaunchedEffect(end, isAtEnd) {
            val added = end - seenEnd
            // Whoever was reading the last message goes on to the next one: the first of them, if there are more.
            if (follows && added > 0 && !isAtEnd && listState.centerItemIndex == last - added) {
                listState.animateScrollToItem(last - added + 1)
            }
            if (listState.centerItemIndex >= last) seenEnd = end
        }
        LaunchedEffect(startsUnder) { if (startsUnder) listState.animateScrollToItem(last + 1) }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            RemoteList(onHome, listState = listState, opensOnTop = !follows) {
                item(key = "title") { ListTitle(title) }
                talk.rows.forEachIndexed { index, shown ->
                    // The place on the screen is kept while older ones come before.
                    item(key = talk.first + index) { row(talk.first + index, shown, talk.rows.getOrNull(index - 1)) }
                }
                footer()
            }
            if (!isAtStart) TalkTitle(title, titleColor, Modifier.align(Alignment.TopCenter))
            if (end > seenEnd && !isAtEnd) {
                CompactChip(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                    onClick = { scope.launch { listState.animateScrollToItem(last) } },
                    label = { Text(stringResource(R.string.remote_chat_new)) },
                )
            } else if (onMic != null) {
                Button(
                    onClick = onMic,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(38.dp)
                        .semantics { contentDescription = micLabel },
                ) {
                    Icon(WearIcons.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun TalkTitle(title: String, color: Color, modifier: Modifier) {
    Text(
        title,
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black, Color.Black, Color.Transparent)))
            .padding(start = 56.dp, end = 56.dp, top = 10.dp, bottom = 12.dp),
        style = MaterialTheme.typography.caption3,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Claude's latest sessions one at a time: the crown goes from each to the next, and a tap opens it. */
@Composable
internal fun WearSessionsScreen(page: RemoteUiState.PhoneText, actions: PageActions) {
    if (page.busy) {
        Loading()
        return
    }
    val look = ClaudeLook.of(page.from) ?: ClaudeLook.CHAT
    key(page.turn) {
        val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = listState) }) {
            ScalingLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .rotaryScrollable(
                        behavior = RotaryScrollableDefaults.snapBehavior(scrollableState = listState),
                        focusRequester = focusRequester,
                    ),
                state = listState,
                flingBehavior = ScalingLazyColumnDefaults.snapFlingBehavior(state = listState),
                horizontalAlignment = Alignment.CenterHorizontally,
                // The one above stops on each session; the list's own does not.
                rotaryScrollableBehavior = null,
            ) {
                page.latestSessions.forEachIndexed { index, session ->
                    item(key = session.id) {
                        // All of them are to be looked through, more than the latest ones.
                        if (page.allSessions) {
                            SessionRow(session, look) { actions.onSession(session) }
                        } else {
                            Session(session, index + 1, page.latestSessions.size, look, Modifier.fillParentMaxHeight(SESSION_HEIGHT)) {
                                actions.onSession(session)
                            }
                        }
                    }
                }
                item(key = "new") {
                    ClaudeChip(stringResource(R.string.remote_claude_ask), WearIcons.Mic, primary = true, onClick = actions.onDictate)
                }
                if (page.latestSessions.size < page.sessions.size) {
                    item(key = "all") {
                        val all = if (look == ClaudeLook.CODE) R.string.remote_claude_all else R.string.remote_claude_all_chats
                        SmallChip(stringResource(all), actions.onAllSessions)
                    }
                } else {
                    item(key = "down") {
                        SmallChip(stringResource(R.string.remote_page_down)) { actions.onCommand(RemoteCommand.ScrollPage(down = true)) }
                    }
                    item(key = "up") {
                        SmallChip(stringResource(R.string.remote_page_up)) { actions.onCommand(RemoteCommand.ScrollPage(down = false)) }
                    }
                }
                item(key = "other") {
                    val other = ClaudeLook.entries.first { it != look }
                    Row(Modifier.fillMaxWidth(0.7f)) { ClaudeTile(other, Modifier.weight(1f)) { actions.onClaude(other.page) } }
                }
                pageFooter(actions)
            }
        }
    }
}

private const val SESSION_HEIGHT = 0.8f

@Composable
private fun SessionRow(session: PageRow, look: ClaudeLook, onOpen: () -> Unit) {
    val said = PhonePages.partsOf(session.text)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(look.card)
            .clickable(onClickLabel = stringResource(R.string.remote_open), role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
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

@Composable
private fun Session(session: PageRow, position: Int, count: Int, look: ClaudeLook, modifier: Modifier, onOpen: () -> Unit) {
    // The app says its name first, then where it is and how it goes.
    val said = PhonePages.partsOf(session.text)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(look.card)
            .border(2.dp, look.color, RoundedCornerShape(26.dp))
            .clickable(onClickLabel = stringResource(R.string.remote_open), role = Role.Button, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ClaudeBadge(look, stringResource(R.string.remote_page_position, position, count))
        Text(
            said.first(),
            style = MaterialTheme.typography.title3,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (said.size > 1) {
            Text(
                said.drop(1).joinToString(" \u00B7 "),
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The other ways to see the page, for when it is not shown well here. */
private fun ScalingLazyListScope.pageFooter(actions: PageActions) {
    item { SmallChip(stringResource(R.string.remote_page_list), actions.onList) }
    item { SmallChip(stringResource(R.string.remote_page_screen), actions.onScreen) }
    item { SmallChip(stringResource(R.string.remote_page_report), actions.onReport) }
}

/** What Claude answered, to be read whole, and what it asks for, with the buttons of its app. */
@Composable
internal fun WearClaudeTalkScreen(page: RemoteUiState.PhoneText, actions: PageActions) {
    val look = ClaudeLook.of(page.from) ?: ClaudeLook.CHAT
    val under = page.rows.drop(page.rows.indexOfLast { it.place != RowPlace.OUTSIDE } + 1)
    val written = under.lastOrNull { it.kind == PageRowKind.FIELD }?.text.orEmpty()
    TalkList(
        title = stringResource(look.label),
        titleColor = look.text,
        talk = page.talk,
        onScroll = { older -> actions.onCommand(RemoteCommand.ScrollPage(down = !older)) },
        onMic = actions.onDictate,
        micLabel = stringResource(R.string.remote_dictate),
        onHome = actions.onHome,
        row = { _, row, _ -> ClaudeRow(row, page.busy, look, actions) },
        follows = false,
        // What was written is still to be sent, with the button that is there.
        startsUnder = written.isNotEmpty() || page.unwritten != null,
    ) {
        page.problem?.let { problem ->
            item { PromptText(stringResource(problem.text)) }
            item {
                ClaudeChip(stringResource(R.string.remote_page_reopen), Icons.Default.Refresh, primary = true, onClick = actions.onReopen)
            }
        }
        page.unwritten?.let { text ->
            item {
                ClaudeChip(stringResource(R.string.remote_page_write_again, text), Icons.Default.Refresh) {
                    actions.onCommand(RemoteCommand.WriteOnPage(text))
                }
            }
        }
        if (written.isNotEmpty()) item { PromptText(stringResource(R.string.remote_page_written, written)) }
        for (row in under) {
            if (row.kind == PageRowKind.BUTTON) item { ClaudeRow(row, page.busy, look, actions) }
        }
        item { SmallChip(stringResource(R.string.remote_write), actions.onWrite) }
        pageFooter(actions)
    }
}

@Composable
private fun ClaudeRow(row: PageRow, busy: Boolean, look: ClaudeLook, actions: PageActions) {
    when {
        row.kind == PageRowKind.BUTTON -> PageButton(
            // In a conversation, what is wide is no conversation to choose.
            if (row.place == RowPlace.WIDE) row.copy(place = RowPlace.START) else row, busy, look,
        ) { actions.onCommand(RemoteCommand.PressOnPage(row.id)) }
        row.place == RowPlace.END -> Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp), contentAlignment = Alignment.CenterEnd) {
            Text(
                row.text,
                modifier = Modifier
                    .widthIn(max = 160.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colors.primary)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                color = MaterialTheme.colors.onPrimary,
                style = MaterialTheme.typography.body2,
            )
        }
        else -> Text(
            row.text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            style = MaterialTheme.typography.body2,
        )
    }
}
