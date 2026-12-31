package com.scrcpy.remote.wear

import android.app.Activity
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings as WatchPages
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.VideoPage
import com.scrcpy.remote.watch.Tickets
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/**
 * Voice remote: the time in the middle, tapped to speak, with the shortcuts and the phone's screen
 * around it. All but the screen works over Bluetooth, without Watch Host.
 */
@Composable
internal fun WearRemoteScreen(
    viewModel: WearRemoteViewModel,
    dictateNow: Boolean,
    onDictationStarted: () -> Unit,
    onOpenScreen: (MirrorView) -> Unit,
    streamConfig: WearStreamConfig,
    onStreamConfig: ((WearStreamConfig) -> WearStreamConfig) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        // Some watches have no page for the Wi-Fi alone.
        val pages = listOf(WatchPages.ACTION_WIFI_SETTINGS, WatchPages.ACTION_SETTINGS)
        for (request in viewModel.wifiRequests) pages.firstOrNull { page ->
            try {
                context.startActivity(Intent(page))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }
    val openScreen by rememberUpdatedState(onOpenScreen)
    LaunchedEffect(viewModel) { for (view in viewModel.screenRequests) openScreen(view) }
    val state by viewModel.state.collectAsState()
    val shortcuts by viewModel.shortcuts.collectAsState()
    val icons by viewModel.icons.collectAsState()
    val media by viewModel.media.collectAsState()
    val crash by viewModel.crash.collectAsState()
    val prompt = stringResource(
        when (state) {
            is RemoteUiState.Claude, is RemoteUiState.AskClaude -> R.string.remote_claude_prompt
            is RemoteUiState.FindChat, is RemoteUiState.FoundChats -> R.string.remote_find_prompt
            is RemoteUiState.ChatReply, is RemoteUiState.ChatConfirm, is RemoteUiState.PhoneText,
            is RemoteUiState.FoundReply, is RemoteUiState.FoundConfirm, RemoteUiState.Answers,
            -> R.string.remote_message_prompt
            else -> R.string.remote_dictation_prompt
        },
    )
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
    val typing = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(KEY_TYPED)
            ?.toString()?.let(WatchRemoteProtocol::cleanPrompt)?.let(viewModel::onWritten)
    }
    // The watch's own page to type, draw or pick an emoji. A watch without it still has the voice.
    val write: () -> Unit = {
        try {
            typing.launch(
                Intent(ACTION_WRITE).putExtra(EXTRA_FIELDS, arrayOf(RemoteInput.Builder(KEY_TYPED).setLabel(prompt).build())),
            )
        } catch (_: ActivityNotFoundException) {
            dictate()
        }
    }

    LaunchedEffect(dictateNow) {
        if (dictateNow) {
            onDictationStarted()
            dictate()
        }
    }
    BackHandler(enabled = state != RemoteUiState.Home) { viewModel.goBack() }

    crash?.let {
        CrashNote(it, onClose = viewModel::onCrashSeen)
        return
    }
    WearRemoteTheme(accentOf(state)) {
        val page = state
        if (page is RemoteUiState.Settings) {
            SettingsPage(viewModel, page, streamConfig, onStreamConfig)
        } else {
            RemotePage(viewModel, page, shortcuts, icons, media, dictate, write, onOpenScreen)
        }
    }
}

@Composable
private fun SettingsPage(
    viewModel: WearRemoteViewModel,
    state: RemoteUiState.Settings,
    streamConfig: WearStreamConfig,
    onStreamConfig: ((WearStreamConfig) -> WearStreamConfig) -> Unit,
) {
    val choices by viewModel.choices.collectAsState()
    val phone by viewModel.phoneChoices.collectAsState()
    val chats by viewModel.chats.collectAsState()
    val apps = (chats.values.map { it.app } + choices.alerts.keys).distinct().sorted()
    val actions = SettingsActions(
        onSection = viewModel::openSettings,
        onChange = viewModel::change,
        onPhone = viewModel::changeOnPhone,
        onScreen = onStreamConfig,
        onSaveHotspot = viewModel::saveHotspot,
        onAnswers = viewModel::openAnswers,
        onApp = viewModel::openAppSettings,
        onHome = viewModel::goHome,
    )
    WearSettingsScreen(state.section, choices, phone, streamConfig, apps, actions)
}

