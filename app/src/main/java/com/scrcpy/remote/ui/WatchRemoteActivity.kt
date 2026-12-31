package com.scrcpy.remote.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.scrcpy.remote.R
import com.scrcpy.remote.companion.BeeperSource
import com.scrcpy.remote.companion.ChatScreen
import com.scrcpy.remote.companion.DebugLink
import com.scrcpy.remote.companion.InstalledApp
import com.scrcpy.remote.companion.MediaRemote
import com.scrcpy.remote.companion.MessageAccessService
import com.scrcpy.remote.companion.MessageBook
import com.scrcpy.remote.companion.PhonePage
import com.scrcpy.remote.companion.RelayLink
import com.scrcpy.remote.companion.RemoteMediaAccessService
import com.scrcpy.remote.companion.RemoteShortcutStore
import com.scrcpy.remote.companion.YouTubeAccessService
import com.scrcpy.remote.companion.YouTubeScreen
import com.scrcpy.remote.scrcpy.Relay
import com.scrcpy.remote.watch.StoredShortcut
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Permissions and shortcuts of the voice remote on the watch. */
class WatchRemoteActivity : ComponentActivity() {
    private var canOpenApps by mutableStateOf(false)
    private var canNotify by mutableStateOf(false)
    private var canControlMedia by mutableStateOf(false)
    private var canReadYouTube by mutableStateOf(false)
    private var canSwitchDebugging by mutableStateOf(false)
    private var youTubeFailure by mutableStateOf<String?>(null)
    private var canReadMessages by mutableStateOf(false)
    private var hasBeeper by mutableStateOf(false)
    private var canUseBeeper by mutableStateOf(false)
    private var reactionFailure by mutableStateOf<String?>(null)
    private var pageReport by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScrcpyRemoteTheme {
                WatchRemoteScreen(
                    canOpenApps = canOpenApps,
                    canNotify = canNotify,
                    canControlMedia = canControlMedia,
                    canReadYouTube = canReadYouTube,
                    canSwitchDebugging = canSwitchDebugging,
                    youTubeFailure = youTubeFailure,
                    canReadMessages = canReadMessages,
                    hasBeeper = hasBeeper,
                    canUseBeeper = canUseBeeper,
                    reactionFailure = reactionFailure,
                    pageReport = pageReport,
                    onPermissionsChanged = ::readPermissions,
                    onBack = ::finish,
                )
            }
        }
    }

    // They are changed in the system settings, so they are read again on every return.
    override fun onResume() {
        super.onResume()
        readPermissions()
    }

    private fun readPermissions() {
        canOpenApps = Settings.canDrawOverlays(this)
        canNotify = NotificationManagerCompat.from(this).areNotificationsEnabled()
        canControlMedia = MediaRemote.hasAccess(this)
        RemoteMediaAccessService.keepGoing(this)
        canReadYouTube = YouTubeAccessService.isAllowed(this)
        canSwitchDebugging = DebugLink.canSwitch(this)
        youTubeFailure = YouTubeScreen.lastFailure
        canReadMessages = MessageAccessService.isAllowed(this)
        hasBeeper = BeeperSource.isInstalled(this)
        canUseBeeper = BeeperSource.canRead(this) && BeeperSource.canSend(this)
        MessageAccessService.keepGoing(this)
        reactionFailure = ChatScreen.lastFailure
        pageReport = PhonePage.lastReport
    }
}

