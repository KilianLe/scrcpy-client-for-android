package com.scrcpy.remote.companion

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.scrcpy.remote.watch.PhoneSetting
import com.scrcpy.remote.watch.StoredShortcuts
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Lets [YouTubeScreen], [ChatScreen] and [PhonePage] look at YouTube, at Claude and at the apps whose
 * messages the user wants on the watch, when the watch asks. By itself it only presses the button that
 * skips YouTube's ads, and copies the conversations the user opens in those apps for the watch to show
 * them too. Any other app is left alone.
 */
class YouTubeAccessService : AccessibilityService() {
    override fun onServiceConnected() {
        current = this
        follow(RemoteShortcutStore(this).readApps)
        watching?.cancel()
        watching = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scope ->
            scope.launch {
                val store = RemoteShortcutStore(this@YouTubeAccessService)
                for (change in videoChanges) if (store.isOn(PhoneSetting.SKIP_ADS)) YouTubeScreen.skipAds()
            }
            scope.launch {
                for (app in chatChanges) {
                    // For the message that was just sent to be in its place.
                    delay(WRITTEN_MS)
                    PhonePage.conversationIn(this@YouTubeAccessService, app)?.let { MessageBook.shown(applicationContext, app, it) }
                }
            }
        }
    }

    // Many changes come together, and only the last one matters.
    private val videoChanges = Channel<Unit>(Channel.CONFLATED)
    private val chatChanges = Channel<String>(Channel.CONFLATED)
    private var watching: CoroutineScope? = null

    /** Some apps only give the texts of their pages to a service that follows them. */
    internal fun follow(messageApps: Set<String>) {
        val info = serviceInfo ?: return
        info.packageNames = (messageApps + StoredShortcuts.YOUTUBE_PACKAGE + StoredShortcuts.CLAUDE_PACKAGE).toTypedArray()
        serviceInfo = info
    }

    override fun onUnbind(intent: Intent?): Boolean {
        current = null
        watching?.cancel()
        return super.onUnbind(intent)
    }

    /** Whether one of these apps was used on the phone itself since the watch last opened something. */
    @Volatile
    internal var isTouched = false
        private set

    /** YouTube was on the screen before what the watch has opened there. */
    @Volatile
    private var isYouTubeUnder = false

    /** The watch opens something, which [takesThePlace] of what is on the screen, or belongs to it. */
    internal fun onOpening(takesThePlace: Boolean) {
        isTouched = false
        // From one conversation to another, YouTube is still what was there before them.
        val goesOn = isYouTubeUnder && windowInFront(RemoteShortcutStore(this).readApps) != null
        isYouTubeUnder = takesThePlace && (goesOn || youTubeWindow() != null)
    }

    /** Leaves what the watch has opened, for the video that was there before or else for the home page. */
    internal fun leaveOpened() {
        val wasYouTube = isYouTubeUnder && RemoteShortcutStore(this).isOn(PhoneSetting.RESUME_VIDEO)
        isYouTubeUnder = false
        if (wasYouTube && MediaRemote.hasYouTubeVideo(this) && MediaRemote.showYouTubeVideo(this)) return
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    /** How many things are being done for the user. An ad may be skipped during another one. */
    private val actions = AtomicInteger()

    /** What is pressed until then is not pressed by a finger. */
    @Volatile
    private var actingUntilMs = 0L

    internal suspend fun <T> acting(action: suspend () -> T): T {
        actions.incrementAndGet()
        try {
            return action()
        } finally {
            // Android tells about it a little later.
            actingUntilMs = SystemClock.elapsedRealtime() + TOLD_LATER_MS
            actions.decrementAndGet()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (actions.get() == 0 && SystemClock.elapsedRealtime() > actingUntilMs) isTouched = true
            return
        }
        val app = event.packageName?.toString() ?: return
        if (app == StoredShortcuts.YOUTUBE_PACKAGE) {
            videoChanges.trySend(Unit)
        } else if (app in RemoteShortcutStore(this).readApps) {
            chatChanges.trySend(app)
        }
    }

    override fun onInterrupt() = Unit

    /** YouTube's window as it is now, or null when it is not on the screen or only in a small window. */
    internal fun youTubeWindow(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache()
        return windows.filterNot { it.isInPictureInPictureMode }.firstNotNullOfOrNull { window ->
            window.root?.takeIf { it.packageName?.toString() == StoredShortcuts.YOUTUBE_PACKAGE }
        }
    }

    /** Only for YouTube, when it is in front. */
    internal fun goBack(): Boolean = youTubeWindow() != null && performGlobalAction(GLOBAL_ACTION_BACK)

    /** All that [packageName] has on the screen: a menu can be a window of its own. */
    internal fun windowsOf(packageName: String): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache()
        return windows.filterNot { it.isInPictureInPictureMode }.mapNotNull { it.root }
            .filter { it.packageName?.toString() == packageName }
    }

    /** The app in front, or null when it is not one of [packages]. */
    internal fun windowInFront(packages: Set<String>): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache()
        val front = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        return front?.root?.takeIf { it.packageName?.toString() in packages }
    }

    /** Closes what is open over the page of [packageName], when it is on the screen. */
    internal fun goBackIn(packageName: String): Boolean =
        windowsOf(packageName).isNotEmpty() && performGlobalAction(GLOBAL_ACTION_BACK)

    /** Keeps a finger on a point of the screen, for the apps that do not take the action for it. */
    internal suspend fun hold(x: Float, y: Float): Boolean = touch(x, y, HOLD_MS)

    internal suspend fun tap(x: Float, y: Float): Boolean = touch(x, y, TAP_MS)

    private suspend fun touch(x: Float, y: Float, forMs: Long): Boolean = suspendCancellableCoroutine { waiting ->
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1, y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, forMs)).build()
        val done = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = waiting.resume(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = waiting.resume(false)
        }
        if (!dispatchGesture(gesture, done, null)) waiting.resume(false)
    }

    /** Why Android gave no picture the last time, or null when it did. */
    @Volatile
    internal var pictureError: Int? = null
        private set

    @RequiresApi(Build.VERSION_CODES.R)
    internal suspend fun picture(): Bitmap? = suspendCancellableCoroutine { waiting ->
        takeScreenshot(Display.DEFAULT_DISPLAY, { it.run() }, resuming(waiting))
    }

    /** Of the app alone, without the small window a video may play in over it. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal suspend fun pictureOf(windowId: Int): Bitmap? = suspendCancellableCoroutine { waiting ->
        takeScreenshotOfWindow(windowId, { it.run() }, resuming(waiting))
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun resuming(waiting: CancellableContinuation<Bitmap?>) = object : TakeScreenshotCallback {
        init {
            pictureError = null
        }

        override fun onSuccess(screenshot: ScreenshotResult) {
            // The picture belongs to the graphics chip and cannot be cut up from there.
            val copy = screenshot.hardwareBuffer.use { buffer ->
                Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    ?.copy(Bitmap.Config.ARGB_8888, false)
            }
            waiting.resume(copy)
        }

        override fun onFailure(errorCode: Int) {
            pictureError = errorCode
            waiting.resume(null)
        }
    }

    companion object {
        private const val HOLD_MS = 700L
        private const val TAP_MS = 60L
        private const val TOLD_LATER_MS = 2_000L
        private const val WRITTEN_MS = 700L

        /** Null while the user has not turned the service on. */
        @Volatile
        internal var current: YouTubeAccessService? = null
            private set

        fun isAllowed(context: Context): Boolean =
            context.getSystemService(AccessibilityManager::class.java)
                ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .orEmpty()
                .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
    }
}
