package com.scrcpy.remote.wear

import android.app.Application
import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.StoredShortcuts
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the watch says about a command; [done] ones close by themselves. */
internal enum class RemoteMessage(@param:StringRes val text: Int, val done: Boolean = false) {
    OPENED(R.string.remote_opened, done = true),
    NEEDS_TAP(R.string.remote_needs_tap),
    NO_PERMISSION(R.string.remote_no_permission),
    LOCKED(R.string.remote_locked),
    NOT_FOUND(R.string.remote_not_found),
    FAILED(R.string.remote_failed),
    UNREACHABLE(R.string.remote_unreachable),
    NO_ANSWER(R.string.remote_no_answer),
    NO_DICTATION(R.string.remote_no_dictation),
    ;

    companion object {
        fun of(outcome: RemoteOutcome): RemoteMessage = when (outcome) {
            RemoteOutcome.Unreachable -> UNREACHABLE
            RemoteOutcome.NoAnswer -> NO_ANSWER
            is RemoteOutcome.Answered -> when (outcome.reply.status) {
                RemoteStatus.OPENED -> OPENED
                RemoteStatus.NEEDS_TAP -> NEEDS_TAP
                RemoteStatus.NO_PERMISSION -> NO_PERMISSION
                RemoteStatus.LOCKED -> LOCKED
                RemoteStatus.NOT_FOUND -> NOT_FOUND
                RemoteStatus.INVALID, RemoteStatus.ERROR, RemoteStatus.SHORTCUTS -> FAILED
            }
        }
    }
}

internal sealed interface RemoteUiState {
    data object Home : RemoteUiState

    /** The dictated text, read back before anything is sent. */
    data class Confirm(val query: String) : RemoteUiState
    data object Sending : RemoteUiState
    data class Result(val message: RemoteMessage) : RemoteUiState
}

internal class WearRemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("wear_remote", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<RemoteUiState>(RemoteUiState.Home)
    val state: StateFlow<RemoteUiState> = _state.asStateFlow()

    private val _shortcuts = MutableStateFlow(cachedShortcuts() ?: StoredShortcuts.defaults.map { it.toRemote() })
    val shortcuts: StateFlow<List<RemoteShortcut>> = _shortcuts.asStateFlow()

    private var refreshJob: Job? = null
    private var sendJob: Job? = null

    /** The last known list stays on screen when the phone does not answer. */
    fun refreshShortcuts() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val outcome = WearRemoteClient.send(getApplication(), RemoteCommand.ListShortcuts)
            val reply = (outcome as? RemoteOutcome.Answered)?.reply ?: return@launch
            if (reply.status != RemoteStatus.SHORTCUTS) return@launch
            _shortcuts.value = reply.shortcuts
            val cached = WatchRemoteProtocol.encodeReply(reply).toString(Charsets.UTF_8)
            prefs.edit().putString(KEY_SHORTCUTS, cached).apply()
        }
    }

    fun onDictated(text: String?) {
        val query = text?.let(WatchRemoteProtocol::cleanQuery) ?: return
        _state.value = RemoteUiState.Confirm(query)
    }

    fun onDictationUnavailable() {
        _state.value = RemoteUiState.Result(RemoteMessage.NO_DICTATION)
    }

    fun send(command: RemoteCommand) {
        if (_state.value == RemoteUiState.Sending) return
        _state.value = RemoteUiState.Sending
        sendJob = viewModelScope.launch {
            _state.value = RemoteUiState.Result(RemoteMessage.of(WearRemoteClient.send(getApplication(), command)))
        }
    }

    fun goHome() {
        sendJob?.cancel()
        _state.value = RemoteUiState.Home
    }

    private fun cachedShortcuts(): List<RemoteShortcut>? =
        prefs.getString(KEY_SHORTCUTS, null)
            ?.let { WatchRemoteProtocol.decodeReply(it.toByteArray(Charsets.UTF_8)) }
            ?.takeIf { it.status == RemoteStatus.SHORTCUTS }
            ?.shortcuts

    private companion object {
        const val KEY_SHORTCUTS = "shortcuts"
    }
}

/** Two characters standing for an app that has no picture here: "SNCF Connect" gives "SC". */
internal fun monogram(label: String): String {
    val words = label.split(' ').filter { it.isNotEmpty() }
    fun first(word: String, count: Int): String =
        word.substring(0, word.offsetByCodePoints(0, minOf(count, word.codePointCount(0, word.length))))
    return when (words.size) {
        0 -> "?"
        1 -> first(words[0], 2)
        else -> first(words[0], 1) + first(words[1], 1)
    }
}