private fun accentOf(state: RemoteUiState): RemoteAccent = when (state) {
    is RemoteUiState.App -> RemoteAccent.of(state.shortcut?.kind)
    is RemoteUiState.Queue -> RemoteAccent.of(state.shortcut?.kind)
    is RemoteUiState.Chapters, RemoteUiState.VideoOptions -> RemoteAccent.YOUTUBE
    is RemoteUiState.Moods -> RemoteAccent.DEEZER
    is RemoteUiState.Claude, is RemoteUiState.AskClaude -> RemoteAccent.CLAUDE
    is RemoteUiState.PhoneText -> if (state.from is RemoteCommand.OpenClaude) RemoteAccent.CLAUDE else RemoteAccent.REMOTE
    is RemoteUiState.Results ->
        if (state.items.any { it.result.kind.isVideo }) RemoteAccent.YOUTUBE else RemoteAccent.DEEZER
    else -> RemoteAccent.REMOTE
}

@Composable
private fun RemotePage(
    viewModel: WearRemoteViewModel,
    state: RemoteUiState,
    shortcuts: List<RemoteShortcut>,
    icons: Map<String, ImageBitmap>,
    media: MediaView,
    dictate: () -> Unit,
    write: () -> Unit,
    onOpenScreen: (MirrorView) -> Unit,
) {
    val chats by viewModel.chats.collectAsState()
    val choices by viewModel.choices.collectAsState()
    when (state) {
        // Has a page of its own.
        is RemoteUiState.Settings -> Unit
        is RemoteUiState.AppSettings -> WearAppAlertsScreen(
            state.app,
            choices.alertsOf(state.app),
            onChange = { alerts -> viewModel.change { it.copy(alerts = it.alerts + (state.app to alerts)) } },
            onHome = viewModel::goHome,
        )
        RemoteUiState.Answers -> WearAnswersScreen(
            choices.answers(LocalContext.current),
            canReset = choices.answers != null,
            onDictate = dictate,
            onWrite = write,
            onRemove = viewModel::removeAnswer,
            onReset = viewModel::resetAnswers,
            onHome = viewModel::goHome,
        )
        RemoteUiState.Home, RemoteUiState.More -> {
            val tickets by viewModel.tickets.collectAsState()
            val hasMessages by viewModel.hasMessages.collectAsState()
            val playing = (media as? MediaView.Playing)?.media?.takeIf { it.playing }
            val ring = PlaceRing.of(shortcuts, hasMessages, playing != null && shortcuts.none { it.id == playing.shortcut })
            val news = RingNews(
                playing = playing?.shortcut,
                hasTicket = LocalDateTime.now().let { now -> tickets.any { Tickets.isToday(it, now) } },
                unread = chats.values.any { it.unread > 0 },
            )
            val open: (RingPlace) -> Unit = { place ->
                when (place) {
                    is RingPlace.App -> viewModel.openShortcut(place.shortcut)
                    RingPlace.Messages -> viewModel.openChats()
                    RingPlace.Screen -> onOpenScreen(MirrorView.PHONE)
                    RingPlace.Playing -> viewModel.openMedia()
                    RingPlace.More -> viewModel.openMore()
                    RingPlace.Settings -> viewModel.openSettings()
                }
            }
            if (state == RemoteUiState.Home) {
                RemoteRing(ring, news, icons, dictate, open)
            } else {
                MoreMenu(ring, news, icons, open, onHome = viewModel::goHome)
            }
        }
        is RemoteUiState.App -> AppPage(viewModel, state.shortcut, media, dictate, onOpenScreen)
        // Each list starts from its own top.
        is RemoteUiState.Results -> key(state.page) {
            val keeping by viewModel.keeping.collectAsState()
            WearResultsScreen(
                state,
                keeping,
                onKeep = viewModel::keepForLater,
                onPick = viewModel::pick,
                onHome = viewModel::goHome,
                onSuggestions = { viewModel.openSuggestions(it) },
                onScreen = { onOpenScreen(MirrorView.SUGGESTIONS) },
                onPhoneSearch = { viewModel.send(RemoteCommand.OpenYouTubeSearch(it)) },
            )
        }
        is RemoteUiState.Moods ->
            WearMoodsScreen(onMood = { viewModel.send(RemoteCommand.OpenMood(it)) }, onHome = viewModel::goHome)
        is RemoteUiState.Queue -> WearQueueScreen(
            state,
            onPick = viewModel::playQueueItem,
            onMoods = viewModel::openMoods,
            onHome = viewModel::goHome,
        )
        is RemoteUiState.Chapters ->
            WearChaptersScreen(state, onPick = viewModel::playChapter, onHome = viewModel::goHome)
        RemoteUiState.VideoOptions -> WearVideoOptionsScreen(
            onVideo = viewModel::onVideo,
            onVideos = viewModel::openSuggestions,
            onOpen = { shortcuts.firstOrNull { it.kind == ShortcutKind.YOUTUBE }?.let(viewModel::openApp) },
            onHome = viewModel::goHome,
        )
        RemoteUiState.Claude -> {
            val prompts by viewModel.prompts.collectAsState()
            WearClaudeScreen(
                prompts,
                onDictate = dictate,
                onOpen = { viewModel.send(RemoteCommand.OpenClaude(it, list = true)) },
                onPrompt = viewModel::askClaude,
                onForget = viewModel::forgetPrompts,
                onHome = viewModel::goHome,
            )
        }
        is RemoteUiState.AskClaude -> WearAskClaudeScreen(
            state.prompt,
            onSend = { viewModel.sendToClaude(it, state.prompt) },
            onDictateAgain = dictate,
            onCancel = viewModel::goBack,
        )
        RemoteUiState.ChatList -> WearChatsScreen(
            chats.values.sortedByDescending { it.lines.last().atMs },
            onPick = { viewModel.openChat(it.id) },
            onFind = viewModel::openFind,
            onHome = viewModel::goHome,
        )
        is RemoteUiState.FindChat -> WearFindChatScreen(
            state,
            onApp = { app ->
                viewModel.findIn(app)
                dictate()
            },
            onDictate = dictate,
            onWrite = write,
            onHome = viewModel::goHome,
        )
        is RemoteUiState.FoundChats -> WearFoundChatsScreen(
            state,
            onChat = { viewModel.openChat(it.id) },
            onRow = viewModel::openFound,
            onPhone = { viewModel.findChats(state.query, onPhone = true) },
            onDictate = dictate,
            onWrite = write,
            onHome = viewModel::goHome,
        )
        is RemoteUiState.FoundReply -> WearReplyScreen(
            state.to.name,
            choices.answers(LocalContext.current),
            onDictate = dictate,
            onWrite = write,
            onText = viewModel::confirmFound,
        )
        is RemoteUiState.FoundConfirm -> WearConfirmReplyScreen(
            state.text,
            to = state.to.name,
            onSend = { viewModel.sendToFound(state.text) },
            onDictate = dictate,
            onWrite = write,
            onCancel = viewModel::goBack,
        )
        is RemoteUiState.ChatShown -> {
            val pictures by viewModel.chatPictures.collectAsState()
            val whole by viewModel.whole.collectAsState()
            val openedHere by viewModel.openedHere.collectAsState()
            val chat = chats[state.id]
            if (chat == null) {
                Loading()
            } else {
                WearChatScreen(
                    chat,
                    whole,
                    pictures,
                    opens = choices.opens(chat) || openedHere == chat.id,
                    ChatActions(
                        onLine = { viewModel.chooseReaction(chat.id, it) },
                        onPicture = viewModel::showPicture,
                        onLoad = if (choices.loadsPictures) null else ({ viewModel.askPicture(chat.id, it) }),
                        onReply = { viewModel.openReply(chat.id) },
                        onRead = { viewModel.markRead(chat.id) },
                        onPress = viewModel::pressWhole,
                        onRetry = viewModel::retryPicture,
                        onReading = viewModel::onReadingAt,
                        onScroll = viewModel::readWhole,
                        onRefresh = { viewModel.openAgain(chat.id) },
                        onOptions = { viewModel.openChatOptions(chat.id) },
                        onOpen = { if (chat.isWhole) viewModel.openHere(chat.id) else viewModel.openOnPhone(chat.id) },
                        onScreen = { onOpenScreen(MirrorView.PHONE) },
                        onHome = viewModel::goHome,
                    ),
                )
            }
        }
        is RemoteUiState.ChatOptions -> chats[state.id]?.let { chat ->
            val pictures by viewModel.chatPictures.collectAsState()
            val muted by viewModel.muted.collectAsState()
            WearChatOptionsScreen(
                chat,
                pictures,
                opens = choices.opens(chat),
                mutedUntil = muted[chat.id],
                ChatOptionActions(
                    onMute = { viewModel.mute(chat.id, it) },
                    onPicture = viewModel::showPicture,
                    onRefresh = viewModel::refreshWhole,
                    onScreen = { viewModel.openPageScreen(MirrorView.PHONE) },
                    onList = { viewModel.openChatAsList(chat.id) },
                    onReport = viewModel::reportPage,
                    onHome = viewModel::goHome,
                ),
            )
        } ?: Loading()
        is RemoteUiState.React -> AsDrawn { WearReactScreen(state.line) { viewModel.react(state.id, state.line, it) } }
        is RemoteUiState.LockedReaction -> WearLockedReactionScreen(
            state.reaction,
            onLater = { viewModel.react(state.id, state.line, state.reaction, later = true) },
            onMessage = { viewModel.confirmReply(state.id, state.reaction.emoji) },
            onCancel = viewModel::goBack,
        )
        is RemoteUiState.ChatReply -> WearReplyScreen(
            chats[state.id]?.title.orEmpty(),
            choices.answers(LocalContext.current),
            onDictate = dictate,
            onWrite = write,
            onText = { viewModel.confirmReply(state.id, it) },
        )
        is RemoteUiState.ChatConfirm -> WearConfirmReplyScreen(
            state.text,
            onSend = { viewModel.sendReply(state.id, state.text) },
            onDictate = dictate,
            onWrite = write,
            onCancel = viewModel::goBack,
        )
        is RemoteUiState.ChatPicture -> WearChatPictureScreen(state.picture)
        is RemoteUiState.PhoneText -> {
            val actions = PageActions(
                onCommand = viewModel::onPage,
                onDictate = dictate,
                onWrite = write,
                onReopen = viewModel::reopenPage,
                onScreen = { onOpenScreen(if (state.found == null) MirrorView.CLAUDE else MirrorView.PHONE) },
                onHome = viewModel::goHome,
                onSession = viewModel::openSession,
                onList = viewModel::showAsList,
                onAllSessions = viewModel::showAllSessions,
                onReport = viewModel::reportPage,
                onClaude = { viewModel.send(RemoteCommand.OpenClaude(it, list = true)) },
            )
            val found = state.found
            when {
                found != null && !state.asList -> WearFoundTalkScreen(
                    state,
                    found,
                    actions,
                    onReply = viewModel::replyToFound,
                    onScreen = { viewModel.openPageScreen(MirrorView.PHONE) },
                )
                state.sessions.isNotEmpty() && state.problem == null -> WearSessionsScreen(state, actions)
                state.isTalk -> WearClaudeTalkScreen(state, actions)
                else -> WearPhoneTextScreen(state, actions)
            }
        }
        RemoteUiState.TicketList -> {
            val tickets by viewModel.tickets.collectAsState()
            WearTicketsScreen(
                tickets,
                onPick = viewModel::showTicket,
                onOpenApp = shortcuts.firstOrNull { it.kind == ShortcutKind.SNCF }?.let { { viewModel.openApp(it) } },
                onHome = viewModel::goHome,
            )
        }
        is RemoteUiState.TicketShown -> WearTicketCodeScreen(state.ticket)
        is RemoteUiState.Confirm -> ConfirmSearch(
            query = state.query,
            logoOf = { kind -> shortcuts.firstOrNull { it.kind == kind }?.let { icons[it.id] } },
            onSend = { viewModel.send(it) },
            onClaude = { viewModel.askClaude(state.query) }.takeIf { shortcuts.any { it.kind == ShortcutKind.CLAUDE } },
            onDictateAgain = dictate,
            onCancel = viewModel::goBack,
        )
        RemoteUiState.Sending -> Box(
            Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val sending = stringResource(R.string.remote_sending)
            CircularProgressIndicator(Modifier.semantics { contentDescription = sending })
        }
        is RemoteUiState.Result -> ResultMessage(
            state.message,
            onClose = viewModel::closeResult,
            action = when {
                state.phoneSearch != null ->
                    R.string.remote_search_on_phone to { viewModel.send(RemoteCommand.OpenYouTubeSearch(state.phoneSearch)) }
                state.message == RemoteMessage.DEBUGGING_OFF ->
                    R.string.remote_open_settings to { viewModel.send(RemoteCommand.OpenDebugging) }
                else -> null
            },
        )
    }
}