/** Entry on the main screen. */
@Composable
internal fun WatchRemoteCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Card(
        onClick = { context.startActivity(Intent(context, WatchRemoteActivity::class.java)) },
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.watch_remote_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.watch_remote_card_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchRemoteScreen(
    canOpenApps: Boolean,
    canNotify: Boolean,
    canControlMedia: Boolean,
    canReadYouTube: Boolean,
    canSwitchDebugging: Boolean,
    youTubeFailure: String?,
    canReadMessages: Boolean,
    hasBeeper: Boolean,
    canUseBeeper: Boolean,
    reactionFailure: String?,
    pageReport: String?,
    onPermissionsChanged: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { RemoteShortcutStore(context) }
    var shortcuts by remember(store) { mutableStateOf(store.load()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var messageApps by remember(store) { mutableStateOf(store.messageApps) }
    var pickingMessages by rememberSaveable { mutableStateOf(false) }
    val notificationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // Android stops asking after two refusals; its settings page is then the only way.
        if (!granted) context.openSettings(notificationSettings(context))
        onPermissionsChanged()
    }
    val beeperRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { answers ->
        if (answers.values.any { !it }) context.openSettings(appSettings(context))
        onPermissionsChanged()
    }

    fun update(changed: List<StoredShortcut>) {
        store.save(changed)
        shortcuts = changed
    }

    fun updateMessageApps(changed: Set<String>) {
        store.messageApps = changed
        MessageBook.keepOnly(context, changed)
        messageApps = changed
        YouTubeAccessService.current?.follow(store.readApps)
        MessageAccessService.current?.readAll()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.watch_remote_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.watch_remote_back),
                        )
                    }
                },
            )
        },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SectionTitle(stringResource(R.string.watch_remote_permissions)) }
            item {
                PermissionCard(
                    title = stringResource(R.string.watch_remote_overlay_title),
                    text = stringResource(R.string.watch_remote_overlay_text),
                    granted = canOpenApps,
                    onAllow = { context.openSettings(overlaySettings(context)) },
                )
            }
            item {
                PermissionCard(
                    title = stringResource(R.string.watch_remote_media_title),
                    text = stringResource(R.string.watch_remote_media_text),
                    granted = canControlMedia,
                    onAllow = { context.openSettings(listenerSettings(context, RemoteMediaAccessService::class.java)) },
                )
            }
            item {
                PermissionCard(
                    title = stringResource(R.string.watch_remote_notifications_title),
                    text = stringResource(R.string.watch_remote_notifications_text),
                    granted = canNotify,
                    onAllow = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            context.openSettings(notificationSettings(context))
                        }
                    },
                )
            }
            item { SectionTitle(stringResource(R.string.watch_remote_link_section)) }
            item { DebuggingCard(store, granted = canSwitchDebugging) }
            item { RelayCard(store) }
            item { SectionTitle(stringResource(R.string.ticket_section)) }
            item { TicketsCard() }
            item { SectionTitle(stringResource(R.string.watch_remote_messages)) }
            item {
                PermissionCard(
                    title = stringResource(R.string.watch_remote_messages_title),
                    text = stringResource(R.string.watch_remote_messages_text),
                    granted = canReadMessages,
                    onAllow = { context.openSettings(listenerSettings(context, MessageAccessService::class.java)) },
                )
            }
            if (hasBeeper) {
                item {
                    PermissionCard(
                        title = stringResource(R.string.watch_remote_beeper_title),
                        text = stringResource(R.string.watch_remote_beeper_text),
                        granted = canUseBeeper,
                        onAllow = { beeperRequest.launch(BeeperSource.permissions) },
                    )
                }
            }
            items(messageApps.sorted(), key = { "messages $it" }) { packageName ->
                ShortcutRow(
                    label = remember(packageName) { MessageBook.appName(context, packageName) },
                    onRemove = { updateMessageApps(messageApps - packageName) },
                )
            }
            item {
                Button(onClick = { pickingMessages = true }) { Text(stringResource(R.string.watch_remote_add)) }
            }
            if (messageApps.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.watch_remote_messages_twice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (reactionFailure != null) {
                item { FailureCard(R.string.watch_remote_reaction_title, R.string.watch_remote_reaction_text, reactionFailure) }
            }
            if (pageReport != null) {
                item { FailureCard(R.string.watch_remote_page_title, R.string.watch_remote_page_text, pageReport) }
            }
            item { SectionTitle(stringResource(R.string.watch_remote_screen_section)) }
            item {
                PermissionCard(
                    title = stringResource(R.string.watch_remote_screen_title),
                    text = stringResource(R.string.watch_remote_screen_text),
                    granted = canReadYouTube,
                    onAllow = { context.openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                )
            }
            if (youTubeFailure != null) {
                item { FailureCard(R.string.watch_remote_failure_title, R.string.watch_remote_failure_text, youTubeFailure) }
            }
            item { YouTubeKeyCard(store) }
            item { SectionTitle(stringResource(R.string.watch_remote_shortcuts)) }
            item {
                Text(
                    stringResource(R.string.watch_remote_shortcuts_text, WatchRemoteProtocol.MAX_SHORTCUTS),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(shortcuts, key = { _, shortcut -> shortcut.id }) { index, shortcut ->
                ShortcutRow(
                    label = shortcut.label,
                    canMoveUp = index > 0,
                    canMoveDown = index < shortcuts.lastIndex,
                    onMove = { offset -> update(StoredShortcuts.move(shortcuts, shortcut.id, offset)) },
                    onRemove = { update(shortcuts.filter { it.id != shortcut.id }) },
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { picking = true },
                        enabled = shortcuts.size < WatchRemoteProtocol.MAX_SHORTCUTS,
                    ) { Text(stringResource(R.string.watch_remote_add)) }
                    OutlinedButton(
                        onClick = {
                            store.reset()
                            shortcuts = store.load()
                        },
                    ) { Text(stringResource(R.string.watch_remote_reset)) }
                }
            }
        }
    }

    if (picking) {
        AppPicker(
            store = store,
            showWeb = shortcuts.none { it.packageName == null },
            hidden = shortcuts.mapNotNull { it.packageName }.toSet(),
            onDismiss = { picking = false },
            onPick = { shortcut ->
                picking = false
                update(StoredShortcuts.add(shortcuts, shortcut))
            },
        )
    }
    if (pickingMessages) {
        AppPicker(
            store = store,
            showWeb = false,
            hidden = messageApps,
            onDismiss = { pickingMessages = false },
            onPick = { app ->
                pickingMessages = false
                updateMessageApps(messageApps + listOfNotNull(app.packageName))
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun PermissionCard(title: String, text: String, granted: Boolean, onAllow: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (granted) {
                Text(
                    stringResource(R.string.watch_remote_allowed),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Button(onClick = onAllow) { Text(stringResource(R.string.watch_remote_allow)) }
            }
        }
    }
}

/** Turned on here, then finished by the watch the next time it shows the phone's screen. */
@Composable
private fun DebuggingCard(store: RemoteShortcutStore, granted: Boolean) {
    var on by remember(store) { mutableStateOf(store.switchesDebugging) }
    fun change(value: Boolean) {
        store.switchesDebugging = value
        on = value
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.watch_remote_link_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.watch_remote_link_text), style = MaterialTheme.typography.bodyMedium)
            if (on) {
                Text(
                    stringResource(if (granted) R.string.watch_remote_link_on else R.string.watch_remote_link_waiting),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedButton(onClick = { change(false) }) { Text(stringResource(R.string.watch_remote_link_stop)) }
            } else {
                Button(onClick = { change(true) }) { Text(stringResource(R.string.watch_remote_allow)) }
            }
        }
    }
}

/** Also turned on here and finished by the watch, over Wi-Fi, after each restart of the phone. */
@Composable
private fun RelayCard(store: RemoteShortcutStore) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var on by remember(store) { mutableStateOf(store.relaySecret != null) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        running = false
        while (on) {
            running = withContext(Dispatchers.IO) { RelayLink.isRunning(context) }
            delay(RELAY_CHECK_MS)
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.watch_remote_relay_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.watch_remote_relay_text), style = MaterialTheme.typography.bodyMedium)
            if (on) {
                Text(
                    stringResource(if (running) R.string.watch_remote_relay_on else R.string.watch_remote_relay_waiting),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedButton(
                    onClick = {
                        on = false
                        scope.launch(Dispatchers.IO) { RelayLink.turnOff(context) }
                    },
                ) { Text(stringResource(R.string.watch_remote_link_stop)) }
            } else {
                Button(
                    onClick = {
                        store.relaySecret = Relay.newSecret()
                        on = true
                    },
                ) { Text(stringResource(R.string.watch_remote_allow)) }
            }
        }
    }
}

