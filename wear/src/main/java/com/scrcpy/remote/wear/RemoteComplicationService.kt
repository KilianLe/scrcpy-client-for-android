package com.scrcpy.remote.wear

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import com.scrcpy.remote.watch.RemoteCommand
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.TicketStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.util.Locale

/**
 * The remote on the watch face: a message that has just come, or else what plays on the phone, or
 * today's train, or else the way into the remote. A dot tells of the messages that still wait. The
 * face chooses the colours, the font and how much of the text fits.
 */
class RemoteComplicationService : ComplicationDataSourceService() {
    /** [heading] is empty when [text] says it all. */
    private class Shown(
        @param:DrawableRes val picture: Int,
        val heading: String,
        val text: String,
        /** [text] where there is room for about ten letters only. */
        val brief: String,
        /** Null opens the remote where it was left. */
        val opens: String?,
    )

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        dataFor(type, Shown(R.drawable.ic_face_video, "YouTube", getString(R.string.remote_media), getString(R.string.remote_media), null))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        scope.launch {
            val first = WatchSettings(this@RemoteComplicationService).load().faceFirst
            // A message is not to wait for what plays, unless that comes first.
            val unread = UnreadStore(this@RemoteComplicationService)
            val isMessage = unread.count > 0 && (first == FaceFirst.MESSAGES || unread.sinceMs <= FaceNews.MESSAGE_FIRST_MS)
            if (!isMessage || first == FaceFirst.PLAYING) askPhone()
            listener.onComplicationData(dataFor(request.complicationType, shownNow(first)))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** The phone tells what plays by itself, but it may not have been able to. */
    private suspend fun askPhone() {
        val store = PlayingStore(this)
        if (store.heardMs in 0..FRESH_MS) return
        val outcome = withTimeoutOrNull(ASK_MS) { WearRemoteClient.send(applicationContext, RemoteCommand.GetMedia()) }
        val reply = (outcome as? RemoteOutcome.Answered)?.reply ?: return
        if (reply.status == RemoteStatus.MEDIA || reply.status == RemoteStatus.NO_MEDIA) store.save(reply.media)
    }

    private fun shownNow(first: FaceFirst): Shown {
        val playing = PlayingStore(this)
        val shortcuts = WearRemoteStore(this).shortcuts()
        val media = playing.load()
        val unread = UnreadStore(this)
        val news = FaceNews.of(
            media, playing.sinceMs(media), TicketStore(this).load(), LocalDateTime.now(), unread.count, unread.sinceMs, first,
        )
        val dot = if (unread.count > 0) "\u25CF " else ""
        return when (news) {
            is FaceNews.Messages -> {
                val count = resources.getQuantityString(R.plurals.remote_unread, news.unread, news.unread)
                Shown(
                    picture = R.drawable.ic_face_unread,
                    // Who wrote, but never what: anyone can see the face.
                    heading = ChatBook.chats.value.values.filter { it.unread > 0 }.sortedByDescending { it.lines.last().atMs }
                        .joinToString(", ") { it.title }.ifEmpty { getString(R.string.remote_messages) },
                    text = resources.getQuantityString(R.plurals.remote_unread_messages, news.unread, news.unread),
                    brief = count,
                    opens = WearMainActivity.EXTRA_MESSAGES,
                )
            }
            is FaceNews.Playing -> Shown(
                picture = when {
                    !news.media.playing -> R.drawable.ic_face_pause
                    shortcuts.any { it.id == news.media.shortcut && it.kind == ShortcutKind.YOUTUBE } -> R.drawable.ic_face_video
                    else -> R.drawable.ic_remote_media
                },
                heading = dot + news.media.app,
                text = news.media.title.ifEmpty { getString(R.string.remote_media) },
                brief = FaceNews.shortened(news.media.title.ifEmpty { news.media.app }),
                opens = WearMainActivity.EXTRA_MEDIA,
            )
            is FaceNews.Train -> Shown(
                picture = R.drawable.ic_face_train,
                heading = dot + news.ticket.time?.let { String.format(Locale.ROOT, "%02d:%02d", it.hour, it.minute) }.orEmpty(),
                text = news.ticket.title,
                brief = FaceNews.shortened(FaceNews.destination(news.ticket.title)),
                opens = WearMainActivity.EXTRA_TICKETS,
            )
            FaceNews.Remote -> Shown(
                picture = R.drawable.ic_remote_mic,
                heading = "",
                text = getString(R.string.remote_title),
                brief = getString(R.string.remote_dictate),
                opens = null,
            )
        }
    }

    private fun dataFor(type: ComplicationType, shown: Shown): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, shown.picture)).build()
        val description = plain(listOf(shown.heading, shown.text).filter { it.isNotEmpty() }.joinToString(", "))
        val heading = shown.heading.takeIf { it.isNotEmpty() }?.let(::plain)
        val open = opening(shown.opens)
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(image, description).setTapAction(open).build()
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(plain(shown.brief), description)
                    .setTitle(heading).setMonochromaticImage(image).setTapAction(open).build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(plain(shown.text), description)
                    .setTitle(heading).setMonochromaticImage(image).setTapAction(open).build()
            else -> null
        }
    }

    private fun plain(text: String) = PlainComplicationText.Builder(text).build()

    /** Android tells two of these apart by their number only, not by what they carry. */
    private fun opening(page: String?): PendingIntent {
        val intent = Intent(this, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (page != null) intent.putExtra(page, true)
        val number = when (page) {
            WearMainActivity.EXTRA_MEDIA -> 1
            WearMainActivity.EXTRA_TICKETS -> 2
            WearMainActivity.EXTRA_MESSAGES -> 3
            else -> 0
        }
        return PendingIntent.getActivity(this, number, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        /** The phone has just told, so there is nothing to ask. */
        private const val FRESH_MS = 60_000L

        /** Android does not wait for long. */
        private const val ASK_MS = 6_000L

        /** To be called when what the face shows has changed. */
        fun refresh(context: Context) {
            ComplicationDataSourceUpdateRequester
                .create(context, ComponentName(context, RemoteComplicationService::class.java))
                .requestUpdateAll()
        }
    }
}