/** The controls while the app plays, and otherwise what can be started in it. */
@Composable
private fun AppPage(
    viewModel: WearRemoteViewModel,
    shortcut: RemoteShortcut?,
    media: MediaView,
    dictate: () -> Unit,
    onOpenScreen: (MirrorView) -> Unit,
) {
    val lyrics by viewModel.lyrics.collectAsState()
    val lyricsOn by viewModel.lyricsOn.collectAsState()
    val choices by viewModel.choices.collectAsState()
    val open = { if (shortcut != null) viewModel.openApp(shortcut) }
    when {
        media is MediaView.Playing -> AsDrawn {
            WearMediaScreen(
                view = media,
                kind = shortcut?.kind,
                lyrics = lyrics,
                lyricsOn = lyricsOn,
                choices = choices,
                actions = PlayerActions(
                    onAction = viewModel::onMediaAction,
                    onVolume = viewModel::onVolume,
                    onSeek = viewModel::onSeek,
                    onLyrics = viewModel::onLyrics,
                    onSearch = dictate,
                    onQueue = viewModel::openQueue,
                    onMoods = viewModel::openMoods,
                    // What YouTube proposes after this video; its home page is one tap further.
                    onSuggestions = { viewModel.openSuggestions(VideoPage.RELATED) },
                    onWatch = { onOpenScreen(MirrorView.VIDEO) },
                    onChapters = viewModel::openChapters,
                    onSkipAd = viewModel::onSkipAd,
                    onMore = viewModel::openVideoOptions,
                    onOpen = open,
                    onHome = viewModel::goHome,
                ),
            )
        }
        media is MediaView.Unavailable && shortcut != null -> WearIdleScreen(
            shortcut = shortcut,
            // Nothing playing is the reason for this page, not a problem to report.
            problem = media.message.takeIf { it != RemoteMessage.NO_MEDIA },
            last = media.last?.takeIf { it.shortcut == shortcut.id },
            onSearch = dictate,
            onMoods = viewModel::openMoods,
            onVideos = viewModel::openSuggestions,
            onResume = viewModel::onResume,
            onHome = viewModel::goHome,
            onOpen = open,
        )
        media is MediaView.Unavailable -> ResultMessage(media.message, onClose = viewModel::goBack)
        else -> Loading()
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val loading = stringResource(R.string.remote_loading)
        CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
    }
}

