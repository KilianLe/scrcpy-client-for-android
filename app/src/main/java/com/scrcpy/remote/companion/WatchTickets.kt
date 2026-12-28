package com.scrcpy.remote.companion

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The tickets of this phone, and their copy on the watch. */
internal object WatchTickets {
    private const val TAG = "WatchTickets"
    private const val STATIONS = "tickets/stations.txt"
    private const val CODE_LENGTH = 5

    /** Keeps [tickets], then gives them to the watch. False when it is out of reach: it asks for them later. */
    suspend fun save(context: Context, tickets: List<Ticket>): Boolean = withContext(Dispatchers.IO) {
        TicketStore(context).save(tickets)
        val message = WatchRemoteProtocol.encodeReply(
            RemoteReply(WatchRemoteProtocol.NO_REQUEST, RemoteStatus.TICKETS, tickets = tickets),
        )
        try {
            val watches = Tasks.await(Wearable.getNodeClient(context).connectedNodes, 3, TimeUnit.SECONDS)
            val client = Wearable.getMessageClient(context)
            watches.forEach {
                Tasks.await(client.sendMessage(it.id, WatchRemoteProtocol.PATH_TICKETS, message), 5, TimeUnit.SECONDS)
            }
            watches.isNotEmpty()
        } catch (e: ExecutionException) {
            Log.w(TAG, "The watch could not be reached", e)
            false
        } catch (e: TimeoutException) {
            Log.w(TAG, "The watch could not be reached in time", e)
            false
        }
    }

    /** The names behind SNCF's station codes, one per line after its code. */
    fun stationNames(context: Context): Map<String, String> = try {
        context.assets.open(STATIONS).bufferedReader().useLines { lines ->
            lines.filter { it.length > CODE_LENGTH }.associate { it.take(CODE_LENGTH) to it.drop(CODE_LENGTH) }
        }
    } catch (e: IOException) {
        Log.w(TAG, "The stations could not be read", e)
        emptyMap()
    }
}
