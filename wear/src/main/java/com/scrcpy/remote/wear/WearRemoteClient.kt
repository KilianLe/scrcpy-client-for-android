package com.scrcpy.remote.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteRequest
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal sealed interface RemoteOutcome {
    data class Answered(val reply: RemoteReply) : RemoteOutcome

    /** No phone in reach, or the message could not be handed to it. */
    data object Unreachable : RemoteOutcome

    /** The phone took the message, but its app said nothing: missing, or an older version. */
    data object NoAnswer : RemoteOutcome
}

/** Sends one voice remote command to the paired phone and waits for its answer. */
internal object WearRemoteClient {
    private const val TAG = "WearRemoteClient"

    /** The phone may take four seconds to find out that Android refused, and Bluetooth is slow. */
    private const val REPLY_TIMEOUT_MS = 12_000L

    suspend fun send(context: Context, command: RemoteCommand): RemoteOutcome = withContext(Dispatchers.IO) {
        val phone = WearDataLayerTransport.findPairedPhone(context) ?: return@withContext RemoteOutcome.Unreachable
        val request = RemoteRequest(newRequestId(), command)
        val answer = CompletableDeferred<RemoteReply>()
        val messages = Wearable.getMessageClient(context)
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.sourceNodeId == phone.id && event.path == WatchRemoteProtocol.PATH_REPLY) {
                val reply = WatchRemoteProtocol.decodeReply(event.data)
                if (reply != null && reply.requestId == request.requestId) answer.complete(reply)
            }
        }
        try {
            try {
                Tasks.await(messages.addListener(listener), 3, TimeUnit.SECONDS)
                Tasks.await(
                    messages.sendMessage(
                        phone.id,
                        WatchRemoteProtocol.PATH_COMMAND,
                        WatchRemoteProtocol.encodeRequest(request),
                    ),
                    5,
                    TimeUnit.SECONDS,
                )
            } catch (e: ExecutionException) {
                Log.w(TAG, "The phone could not be reached", e)
                return@withContext RemoteOutcome.Unreachable
            } catch (e: TimeoutException) {
                Log.w(TAG, "The phone could not be reached in time", e)
                return@withContext RemoteOutcome.Unreachable
            }
            withTimeoutOrNull(REPLY_TIMEOUT_MS) { answer.await() }
                ?.let { RemoteOutcome.Answered(it) }
                ?: RemoteOutcome.NoAnswer
        } finally {
            messages.removeListener(listener)
        }
    }

    private fun newRequestId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
}