/** The names of the code that failed, to be photographed and sent. */
@Composable
private fun CrashNote(crash: String, onClose: () -> Unit) {
    WearRemoteTheme {
        RemoteList {
            item { ListTitle(stringResource(R.string.remote_crashed)) }
            item {
                Text(
                    crash,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.caption3,
                    textAlign = TextAlign.Center,
                )
            }
            item { CompactChip(onClick = onClose, label = { Text(stringResource(R.string.remote_ok)) }) }
        }
    }
}

/** Drawn by [RemoteTileService] too: what changes here has to change there. */
@Composable
private fun RemoteRing(
    ring: PlaceRing,
    news: RingNews,
    icons: Map<String, ImageBitmap>,
    onDictate: () -> Unit,
    onOpen: (RingPlace) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val page = min(maxWidth, maxHeight).value
        ring.around.forEachIndexed { index, place ->
            val (right, down) = PlaceRing.offsetOf(index, ring.around.size, page)
            RingButton(
                label = labelOf(place),
                logo = logoOf(place, icons),
                picture = pictureFor(place),
                modifier = Modifier.offset(x = right.dp, y = down.dp),
                halo = ring.haloOf(place, news)?.text,
                onClick = { onOpen(place) },
            )
        }

        SpeakingClock(onDictate)
    }
}

