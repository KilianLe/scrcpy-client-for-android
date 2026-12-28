package com.scrcpy.remote.companion

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.scrcpy.remote.watch.StoredShortcuts
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Lets [YouTubeScreen] look at YouTube when the watch asks. It acts on nothing by itself: what
 * Android tells it is ignored, and the content of any other app is left alone.
 */
class YouTubeAccessService : AccessibilityService() {
    override fun onServiceConnected() {
        current = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        current = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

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

    @RequiresApi(Build.VERSION_CODES.R)
    internal suspend fun picture(): Bitmap? = suspendCancellableCoroutine { waiting ->
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            { it.run() },
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    // The picture belongs to the graphics chip and cannot be cut up from there.
                    val copy = screenshot.hardwareBuffer.use { buffer ->
                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                    }
                    waiting.resume(copy)
                }

                override fun onFailure(errorCode: Int) = waiting.resume(null)
            },
        )
    }

    companion object {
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
