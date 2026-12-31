package com.scrcpy.remote.wear

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.scrcpy.VideoCodec
import com.scrcpy.remote.session.LatencyStats
import com.scrcpy.remote.session.MirrorUiState
import com.scrcpy.remote.session.MirrorViewModel
import com.scrcpy.remote.session.VideoFrameStats
import com.scrcpy.remote.ui.ScrcpyMirrorView
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.delay

class WearMirrorActivity : ComponentActivity() {
    private val viewModel: MirrorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }
        val port = intent.getIntExtra(EXTRA_PORT, WearMirrorDefaults.DEFAULT_ADB_PORT)
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        val directCompanion = intent.getBooleanExtra(EXTRA_DIRECT_COMPANION, false)
        val wearNodeId = intent.getStringExtra(EXTRA_WEAR_NODE_ID)?.takeIf { it.isNotBlank() }
        val phoneWidth = intent.getIntExtra(EXTRA_PHONE_WIDTH, 0)
        val phoneHeight = intent.getIntExtra(EXTRA_PHONE_HEIGHT, 0)
        val view = MirrorView.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_VIEW) } ?: MirrorView.PHONE
        val suggestions = view == MirrorView.SUGGESTIONS
        val crop = intent.getStringExtra(EXTRA_CROP)
        val allowsSwitch = intent.getBooleanExtra(EXTRA_ALLOWS_SWITCH, false)
        val relaySecret = intent.getStringExtra(EXTRA_RELAY_SECRET)
        val relayNodeId = intent.getStringExtra(EXTRA_RELAY_NODE_ID)
        val savedConfig = intent.getStringExtra(EXTRA_STREAM_CONFIG_JSON)
            ?.let(::parseWearStreamConfig)
            ?: WearStreamConfig()
        fun forView(config: WearStreamConfig) = when (view) {
            MirrorView.PHONE -> config
            MirrorView.CLAUDE -> WearMirrorDefaults.forReading(config)
            MirrorView.SUGGESTIONS, MirrorView.VIDEO -> WearMirrorDefaults.framed(config)
        }
        val bluetoothConfig = forView(WearMirrorDefaults.overBluetooth(savedConfig))
        val mode = savedConfig.transportMode
        val onlyBluetooth = wearNodeId != null && mode == WearTransportMode.BT_ONLY
        val streamConfig = if (onlyBluetooth) bluetoothConfig else forView(savedConfig)
        val reading = view == MirrorView.CLAUDE

        if (host == null && wearNodeId == null) {
            finish()
            return
        }

        val settings = WearMirrorDefaults.toMirrorSettings(streamConfig)
        fun planFor(config: WearStreamConfig) = StreamPlan(
            WearMirrorDefaults.toScrcpyOptions(config, phoneWidth, phoneHeight)
                .let { if (crop == null) it else it.copy(crop = crop) },
            config.displayMode.physicalResize,
        )
        val wmSize = streamConfig.displayMode.physicalResize
        /** Null until the phone has answered, and for the ways that do not change. */
        var route by mutableStateOf<ScreenRoute?>(null)
        val customTransport = wearNodeId?.let { node ->
            WearDataLayerTransport.createHybridTransport(
                applicationContext,
                node,
                wifi = planFor(streamConfig),
                bluetooth = planFor(bluetoothConfig),
                transportMode = mode,
                hotspotByItself = savedConfig.hotspotByItself,
                onRoute = { chosen -> runOnUiThread { route = chosen } },
            )
        }
        viewModel.connect(
            host = host ?: "wear-datalayer",
            port = port,
            settings = settings,
            allowPortDiscovery = !directCompanion && wearNodeId == null,
            historyDeviceId = deviceId,
            directCompanion = directCompanion,
            wmSize = wmSize,
            videoBitRateKbps = streamConfig.bitRateKbps,
            videoCodecOptions = streamConfig.videoCodecOptions,
            crop = crop,
            customTransport = customTransport,
        )

        setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                val inputState by viewModel.inputState.collectAsState()
                var showControls by remember { mutableStateOf(false) }
                var zoomLevel by remember { mutableFloatStateOf(if (reading) READING_ZOOM else 1f) }
                var precisionCursor by remember { mutableStateOf(false) }
                var mirrorViewRef by remember { mutableStateOf<ScrcpyMirrorView?>(null) }
                val focusRequester = remember { FocusRequester() }

                var writing by remember { mutableStateOf(false) }
                var dictated by remember { mutableStateOf<String?>(null) }
                val dictation = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult(),
                ) { result ->
                    dictating = false
                    val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                    heard?.let(WatchRemoteProtocol::cleanPrompt)?.let { dictated = it }
                }
                val dictate: () -> Unit = {
                    try {
                        dictating = true
                        dictation.launch(
                            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                            ),
                        )
                    } catch (_: ActivityNotFoundException) {
                        dictating = false
                    }
                }
                var atBottom by remember { mutableStateOf(true) }

                val pick = remember { VideoPick() }
                val crown = remember { CrownSteps() }
                val connectedNow = state is MirrorUiState.Connected
                if (allowsSwitch) LaunchedEffect(connectedNow) { if (connectedNow) viewModel.allowDebuggingSwitch() }
                if (relaySecret != null) LaunchedEffect(connectedNow) { if (connectedNow) viewModel.startRelay(relaySecret) }
                if (suggestions) LaunchedEffect(connectedNow) { if (connectedNow) waitForVideo(pick) }

                if (reading) {
                    LaunchedEffect(connectedNow, atBottom) {
                        if (!connectedNow) return@LaunchedEffect
                        // The picture must have its size before it can be moved.
                        delay(LAYOUT_MS)
                        mirrorViewRef?.panBy(0f, if (atBottom) -FAR_PX else FAR_PX)
                    }
                }

                val currentConfig = if (route == ScreenRoute.BLUETOOTH) bluetoothConfig else streamConfig
                val adaptive = currentConfig.adaptiveBitrate
                val transportLabel = when (route) {
                    ScreenRoute.WIFI -> "Wi-Fi"
                    ScreenRoute.HOTSPOT -> stringResource(R.string.remote_by_hotspot)
                    ScreenRoute.BLUETOOTH -> stringResource(R.string.remote_by_bluetooth)
                    null -> if (directCompanion) "LAN" else "Wi-Fi"
                }

                // Wireless debugging does not live through a change of Wi-Fi, but the relay does.
                var wasConnected by remember { mutableStateOf(false) }
                LaunchedEffect(state) {
                    if (state is MirrorUiState.Connected) {
                        wasConnected = true
                        return@LaunchedEffect
                    }
                    val isLost = state is MirrorUiState.Failed || (wasConnected && state is MirrorUiState.Connecting)
                    // With a secret to give, the relay only runs since this connection was made.
                    val hasRelay = relaySecret == null || wasConnected
                    if (isLost && hasRelay && relayNodeId != null) relaunchThroughRelay(savedConfig, relayNodeId)
                }
                LaunchedEffect(showControls, adaptive) {
                    viewModel.setStatsWatched(showControls || adaptive)
                }
                DisposableEffect(Unit) {
                    onDispose { viewModel.setStatsWatched(false) }
                }
                if (adaptive) {
                    // Bluetooth / low-bandwidth tuning: step quality down while latency stays high.
                    LaunchedEffect(currentConfig) {
                        var highSince = 0L
                        viewModel.videoLatency.collect { latency ->
                            if (!latency.hasSamples || latency.p95Millis <= ADAPT_LATENCY_MS) {
                                highSince = 0L
                                return@collect
                            }
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (highSince == 0L) highSince = now
                            if (now - highSince >= ADAPT_SUSTAIN_MS && currentConfig.bitRateKbps > ADAPT_MIN_KBPS) {
                                relaunchWithLowerQuality(currentConfig, host, port, deviceId, wearNodeId, directCompanion)
                            }
                        }
                    }
                }

                LaunchedEffect(state, showControls, writing) {
                    when (state) {
                        is MirrorUiState.Connected -> if (!showControls && !writing) focusRequester.requestFocus()
                        MirrorUiState.Disconnected -> finish()
                        else -> Unit
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .onRotaryScrollEvent { event ->
                            val connected = state as? MirrorUiState.Connected ?: return@onRotaryScrollEvent false
                            if (zoomLevel > 1f && !reading) {
                                mirrorViewRef?.panBy(0f, -event.verticalScrollPixels)
                            } else if (view == MirrorView.VIDEO) {
                                // There is nothing to scroll in a video.
                                val steps = crown.add(event.verticalScrollPixels)
                                val key = if (steps > 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
                                repeat(kotlin.math.abs(steps)) { viewModel.sendKey(key) }
                            } else {
                                val scrollV = (-event.verticalScrollPixels / 120f).coerceIn(-4f, 4f)
                                viewModel.sendScroll(
                                    x = connected.videoWidth / 2,
                                    // Under the video, when YouTube shows one with others below it.
                                    y = connected.videoHeight * (if (suggestions) 3 else 2) / 4,
                                    horizontal = 0f,
                                    vertical = scrollV,
                                    screenWidth = connected.videoWidth,
                                    screenHeight = connected.videoHeight,
                                )
                            }
                            true
                        }
                        .focusRequester(focusRequester)
                        .focusable(),
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            ScrcpyMirrorView(ctx).apply {
                                pinchToZoom = true
                                onZoomChanged = { zoomLevel = it }
                                surfaceHolder.addCallback(
                                    object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(holder: SurfaceHolder) {
                                            viewModel.setSurface(holder.surface)
                                        }

                                        override fun surfaceChanged(
                                            holder: SurfaceHolder,
                                            format: Int,
                                            width: Int,
                                            height: Int,
                                        ) {
                                            viewModel.setSurface(holder.surface)
                                        }

                                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                                            viewModel.releaseSurface()
                                        }
                                    },
                                )
                                onTouch = { action, pointerId, x, y, pressure, w, h, rawX, rawY ->
                                    pick.onTouch(action, x, y, w, SystemClock.elapsedRealtime())
                                    viewModel.sendTouch(action, pointerId, x, y, pressure, w, h, rawX, rawY)
                                }
                                onScroll = { x, y, hScroll, vScroll, w, h ->
                                    viewModel.sendScroll(x, y, hScroll, vScroll, w, h)
                                }
                                mirrorViewRef = this
                            }
                        },
                        update = { view ->
                            mirrorViewRef = view
                            view.setInputState(inputState)
                            view.precisionPad = precisionCursor
                            if (kotlin.math.abs(view.zoom - zoomLevel) > 0.001f) {
                                view.setZoom(zoomLevel)
                            }
                            val connected = state as? MirrorUiState.Connected
                            if (connected != null) {
                                view.setVideoSize(
                                    connected.videoWidth,
                                    connected.videoHeight,
                                    connected.captureGeneration,
                                )
                            }
                        },
                    )

                    when (val ui = state) {
                        is MirrorUiState.Connecting -> {
                            Column(
                                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)).padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = ui.status,
                                    style = MaterialTheme.typography.caption1,
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(10.dp))
                                CompactChip(
                                    onClick = {
                                        viewModel.disconnect()
                                        finish()
                                    },
                                    label = { Text(stringResource(R.string.close_action)) },
                                )
                            }
                        }

                        is MirrorUiState.Failed -> {
                            var showDetails by remember { mutableStateOf(false) }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.9f))
                                    .padding(16.dp)
                                    .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = ui.message,
                                    style = MaterialTheme.typography.caption2,
                                    color = Color(0xFFE57373),
                                    textAlign = if (showDetails) TextAlign.Start else TextAlign.Center,
                                    maxLines = if (showDetails) Int.MAX_VALUE else 4,
                                    overflow = if (showDetails) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(10.dp))
                                val phone = relayNodeId ?: wearNodeId
                                if (phone != null && !onlyBluetooth) {
                                    CompactChip(
                                        onClick = {
                                            relaunchThroughRelay(savedConfig.copy(transportMode = WearTransportMode.BT_ONLY), phone)
                                        },
                                        label = { Text(stringResource(R.string.remote_by_bluetooth)) },
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    CompactChip(
                                        onClick = { viewModel.reconnect() },
                                        label = { Text(stringResource(R.string.retry_action)) },
                                    )
                                    CompactChip(
                                        onClick = { showDetails = !showDetails },
                                        label = { Text(if (showDetails) "Less" else "Details") },
                                    )
                                    CompactChip(
                                        onClick = {
                                            viewModel.disconnect()
                                            finish()
                                        },
                                        label = { Text(stringResource(R.string.close_action)) },
                                    )
                                }
                            }
                        }

                        is MirrorUiState.Connected -> {
                            if (!showControls) {
                                Row(
                                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TopButton(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        stringResource(R.string.remote_back_to_remote),
                                    ) { if (suggestions && pick.playing) finishWithVideo() else finish() }
                                    TopButton(
                                        WearIcons.MoreHoriz,
                                        stringResource(R.string.remote_controls),
                                    ) { showControls = true }
                                }
                                if (!view.isYouTube) {
                                    SideButton(WearIcons.Mic, stringResource(R.string.remote_write), Alignment.CenterEnd) {
                                        dictated = null
                                        writing = true
                                    }
                                }
                                if (reading) {
                                    SideButton(
                                        if (atBottom) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        stringResource(R.string.remote_other_half),
                                        Alignment.CenterStart,
                                    ) { atBottom = !atBottom }
                                }
                            } else {
                                WearControlOverlay(
                                    viewModel = viewModel,
                                    videoWidth = ui.videoWidth,
                                    videoHeight = ui.videoHeight,
                                    transportLabel = transportLabel,
                                    zoomLevel = zoomLevel,
                                    precisionCursor = precisionCursor,
                                    onBackKey = { viewModel.sendKey(KeyEvent.KEYCODE_BACK) },
                                    onHomeKey = {
                                        // Leaving YouTube would shrink its video to a small window.
                                        if (view.isYouTube) {
                                            viewModel.launchApp(StoredShortcuts.YOUTUBE_PACKAGE)
                                            showControls = false
                                        } else {
                                            viewModel.sendKey(KeyEvent.KEYCODE_HOME)
                                        }
                                    },
                                    onRecentsKey = { viewModel.sendKey(KeyEvent.KEYCODE_APP_SWITCH) },
                                    onPowerKey = { viewModel.sendKey(KeyEvent.KEYCODE_POWER) },
                                    onCycleZoom = {
                                        zoomLevel = when {
                                            zoomLevel < 1.5f -> 1.75f
                                            zoomLevel < 2.25f -> 2.5f
                                            else -> 1f
                                        }
                                    },
                                    onToggleCursor = { precisionCursor = !precisionCursor },
                                    onDisconnect = {
                                        viewModel.disconnect()
                                        finish()
                                    },
                                    onResume = { showControls = false },
                                    onHotspot = if (route != ScreenRoute.BLUETOOTH || wearNodeId == null) null else ({
                                        relaunchThroughRelay(
                                            savedConfig.copy(transportMode = WearTransportMode.HOTSPOT), wearNodeId,
                                        )
                                    }),
                                )
                            }
                        }

                        MirrorUiState.Disconnected -> Unit
                    }
                }
                if (writing) {
                    BackHandler { writing = false }
                    WearWriteScreen(
                        dictated = dictated,
                        onDictate = dictate,
                        onWrite = { if (viewModel.sendText(it)) writing = false },
                        onClose = { writing = false },
                    )
                }
            }
        }
    }

    /** Follows what the phone plays until a video has been chosen here. */
    private suspend fun waitForVideo(pick: VideoPick) {
        val youTube = WearRemoteStore(this).shortcuts().firstOrNull { it.kind == ShortcutKind.YOUTUBE } ?: return
        while (true) {
            val outcome = WearRemoteClient.send(this, RemoteCommand.GetMedia(youTube.id))
            // No answer says nothing about the video.
            if (outcome is RemoteOutcome.Answered && pick.isPicked(outcome.reply.media, SystemClock.elapsedRealtime())) {
                finishWithVideo()
                return
            }
            delay(PICK_POLL_MS)
        }
    }

    /** Leaves the video to the phone, and goes to its controls. */
    private fun finishWithVideo() {
        startActivity(
            Intent(this, WearMainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(WearMainActivity.EXTRA_VIDEO_PICKED, true),
        )
        finish()
    }

    /** The watch's own dictation covers this screen, which is not a reason to end the connection. */
    private var dictating = false
    private var adaptedIntent: Intent? = null

    private fun relaunchWithLowerQuality(
        config: WearStreamConfig,
        host: String?,
        port: Int,
        deviceId: String?,
        wearNodeId: String?,
        directCompanion: Boolean,
    ) {
        if (adaptedIntent != null) return
        val lowerFps = WearStreamConfig.FPS_OPTIONS.lastOrNull { it < config.maxFps } ?: config.maxFps
        val next = config.copy(
            bitRateKbps = (config.bitRateKbps * 7 / 10).coerceAtLeast(ADAPT_MIN_KBPS),
            maxFps = lowerFps,
        )
        adaptedIntent = createIntent(
            context = this,
            host = host ?: "wear-datalayer",
            port = port,
            deviceId = deviceId,
            deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty(),
            streamConfig = next,
            directCompanion = directCompanion,
            wearNodeId = wearNodeId,
            phoneWidth = intent.getIntExtra(EXTRA_PHONE_WIDTH, 0),
            phoneHeight = intent.getIntExtra(EXTRA_PHONE_HEIGHT, 0),
            view = MirrorView.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_VIEW) } ?: MirrorView.PHONE,
            crop = intent.getStringExtra(EXTRA_CROP),
        )
        finish()
    }

    /** The two can be on different networks, or on one that keeps its devices apart. */
    private fun relaunchThroughRelay(config: WearStreamConfig, nodeId: String) {
        if (adaptedIntent != null) return
        adaptedIntent = createIntent(
            context = this,
            host = WearMirrorDefaults.DATA_LAYER_HOST,
            port = 0,
            deviceId = intent.getStringExtra(EXTRA_DEVICE_ID),
            deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty(),
            streamConfig = config,
            wearNodeId = nodeId,
            view = MirrorView.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_VIEW) } ?: MirrorView.PHONE,
            crop = intent.getStringExtra(EXTRA_CROP),
        )
        finish()
    }

    private val idleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val finishWhenIdle = Runnable { finish() }

    override fun onStart() {
        super.onStart()
        idleHandler.removeCallbacks(finishWhenIdle)
        viewModel.onVisibilityChanged(true)
    }

    override fun onStop() {
        viewModel.onVisibilityChanged(false)
        // Screen off / wrist down: end the stream after a grace period to save battery on both devices.
        if (!isFinishing) idleHandler.postDelayed(finishWhenIdle, if (dictating) DICTATION_MS else IDLE_DISCONNECT_MS)
        super.onStop()
    }

    override fun onDestroy() {
        idleHandler.removeCallbacks(finishWhenIdle)
        if (isFinishing) {
            viewModel.disconnect()
        }
        super.onDestroy()
        val next = adaptedIntent
        if (next != null) {
            startActivity(next)
        } else if (isFinishing && intent.hasExtra(EXTRA_WEAR_NODE_ID)) {
            WearDataLayerTransport.closeWay(this)
        }
    }

    companion object {
        private const val IDLE_DISCONNECT_MS = 10_000L
        private const val DICTATION_MS = 90_000L

        /** The width of the phone's screen then takes three quarters of the watch's. */
        private const val READING_ZOOM = 1.67f
        private const val LAYOUT_MS = 300L

        /** Further than any picture goes, which stops at its edge. */
        private const val FAR_PX = 10_000f
        private const val ADAPT_LATENCY_MS = 400
        private const val ADAPT_SUSTAIN_MS = 3_000L
        private const val ADAPT_MIN_KBPS = 200
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_DEVICE_ID = "device_id"
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val EXTRA_DIRECT_COMPANION = "direct_companion"
        private const val EXTRA_WEAR_NODE_ID = "wear_node_id"
        private const val EXTRA_STREAM_CONFIG_JSON = "stream_config_json"
        private const val EXTRA_PHONE_WIDTH = "phone_width"
        private const val EXTRA_PHONE_HEIGHT = "phone_height"
        private const val EXTRA_VIEW = "view"
        private const val EXTRA_CROP = "crop"
        private const val EXTRA_ALLOWS_SWITCH = "allows_switch"
        private const val EXTRA_RELAY_SECRET = "relay_secret"
        private const val EXTRA_RELAY_NODE_ID = "relay_node_id"
        private const val PICK_POLL_MS = 1_200L

        internal fun createIntent(
            context: Context,
            host: String,
            port: Int,
            deviceId: String?,
            deviceName: String,
            streamConfig: WearStreamConfig,
            directCompanion: Boolean = false,
            wearNodeId: String? = null,
            phoneWidth: Int = 0,
            phoneHeight: Int = 0,
            view: MirrorView = MirrorView.PHONE,
            /** The only part to show, see [WearMirrorDefaults.videoCrop]. */
            crop: String? = null,
            /** The user wants the phone to turn debugging on by itself from now on. */
            allowsSwitch: Boolean = false,
            /** Starts the phone's relay once connected. */
            relaySecret: String? = null,
            /** The phone, when its relay runs and can take over from a connection that fails. */
            relayNodeId: String? = null,
        ): Intent = Intent(context, WearMirrorActivity::class.java).apply {
            putExtra(EXTRA_HOST, host)
            putExtra(EXTRA_PORT, port)
            putExtra(EXTRA_DEVICE_ID, deviceId)
            putExtra(EXTRA_DEVICE_NAME, deviceName)
            putExtra(EXTRA_STREAM_CONFIG_JSON, streamConfig.toJson())
            putExtra(EXTRA_DIRECT_COMPANION, directCompanion)
            putExtra(EXTRA_PHONE_WIDTH, phoneWidth)
            putExtra(EXTRA_PHONE_HEIGHT, phoneHeight)
            putExtra(EXTRA_VIEW, view.name)
            if (crop != null) putExtra(EXTRA_CROP, crop)
            putExtra(EXTRA_ALLOWS_SWITCH, allowsSwitch)
            if (relaySecret != null) putExtra(EXTRA_RELAY_SECRET, relaySecret)
            if (relayNodeId != null) putExtra(EXTRA_RELAY_NODE_ID, relayNodeId)
            if (wearNodeId != null) putExtra(EXTRA_WEAR_NODE_ID, wearNodeId)
        }
    }
}