/** The places the ring has no room for. */
@Composable
private fun MoreMenu(
    ring: PlaceRing,
    news: RingNews,
    icons: Map<String, ImageBitmap>,
    onOpen: (RingPlace) -> Unit,
    onHome: () -> Unit,
) {
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_more_places)) }
        for (place in ring.more) {
            item {
                val logo = logoOf(place, icons)
                val picture = pictureFor(place)
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onOpen(place) },
                    label = { Text(labelOf(place), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = {
                        if (logo != null) {
                            Image(logo, contentDescription = null, modifier = Modifier.size(32.dp).clip(CircleShape))
                        } else if (picture != null) {
                            Icon(picture, contentDescription = null)
                        }
                    },
                    colors = if (ring.haloOf(place, news) == null) {
                        ChipDefaults.secondaryChipColors()
                    } else {
                        ChipDefaults.primaryChipColors()
                    },
                )
            }
        }
    }
}

@Composable
private fun labelOf(place: RingPlace): String = when (place) {
    is RingPlace.App -> place.shortcut.label
    RingPlace.Messages -> stringResource(R.string.remote_messages)
    RingPlace.Screen -> stringResource(R.string.remote_screen)
    RingPlace.Playing -> stringResource(R.string.remote_media)
    RingPlace.More -> stringResource(R.string.remote_more_places)
    RingPlace.Settings -> stringResource(R.string.remote_settings)
}