private const val RELAY_CHECK_MS = 3_000L

@Composable
private fun TicketsCard() {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ticket_card_text), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { context.startActivity(Intent(context, TicketActivity::class.java)) }) {
                Text(stringResource(R.string.ticket_open))
            }
        }
    }
}

/** YouTube and Messenger change without notice: their new shape is then needed to follow them. */
@Composable
private fun FailureCard(@StringRes title: Int, @StringRes text: Int, outline: String) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("", outline))
                },
            ) { Text(stringResource(R.string.watch_remote_failure_copy)) }
        }
    }
}

/** The saved key is never shown again, only replaced or removed. */
@Composable
private fun YouTubeKeyCard(store: RemoteShortcutStore) {
    val context = LocalContext.current
    var saved by remember(store) { mutableStateOf(store.youTubeKey != null) }
    var typed by remember { mutableStateOf("") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.watch_remote_youtube_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.watch_remote_youtube_text), style = MaterialTheme.typography.bodyMedium)
            if (saved) {
                Text(
                    stringResource(
                        if (store.youTubeKeyRefused) {
                            R.string.watch_remote_youtube_refused
                        } else {
                            R.string.watch_remote_youtube_saved
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (store.youTubeKeyRefused) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                OutlinedButton(
                    onClick = {
                        store.youTubeKey = null
                        saved = false
                    },
                ) { Text(stringResource(R.string.watch_remote_youtube_remove)) }
            } else {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.watch_remote_youtube_key)) },
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            store.youTubeKey = typed
                            typed = ""
                            saved = true
                        },
                        enabled = RemoteShortcutStore.isYouTubeKey(typed),
                    ) { Text(stringResource(R.string.watch_remote_youtube_save)) }
                    TextButton(onClick = { context.openSettings(youTubeKeyPage()) }) {
                        Text(stringResource(R.string.watch_remote_youtube_create))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutRow(
    label: String,
    onRemove: () -> Unit,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    /** Null for a list whose order does not matter. */
    onMove: ((Int) -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onMove != null) {
            IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.watch_remote_move_up, label))
            }
            IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.watch_remote_move_down, label))
            }
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, stringResource(R.string.watch_remote_remove, label))
        }
    }
}

