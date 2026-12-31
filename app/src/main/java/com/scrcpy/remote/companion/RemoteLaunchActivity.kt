package com.scrcpy.remote.companion

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.WatchRemoteProtocol

/**
 * Invisible step between a watch command and the app it opens: turns the screen on and, if the
 * phone is locked, has Android ask for the unlock. It never works around the lock.
 *
 * Not exported, and given the watch's command rather than an intent, so what it opens is always
 * worked out here from the closed list.
 */
class RemoteLaunchActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var request: RemoteRequest? = null
    private var started = false
    private var opened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        readRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readRequest(intent)
    }

    private fun readRequest(intent: Intent) {
        handler.removeCallbacksAndMessages(null)
        started = false
        opened = false
        request = intent.getByteArrayExtra(EXTRA_REQUEST)?.let(WatchRemoteProtocol::decodeRequest)
        if (request == null) finish()
    }

    override fun onResume() {
        super.onResume()
        if (started || request == null) return
        started = true
        WatchRemoteHandler.dismissNotification(this)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) {
            open()
            return
        }
        // A trusted phone unlocks by itself within this delay; otherwise the watch is told, and
        // the app still opens if the phone is unlocked before this screen gives up.
        handler.postDelayed({ if (isLocked()) report(RemoteStatus.LOCKED) else open() }, LOCKED_REPORT_DELAY_MS)
        handler.postDelayed({ finish() }, UNLOCK_WAIT_MS)
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = open()
                override fun onDismissCancelled() = giveUp()
                override fun onDismissError() = giveUp()
            },
        )
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Android also cancels when there is no lock left to remove. */
    private fun giveUp() {
        if (!isLocked()) {
            open()
            return
        }
        report(RemoteStatus.LOCKED)
        finish()
    }

    private fun isLocked(): Boolean = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun open() {
        val command = request?.command ?: return
        if (opened || isFinishing) return
        opened = true
        handler.removeCallbacksAndMessages(null)
        val shown = command is RemoteCommand.OpenChat && MessageBook.open(this, command.id)
        val launched = shown || RemoteIntents.forCommand(this, command).any { target ->
            try {
                startActivity(target)
                true
            } catch (_: ActivityNotFoundException) {
                // The exceptions name the address, and with it what was dictated: not for the log.
                Log.w(TAG, "No app for the command")
                false
            } catch (_: SecurityException) {
                Log.w(TAG, "The app refused to be opened")
                false
            }
        }
        report(if (launched) RemoteStatus.OPENED else RemoteStatus.ERROR)
        finish()
    }

    private fun report(status: RemoteStatus) {
        request?.let { WatchRemoteHandler.report(it.requestId, status) }
    }

    companion object {
        private const val TAG = "RemoteLaunch"
        private const val EXTRA_REQUEST = "request"
        private const val LOCKED_REPORT_DELAY_MS = 2_000L
        private const val UNLOCK_WAIT_MS = 60_000L

        internal fun intent(context: Context, request: RemoteRequest): Intent =
            Intent(context, RemoteLaunchActivity::class.java)
                .putExtra(EXTRA_REQUEST, WatchRemoteProtocol.encodeRequest(request))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                // Without it, YouTube takes this for the user leaving, and its video goes on in a small window:
                // that is for the pages that take its place, and not for what is asked of YouTube itself.
                .addFlags(if (takesThePlace(request.command)) 0 else Intent.FLAG_ACTIVITY_NO_USER_ACTION)

        internal fun takesThePlace(command: RemoteCommand): Boolean =
            command is RemoteCommand.OpenChat || command is RemoteCommand.FindChat ||
                command is RemoteCommand.OpenClaude || command is RemoteCommand.AskClaude
    }
}