/** In its own colours, unlike [pictureFor]. */
@Composable
private fun logoOf(place: RingPlace, icons: Map<String, ImageBitmap>): Painter? = when (place) {
    is RingPlace.App -> icons[place.shortcut.id]?.let { BitmapPainter(it) }
    RingPlace.Messages -> painterResource(R.drawable.ic_remote_messages)
    RingPlace.Screen, RingPlace.Playing, RingPlace.More, RingPlace.Settings -> null
}

@Composable
private fun pictureFor(place: RingPlace): ImageVector? = when (place) {
    is RingPlace.App -> pictureFor(place.shortcut.kind)
    RingPlace.Messages -> null
    RingPlace.Screen -> WearIcons.PhoneAndroid
    RingPlace.Playing -> WearIcons.MusicNote
    RingPlace.More -> ImageVector.vectorResource(R.drawable.ic_remote_more)
    RingPlace.Settings -> Icons.Default.Settings
}

/** The time, which is also the button to speak: nothing shows it, so that the page stays plain. */
@Composable
private fun SpeakingClock(onDictate: () -> Unit) {
    Box(
        modifier = Modifier
            .size(CLOCK_SIZE)
            .clip(CircleShape)
            .clickable(
                onClickLabel = stringResource(R.string.remote_dictate),
                role = Role.Button,
                onClick = onDictate,
            ),
        contentAlignment = Alignment.Center,
    ) {
        PixelClock(CLOCK_DIGIT_HEIGHT)
    }
}