@Composable
private fun AppPicker(
    store: RemoteShortcutStore,
    showWeb: Boolean,
    hidden: Set<String>,
    onDismiss: () -> Unit,
    onPick: (StoredShortcut) -> Unit,
) {
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    LaunchedEffect(store) { apps = withContext(Dispatchers.IO) { store.installedApps() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.watch_remote_add)) },
        text = {
            val loaded = apps
            if (loaded == null) {
                CircularProgressIndicator()
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (showWeb) {
                        item(key = "web") {
                            val web = StoredShortcuts.defaults.first { it.packageName == null }
                            PickerRow(web.label) { onPick(web) }
                        }
                    }
                    items(loaded.filter { it.packageName !in hidden }, key = { it.packageName }) { app ->
                        PickerRow(app.label) {
                            onPick(StoredShortcuts.forApp(app.packageName, app.label, ::newShortcutId))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.watch_remote_cancel)) }
        },
    )
}

@Composable
private fun PickerRow(label: String, onClick: () -> Unit) {
    Text(
        label,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun newShortcutId(): String = "app_" + UUID.randomUUID().toString().replace("-", "").take(16)

private fun youTubeKeyPage() =
    Intent(Intent.ACTION_VIEW, Uri.parse("https://console.cloud.google.com/apis/library/youtube.googleapis.com"))

private fun overlaySettings(context: Context) =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))

private fun notificationSettings(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

/** Where Android keeps the permissions it no longer asks for. */
private fun appSettings(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

private fun listenerSettings(context: Context, listener: Class<out NotificationListenerService>): Intent {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    return Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        ComponentName(context, listener).flattenToString(),
    )
}

private fun Context.openSettings(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }
}
