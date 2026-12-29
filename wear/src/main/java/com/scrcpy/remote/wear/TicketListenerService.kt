package com.scrcpy.remote.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.WatchRemoteProtocol

/** Keeps the tickets, the messages and what plays, which the phone sends when they change, even while the app is closed. */
class TicketListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        // Android hands over all that comes under the paths of the manifest.
        val path = messageEvent.path
        val aboutChat = path == WatchRemoteProtocol.PATH_CHAT_NEW || path == WatchRemoteProtocol.PATH_CHAT_CHANGED
        if (path != WatchRemoteProtocol.PATH_TICKETS && !aboutChat) return
        val reply = WatchRemoteProtocol.decodeReply(messageEvent.data) ?: return
        if (aboutChat) {
            val chat = reply.chat?.takeIf { it.lines.isNotEmpty() } ?: return
            ChatBook.save(chat)
            ChatNotifier.update(this, chat, new = path == WatchRemoteProtocol.PATH_CHAT_NEW)
            RemoteTileService.onMessages(this)
        } else if (reply.status == RemoteStatus.TICKETS) {
            TicketStore(this).save(reply.tickets)
            RemoteComplicationService.refresh(this)
            RemoteTileService.refresh(this)
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        val news = events.lastOrNull {
            it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == WatchRemoteProtocol.PATH_PLAYING
        }?.dataItem?.data ?: return
        val reply = WatchRemoteProtocol.decodeReply(news) ?: return
        if (PlayingStore(this).save(reply.media)) {
            RemoteComplicationService.refresh(this)
            RemoteTileService.refresh(this)
        }
    }
}