@Composable
private fun RingButton(
    label: String,
    logo: Painter?,
    picture: ImageVector?,
    modifier: Modifier,
    /** Drawn around the app that is playing, the one with a ticket for today, and messages to read. */
    halo: Color? = null,
    onClick: () -> Unit,
) {
    val outline = if (halo == null) Modifier else Modifier.border(3.dp, halo, CircleShape).padding(5.dp)
    Button(
        onClick = onClick,
        modifier = modifier.size(RING_BUTTON_SIZE).then(outline).semantics { contentDescription = label },
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        if (logo != null) {
            Image(logo, contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
        } else if (picture != null) {
            Icon(picture, contentDescription = null, modifier = Modifier.size(24.dp))
        } else {
            Text(monogram(label), Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.button)
        }
    }
}

/** Until the phone has sent the app's own icon. */
private fun pictureFor(kind: ShortcutKind): ImageVector? = when (kind) {
    ShortcutKind.YOUTUBE -> Icons.Default.PlayArrow
    ShortcutKind.WEB -> Icons.Default.Search
    ShortcutKind.DEEZER -> WearIcons.MusicNote
    ShortcutKind.CLAUDE, ShortcutKind.SNCF, ShortcutKind.APP -> null
}

@Composable
private fun ConfirmSearch(
    query: String,
    logoOf: (ShortcutKind) -> ImageBitmap?,
    onSend: (RemoteCommand) -> Unit,
    /** Null when Claude is not among the shortcuts. */
    onClaude: (() -> Unit)?,
    onDictateAgain: () -> Unit,
    onCancel: () -> Unit,
) {
    RemoteList {
        item { ListTitle(query) }
        item {
            SearchChip("YouTube", logoOf(ShortcutKind.YOUTUBE), Icons.Default.PlayArrow) {
                onSend(RemoteCommand.SearchYouTube(query))
            }
        }
        item {
            SearchChip(stringResource(R.string.remote_web), logoOf(ShortcutKind.WEB), Icons.Default.Search) {
                onSend(RemoteCommand.SearchWeb(query))
            }
        }
        item {
            SearchChip("Deezer", logoOf(ShortcutKind.DEEZER), WearIcons.MusicNote) {
                onSend(RemoteCommand.SearchDeezer(query))
            }
        }
        if (onClaude != null) {
            item { SearchChip("Claude", logoOf(ShortcutKind.CLAUDE), WearIcons.Mic, onClaude) }
        }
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

@Composable
private fun SearchChip(label: String, logo: ImageBitmap?, picture: ImageVector, onClick: () -> Unit) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(label) },
        icon = {
            if (logo != null) {
                Image(logo, contentDescription = null, modifier = Modifier.size(28.dp).clip(CircleShape))
            } else {
                Icon(picture, contentDescription = null)
            }
        },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

@Composable
private fun ResultMessage(message: RemoteMessage, onClose: () -> Unit, action: Pair<Int, () -> Unit>? = null) {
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
            if (action != null) {
                CompactChip(onClick = action.second, label = { Text(stringResource(action.first)) })
            }
            CompactChip(
                onClick = onClose,
                label = { Text(stringResource(R.string.remote_ok)) },
                colors = if (action == null) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

private val RING_BUTTON_SIZE = PlaceRing.BUTTON.dp
private val CLOCK_SIZE = 86.dp
private val CLOCK_DIGIT_HEIGHT = 32.dp
private const val RESULT_DISPLAY_MS = 2_000L

/** The page of Wear OS to write a text, which Google documents only through a library of its own. */
private const val ACTION_WRITE = "android.support.wearable.input.action.REMOTE_INPUT"
private const val EXTRA_FIELDS = "android.support.wearable.input.extra.REMOTE_INPUTS"
private const val KEY_TYPED = "typed"