/** In the black band beside the phone's screen. */
@Composable
private fun BoxScope.SideButton(picture: ImageVector, label: String, side: Alignment, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.align(side).padding(horizontal = 2.dp).size(28.dp),
        colors = ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(picture, contentDescription = label, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun TopButton(picture: ImageVector, label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(width = 38.dp, height = 26.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            backgroundColor = Color.Black.copy(alpha = 0.55f),
            contentColor = Color.White,
        ),
    ) {
        Icon(picture, contentDescription = label, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun WearControlOverlay(
    viewModel: MirrorViewModel,
    videoWidth: Int,
    videoHeight: Int,
    transportLabel: String,
    zoomLevel: Float,
    precisionCursor: Boolean,
    onBackKey: () -> Unit,
    onHomeKey: () -> Unit,
    onRecentsKey: () -> Unit,
    onPowerKey: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleCursor: () -> Unit,
    onDisconnect: () -> Unit,
    onResume: () -> Unit,
    /** Goes from Bluetooth to the phone's hotspot; null when there is nothing to gain. */
    onHotspot: (() -> Unit)?,
) {
    val frames by viewModel.videoFrames.collectAsState()
    val latency by viewModel.videoLatency.collectAsState()
    val statsSummary = com.scrcpy.remote.session.formatLiveStatsSummary(frames, latency)
    val dropText = if (frames.skippedFrames > 0) " · ${frames.skippedFrames} drop" else ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "$transportLabel · ${videoWidth}×${videoHeight} · ${frames.decodedFps}/${frames.receivedFps} fps",
            style = MaterialTheme.typography.caption3,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "$statsSummary$dropText",
            style = MaterialTheme.typography.caption3,
            color = Color(0xFF9AA0A6),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            OverlayIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBackKey)
            OverlayIconButton(Icons.Default.Home, "Home", onHomeKey)
            OverlayIconButton(WearIcons.Apps, "Recents", onRecentsKey)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            OverlayIconButton(WearIcons.PowerSettingsNew, "Power", onPowerKey)
            OverlayIconButton(
                icon = WearIcons.ZoomIn,
                desc = "Zoom ${zoomLevel}x",
                active = zoomLevel > 1f,
                onClick = onCycleZoom,
            )
            OverlayIconButton(
                icon = WearIcons.Mouse,
                desc = "Cursor",
                active = precisionCursor,
                onClick = onToggleCursor,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onDisconnect,
                modifier = Modifier.size(40.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFD32F2F),
                    contentColor = Color.White,
                ),
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.disconnect_action), modifier = Modifier.size(18.dp))
            }
            if (onHotspot != null) OverlayIconButton(WearIcons.Wifi, stringResource(R.string.remote_by_hotspot), onHotspot)
            CompactChip(
                onClick = onResume,
                label = { Text(stringResource(R.string.resume_action)) },
            )
        }
    }
}

@Composable
private fun OverlayIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        colors = if (active) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(icon, contentDescription = desc, modifier = Modifier.size(18.dp))
    }
}
