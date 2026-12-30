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
import com.scrcpy.remote.watch.StoredShortcuts
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Lets [YouTubeScreen], [ChatScreen] and [PhonePage] look at YouTube, at Claude and at the apps whose
 * messages the user wants on the watch, when the watch asks. It acts on nothing by itself: of what
 * Android tells it, only the touches are noticed, and the content of any other app is left alone.
 */
class YouTubeAccessService : AccessibilityService() {
    override fun onServiceConnected() {
        current = this
        follow(RemoteShortcutStore(this).readApps)
    }

    /** Some apps only give the texts of their pages to a service that follows them. */
    internal fun follow(messageApps: Set<String>) {
        val info = serviceInfo ?: return
        info.packageNames = (messageApps + StoredShortcuts.YOUTUBE_PACKAGE + StoredShortcuts.CLAUDE_PACKAGE).toTypedArray()
        serviceInfo = info
    }

    override fun onUnbind(intent: Intent?): Boolean {
        current = null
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
        val wasYouTube = isYouTubeUnder
        isYouTubeUnder = false
        if (wasYouTube && MediaRemote.hasYouTubeVideo(this) && MediaRemote.showYouTubeVideo(this)) return
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    /** What is pressed until then is pressed for the watch. */
    @Volatile
    private var actingUntilMs = 0L

    internal suspend fun <T> acting(action: suspend () -> T): T {
        actingUntilMs = Long.MAX_VALUE
        try {
            return action()
        } finally {
            // Android tells about it a little later.
            actingUntilMs = SystemClock.elapsedRealtime() + TOLD_LATER_MS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val isClick = event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (isClick && SystemClock.elapsedRealtime() > actingUntilMs) isTouched = true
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
    internal suspend fun hold(x: Float, y: Float): Boolean = suspendCancellableCoroutine { waiting ->
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1, y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, HOLD_MS)).build()
        val done = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = waiting.resume(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = waiting.resume(false)
        }
        if (!dispatchGesture(gesture, done, null)) waiting.resume(false)
    }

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
        override fun onSuccess(screenshot: ScreenshotResult) {
            // The picture belongs to the graphics chip and cannot be cut up from there.
            val copy = screenshot.hardwareBuffer.use { buffer ->
                Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    ?.copy(Bitmap.Config.ARGB_8888, false)
            }
            waiting.resume(copy)
        }

        override fun onFailure(errorCode: Int) = waiting.resume(null)
    }

    companion object {
        private const val HOLD_MS = 700L
        private const val TOLD_LATER_MS = 2_000L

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
