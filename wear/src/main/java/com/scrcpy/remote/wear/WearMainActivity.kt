package com.scrcpy.remote.wear

import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.InlineSlider
import androidx.wear.compose.material.InlineSliderDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.scrcpy.remote.adb.AdbServiceKind
import com.scrcpy.remote.adb.LanAdbService
import com.scrcpy.remote.data.SavedDevice
import com.scrcpy.remote.watch.Chats
import com.scrcpy.remote.watch.RemoteStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface WearScreen {
    /** The voice remote, where the app opens. */
    data object Remote : WearScreen

    /** The mirroring home screen, one step behind [Remote]. */
    data object Home : WearScreen
    data object AddDevice : WearScreen
    data class PairDevice(val initialHost: String = "", val initialPort: String = "") : WearScreen
    data object QrPair : WearScreen
    data object StreamSettings : WearScreen
    data class DeviceCheck(val request: WearConnectRequest) : WearScreen
}

class WearMainActivity : ComponentActivity() {
    private val viewModel: WearMainViewModel by viewModels()
    private val remoteViewModel: WearRemoteViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        LastCrash.watch(this)
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        // Reopened from the recent apps, the activity gets its old intent, already dealt with.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromRecents) handleRemote(intent)

        setContent {
            MaterialTheme {
                var screen by remember { mutableStateOf<WearScreen>(WearScreen.Remote) }
                LaunchedEffect(pendingScreen) {
                    screen = pendingScreen ?: return@LaunchedEffect
                    pendingScreen = null
                }
                LaunchedEffect(pendingDeepLink) {
                    val req = pendingDeepLink ?: return@LaunchedEffect
                    pendingDeepLink = null
                    viewModel.startProbe(req)
                    screen = WearScreen.DeviceCheck(req)
                }
                BackHandler(enabled = screen != WearScreen.Remote) {
                    when (screen) {
                        is WearScreen.DeviceCheck -> viewModel.clearProbe()
                        is WearScreen.PairDevice, WearScreen.QrPair -> viewModel.resetPairingState()
                        else -> Unit
                    }
                    screen = if (screen == WearScreen.Home) WearScreen.Remote else WearScreen.Home
                }
                val savedDevices by viewModel.savedDevices.collectAsState()
                val discovered by viewModel.discoveredServices.collectAsState()
                val pairedPhone by viewModel.pairedPhone.collectAsState()
                val streamConfig by viewModel.streamConfig.collectAsState()
                val pairingState by viewModel.pairingState.collectAsState()
                val probeState by viewModel.probeState.collectAsState()

                fun beginProbe(req: WearConnectRequest) {
                    viewModel.startProbe(req)
                    screen = WearScreen.DeviceCheck(req)
                }

                LaunchedEffect(Unit) {
                    if (intent?.getBooleanExtra(EXTRA_AUTO_CONNECT_LAST, false) == true) {
                        intent.removeExtra(EXTRA_AUTO_CONNECT_LAST)
                        viewModel.loadLastDevice()?.let { last ->
                            launchMirror(
                                host = last.host,
                                port = last.port,
                                deviceId = last.deviceId,
                                deviceName = last.deviceName,
                                streamConfig = streamConfig,
                                directCompanion = last.directCompanion,
                                wearNodeId = last.wearNodeId,
                            )
                        }
                    }
                }

                when (val current = screen) {
                    WearScreen.Remote -> {
                        WearRemoteScreen(
                            viewModel = remoteViewModel,
                            dictateNow = pendingDictation,
                            onDictationStarted = { pendingDictation = false },
                            onOpenScreen = ::openPhoneScreen,
                            streamConfig = streamConfig,
                            onStreamConfig = viewModel::updateStreamConfig,
                        )
                        if (lookingForPhone) {
                            BackHandler { openingScreen?.cancel() }
                            Box(
                                Modifier.fillMaxSize().background(Color.Black),
                                contentAlignment = Alignment.Center,
                            ) {
                                val loading = stringResource(R.string.remote_loading)
                                CircularProgressIndicator(Modifier.semantics { contentDescription = loading })
                            }
                        }
                    }

                    WearScreen.Home -> WearHomeScreen(
                        pairedPhone = pairedPhone,
                        savedDevices = savedDevices,
                        discovered = discovered,
                        streamConfig = streamConfig,
                        onConnectPairedPhone = { phone ->
                            beginProbe(
                                WearConnectRequest(
                                    host = "wear-datalayer",
                                    port = 0,
                                    deviceId = null,
                                    deviceName = phone.displayName,
                                    directCompanion = true,
                                    wearNodeId = phone.id,
                                ),
                            )
                        },
                        onConnectSaved = { device ->
                            beginProbe(
                                WearConnectRequest(
                                    host = device.host,
                                    port = device.port,
                                    deviceId = device.id,
                                    deviceName = device.name,
                                    directCompanion = false,
                                ),
                            )
                        },
                        onDeleteSaved = { device -> viewModel.deleteDevice(device.id) },
                        onConnectDiscovered = { service ->
                            if (service.kind == AdbServiceKind.COMPANION) {
                                beginProbe(
                                    WearConnectRequest(
                                        host = service.host,
                                        port = service.port,
                                        deviceId = null,
                                        deviceName = service.serviceName,
                                        directCompanion = true,
                                    ),
                                )
                            } else {
                                val saved = viewModel.saveOrFindDevice(service.serviceName, service.host, service.port)
                                beginProbe(
                                    WearConnectRequest(
                                        host = saved.host,
                                        port = saved.port,
                                        deviceId = saved.id,
                                        deviceName = saved.name,
                                        directCompanion = false,
                                    ),
                                )
                            }
                        },
                        onPairDiscovered = { service ->
                            viewModel.resetPairingState()
                            screen = WearScreen.PairDevice(service.host, service.port.toString())
                        },
                        onOpenAdd = { screen = WearScreen.AddDevice },
                        onOpenPair = {
                            viewModel.resetPairingState()
                            screen = WearScreen.PairDevice()
                        },
                        onOpenQrPair = {
                            viewModel.resetPairingState()
                            screen = WearScreen.QrPair
                        },
                        onOpenStreamSettings = { screen = WearScreen.StreamSettings },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                    )

                    WearScreen.AddDevice -> WearAddDeviceScreen(
                        onConnect = { name, host, port ->
                            val saved = viewModel.saveOrFindDevice(name, host, port)
                            beginProbe(
                                WearConnectRequest(
                                    host = saved.host,
                                    port = saved.port,
                                    deviceId = saved.id,
                                    deviceName = saved.name,
                                    directCompanion = false,
                                ),
                            )
                        },
                        onBack = { screen = WearScreen.Home },
                    )

                    is WearScreen.PairDevice -> WearPairDeviceScreen(
                        initialHost = current.initialHost,
                        initialPort = current.initialPort,
                        pairingState = pairingState,
                        onPair = { host, port, code -> viewModel.pairDevice(host, port, code) },
                        onBack = {
                            viewModel.resetPairingState()
                            screen = WearScreen.Home
                        },
                    )

                    WearScreen.QrPair -> WearQrPairingScreen(
                        pairingState = pairingState,
                        onStartQrPairing = { viewModel.pairWithQr(it) },
                        onBack = {
                            viewModel.resetPairingState()
                            screen = WearScreen.Home
                        },
                    )

                    WearScreen.StreamSettings -> WearStreamSettingsScreen(
                        config = streamConfig,
                        onCycleResolution = { viewModel.cycleResolution() },
                        onSetResolution = { viewModel.setResolution(it) },
                        onCycleBitrate = { viewModel.cycleBitrate() },
                        onSetBitrateKbps = { viewModel.setBitrateKbps(it) },
                        onCycleFps = { viewModel.cycleFps() },
                        onSetFps = { viewModel.setFps(it) },
                        onCycleCodec = { viewModel.cycleCodec() },
                        onSetCodec = { viewModel.setCodec(it) },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                        onApplyBluetoothPreset = { viewModel.applyBluetoothPreset() },
                        onToggleLowBandwidthMode = { viewModel.toggleLowBandwidthMode() },
                        onResetDefaults = { viewModel.resetStreamConfig() },
                        onBack = { screen = WearScreen.Home },
                        viewModel = viewModel,
                    )

                    is WearScreen.DeviceCheck -> WearDeviceCheckScreen(
                        request = current.request,
                        probeState = probeState,
                        config = streamConfig,
                        onRetry = { viewModel.startProbe(current.request) },
                        onCycleResolution = { viewModel.cycleResolution() },
                        onSetResolution = { viewModel.setResolution(it) },
                        onCycleBitrate = { viewModel.cycleBitrate() },
                        onSetBitrateKbps = { viewModel.setBitrateKbps(it) },
                        onCycleFps = { viewModel.cycleFps() },
                        onSetFps = { viewModel.setFps(it) },
                        onCycleCodec = { viewModel.cycleCodec() },
                        onSetCodec = { viewModel.setCodec(it) },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                        onApplyBluetoothPreset = { viewModel.applyBluetoothPreset(it) },
                        onToggleLowBandwidthMode = { viewModel.toggleLowBandwidthMode() },
                        onResetDefaults = { viewModel.resetStreamConfig() },
                        viewModel = viewModel,
                        onConfirmConnect = { result ->
                            viewModel.clearProbe()
                            screen = WearScreen.Home
                            launchMirror(
                                host = current.request.host,
                                port = current.request.port,
                                deviceId = current.request.deviceId,
                                deviceName = result.deviceName,
                                streamConfig = streamConfig,
                                directCompanion = current.request.directCompanion,
                                wearNodeId = current.request.wearNodeId,
                                phoneWidth = result.phoneWidth,
                                phoneHeight = result.phoneHeight,
                            )
                        },
                        onBack = {
                            viewModel.clearProbe()
                            screen = WearScreen.Home
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        handleRemote(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.startDiscovery()
        remoteViewModel.onVisible()
    }

    override fun onStop() {
        viewModel.stopDiscovery()
        remoteViewModel.onHidden()
        super.onStop()
    }

    private var pendingDeepLink by mutableStateOf<WearConnectRequest?>(null)
    private var pendingDictation by mutableStateOf(false)
    private var openingScreen: Job? = null
    private var lookingForPhone by mutableStateOf(false)
    private var pendingScreen by mutableStateOf<WearScreen?>(null)

    /** Shows the phone, wherever its Wi-Fi has put it since the last time. */
    private fun openPhoneScreen(view: MirrorView) {
        val last = viewModel.loadLastDevice()
        if (last == null) {
            // It is open on the phone all the same.
            if (view == MirrorView.CLAUDE) return
            // The phone has to be paired and chosen once.
            pendingScreen = WearScreen.Home
            return
        }
        if (openingScreen?.isActive == true) return
        lookingForPhone = true
        openingScreen = lifecycleScope.launch {
            try {
                val overDebugging = last.wearNodeId == null && !last.directCompanion
                val relay = if (overDebugging) remoteViewModel.findRelay() else null
                val phone = if (relay != null) WearDataLayerTransport.findPairedPhone(this@WearMainActivity) else null
                val isRelayed = phone != null && relay?.running == true
                val mode = viewModel.streamConfig.value.transportMode
                // Debugging only works over a Wi-Fi that is not the phone's own.
                val skipsDebugging = isRelayed && (mode == WearTransportMode.BT_ONLY || mode == WearTransportMode.HOTSPOT)
                val found =
                    if (overDebugging && !skipsDebugging) remoteViewModel.findPhone(quickly = isRelayed) else null
                val stopped = found?.status == RemoteStatus.DEBUGGING_OFF || found?.status == RemoteStatus.NO_WIFI
                if (phone != null && isRelayed && found?.link?.port == null) {
                    launchMirror(
                        host = WearMirrorDefaults.DATA_LAYER_HOST,
                        port = 0,
                        deviceId = last.deviceId,
                        deviceName = last.deviceName,
                        streamConfig = viewModel.streamConfig.value,
                        directCompanion = false,
                        wearNodeId = phone.id,
                        view = view,
                        crop = remoteViewModel.cropFor(view),
                        // The way over Wi-Fi is still the first one to try the next time.
                        remember = false,
                    )
                    return@launch
                }
                // A fixed port does not depend on wireless debugging.
                if (found != null && stopped && last.port != WearMirrorDefaults.DEFAULT_ADB_PORT) {
                    remoteViewModel.onNoScreen(found.status)
                    return@launch
                }
                val crop = remoteViewModel.cropFor(view)
                launchMirror(
                    host = found?.link?.host ?: last.host,
                    port = found?.link?.port ?: last.port,
                    deviceId = last.deviceId,
                    deviceName = last.deviceName,
                    streamConfig = viewModel.streamConfig.value,
                    directCompanion = last.directCompanion,
                    wearNodeId = last.wearNodeId,
                    view = view,
                    crop = crop,
                    allowsSwitch = found?.link?.wantsSwitch == true,
                    relaySecret = relay?.takeIf { !it.running }?.secret,
                    relayNodeId = phone?.id,
                )
            } finally {
                lookingForPhone = false
            }
        }
    }

    /** What was tapped on a tile, a complication or a notification. */
    private fun handleRemote(intent: Intent) {
        val shortcut = intent.getStringExtra(EXTRA_SHORTCUT)
        val dictate = intent.getBooleanExtra(EXTRA_DICTATE, false)
        val media = intent.getBooleanExtra(EXTRA_MEDIA, false)
        val tickets = intent.getBooleanExtra(EXTRA_TICKETS, false)
        val chat = intent.getStringExtra(EXTRA_CHAT)?.takeIf(Chats::isValidId)
        val messages = intent.component?.className == MESSAGES_ALIAS || intent.getBooleanExtra(EXTRA_MESSAGES, false)
        val screen = intent.getBooleanExtra(EXTRA_SCREEN, false)
        val more = intent.getBooleanExtra(EXTRA_MORE, false)
        // A tap on the tile starts afresh, whatever page the app was left on.
        val afresh = listOf(dictate, media, tickets, messages, screen, more, chat != null, shortcut != null)
        if (afresh.any { it }) remoteViewModel.goHome()
        when {
            intent.getBooleanExtra(EXTRA_VIDEO_PICKED, false) -> remoteViewModel.onVideoPicked()
            dictate -> pendingDictation = true
            media -> remoteViewModel.openMedia()
            tickets -> remoteViewModel.openTickets()
            chat != null ->
                remoteViewModel.openChat(chat, intent.getStringExtra(EXTRA_REACT), intent.getStringExtra(EXTRA_CHAT_TEXT))
            messages -> remoteViewModel.openChats()
            screen -> remoteViewModel.openScreen()
            more -> remoteViewModel.openMore()
            shortcut != null -> remoteViewModel.openShortcut(shortcut)
            intent.getBooleanExtra(EXTRA_OPEN_MIRRORING, false) -> {
                pendingScreen = WearScreen.Home
                return
            }
            else -> return
        }
        pendingScreen = WearScreen.Remote
    }

    private fun handleIntent(intent: Intent?) {
        val target = ScrcpyDeepLinks.parse(intent?.data?.toString()) ?: return
        pendingDeepLink = WearConnectRequest(
            host = target.host,
            port = target.port,
            deviceId = null,
            deviceName = target.host,
            directCompanion = target.direct,
        )
    }

    private fun launchMirror(
        host: String,
        port: Int,
        deviceId: String?,
        deviceName: String,
        streamConfig: WearStreamConfig,
        directCompanion: Boolean,
        wearNodeId: String? = null,
        phoneWidth: Int = 0,
        phoneHeight: Int = 0,
        view: MirrorView = MirrorView.PHONE,
        crop: String? = null,
        allowsSwitch: Boolean = false,
        relaySecret: String? = null,
        relayNodeId: String? = null,
        remember: Boolean = true,
    ) {
        if (remember) viewModel.saveLastDevice(host, port, deviceId, deviceName, directCompanion, wearNodeId)
        startActivity(
            WearMirrorActivity.createIntent(
                context = this,
                host = host,
                port = port,
                deviceId = deviceId,
                deviceName = deviceName,
                streamConfig = streamConfig,
                directCompanion = directCompanion,
                wearNodeId = wearNodeId,
                phoneWidth = phoneWidth,
                phoneHeight = phoneHeight,
                view = view,
                crop = crop,
                allowsSwitch = allowsSwitch,
                relaySecret = relaySecret,
                relayNodeId = relayNodeId,
            ),
        )
    }

    companion object {
        const val EXTRA_AUTO_CONNECT_LAST = "auto_connect_last"
        const val EXTRA_DICTATE = "dictate"
        const val EXTRA_MEDIA = "media"
        const val EXTRA_TICKETS = "tickets"
        const val EXTRA_MESSAGES = "messages"

        /** The phone's screen, then the second menu. */
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_MORE = "more"

        /** The id of a conversation, then of the message to react to in it, or an answer to send again. */
        const val EXTRA_CHAT = "chat"
        const val EXTRA_REACT = "react"
        const val EXTRA_CHAT_TEXT = "chat_text"
        private const val MESSAGES_ALIAS = "com.scrcpy.remote.wear.MessagesActivity"

        /** The id of a voice remote shortcut to open on the phone. */
        const val EXTRA_SHORTCUT = "shortcut"

        /** From [WearMirrorActivity], when a video was started in the YouTube it showed. */
        const val EXTRA_VIDEO_PICKED = "video_picked"
        const val EXTRA_OPEN_MIRRORING = "open_mirroring"
    }
}

