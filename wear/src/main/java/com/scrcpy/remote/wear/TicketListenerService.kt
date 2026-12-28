package com.scrcpy.remote.wear

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.WatchRemoteProtocol

/** Keeps the tickets that the phone sends when they change, even while the app is closed. */
class TicketListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WatchRemoteProtocol.PATH_TICKETS) return
        val reply = WatchRemoteProtocol.decodeReply(messageEvent.data) ?: return
        if (reply.status == RemoteStatus.TICKETS) TicketStore(this).save(reply.tickets)
    }
}
