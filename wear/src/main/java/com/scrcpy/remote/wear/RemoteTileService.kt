package com.scrcpy.remote.wear

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.ui.graphics.toArgb
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.Tickets
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * The home page of the voice remote one swipe away from the watch face, drawn to be taken for it:
 * the time, tapped to speak, with the shortcuts around it. A tap opens the app, which does the rest.
 */
class RemoteTileService : TileService() {
    /** What a button shows, when it is not the icon of an app. */
    private class Glyph(val resource: String, val drawable: Int)

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val store = WearRemoteStore(this)
        val device = requestParams.deviceConfiguration
        val page = min(device.screenWidthDp, device.screenHeightDp).toFloat()
        val ring = ringOn(store, page)
        // A tile cannot tell the time by itself: it is given one page for each of the next minutes.
        // After them, until Wear OS has asked for others, the microphone is better than a wrong time.
        val pages = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(TimelineBuilders.TimelineEntry.fromLayoutElement(pageOf(ring, microphone(page))))
        val format = SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "hh:mm", Locale.ROOT)
        val now = System.currentTimeMillis()
        for (minute in 0 until SHOWN_MINUTES) {
            val from = now - now % MINUTE_MS + minute * MINUTE_MS
            pages.addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(
                        LayoutElementBuilders.Layout.fromLayoutElement(pageOf(ring, clock(format.format(Date(from)), page))),
                    )
                    .setValidity(
                        TimelineBuilders.TimeInterval.Builder().setStartMillis(from).setEndMillis(from + MINUTE_MS).build(),
                    )
                    .build(),
            )
        }
        return Ready(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(resourcesVersion(store))
                .setFreshnessIntervalMillis((SHOWN_MINUTES - 1) * MINUTE_MS)
                .setTileTimeline(pages.build())
                .build(),
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val store = WearRemoteStore(this)
        val resources = ResourceBuilders.Resources.Builder().setVersion(resourcesVersion(store))
        for (glyph in listOf(MIC, MESSAGES, SCREEN, PLAYING, MORE)) {
            resources.addIdToImageMapping(glyph.resource, drawable(glyph.drawable))
        }
        for (digit in 0..9) {
            for (dark in listOf(false, true)) {
                resources.addIdToImageMapping(digitResource(digit, dark), picture(digitPicture(digit, dark, DIGIT_PX)))
            }
        }
        for (shortcut in store.shortcuts()) {
            store.icon(shortcut.id)?.let { resources.addIdToImageMapping(iconResource(shortcut.id), picture(it)) }
        }
        return Ready(resources.build())
    }

    private fun ringOn(store: WearRemoteStore, page: Float): List<LayoutElement> {
        val shortcuts = store.shortcuts()
        val now = LocalDateTime.now()
        val playing = playingNow(this)
        val ring = PlaceRing.of(shortcuts, store.hasMessages, playing != null && shortcuts.none { it.id == playing.shortcut })
        val news = RingNews(
            playing = playing?.shortcut,
            hasTicket = TicketStore(this).load().any { Tickets.isToday(it, now) },
            unread = UnreadStore(this).count > 0,
        )
        return ring.around.mapIndexed { index, place ->
            val (right, down) = PlaceRing.offsetOf(index, ring.around.size, page)
            val corner = (page - PlaceRing.BUTTON) / 2
            placed(corner + right, corner + down, button(store, place, ring.haloOf(place, news)))
        }
    }

    /** One over the other, as each part already has its place. */
    private fun pageOf(ring: List<LayoutElement>, middle: LayoutElement): LayoutElement {
        val page = LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
        for (element in ring + middle) page.addContent(element)
        return page.build()
    }

    /** [element] with its top left corner [x] dp from the left of what it is in, and [y] dp from its top. */
    private fun placed(x: Float, y: Float, element: LayoutElement): LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_TOP)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(x)).setTop(dp(y)).build())
                    .build(),
            )
            .addContent(element)
            .build()

    private fun clock(time: String, page: Float): LayoutElement {
        val digits = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(CLOCK_DP))
            .setHeight(dp(CLOCK_DP))
            .setModifiers(opens("clock", getString(R.string.remote_dictate) + ", " + time, WearMainActivity.EXTRA_DICTATE).build())
        val margin = (CLOCK_DP - clockSize(CLOCK_DIGIT_DP)) / 2
        for (place in digitPlaces(time, CLOCK_DIGIT_DP)) {
            digits.addContent(
                placed(
                    margin + place.x,
                    margin + place.y,
                    image(digitResource(place.digit, place.dark), place.width, place.height).build(),
                ),
            )
        }
        return placed((page - CLOCK_DP) / 2, (page - CLOCK_DP) / 2, digits.build())
    }

    private fun microphone(page: Float): LayoutElement {
        val button = disc(CLOCK_DP, RemotePalette.BUTTON, tinted(MIC, CLOCK_DIGIT_DP))
            .setModifiers(
                opens("clock", getString(R.string.remote_dictate), WearMainActivity.EXTRA_DICTATE)
                    .setBackground(round(RemotePalette.BUTTON, CLOCK_DP))
                    .build(),
            )
            .build()
        return placed((page - CLOCK_DP) / 2, (page - CLOCK_DP) / 2, button)
    }

    private fun button(store: WearRemoteStore, place: RingPlace, halo: RemoteAccent?): LayoutElement {
        // As in the app: the circle takes its room from the button.
        val size = if (halo == null) PlaceRing.BUTTON else PlaceRing.BUTTON - 2 * HALO_ROOM_DP
        val content = when (place) {
            is RingPlace.App ->
                if (store.icon(place.shortcut.id) != null) {
                    image(iconResource(place.shortcut.id), size, size).build()
                } else {
                    letters(monogram(place.shortcut.label))
                }
            RingPlace.Messages -> image(MESSAGES.resource, size, size).build()
            RingPlace.Screen -> tinted(SCREEN, GLYPH_DP)
            RingPlace.Playing -> tinted(PLAYING, GLYPH_DP)
            RingPlace.More, RingPlace.Settings -> tinted(MORE, GLYPH_DP)
        }
        val button = disc(size, RemotePalette.BUTTON, content).build()
        val inside = if (halo == null) {
            button
        } else {
            disc(PlaceRing.BUTTON - 2 * HALO_DP, BLACK, button).build()
        }
        val modifiers = when (place) {
            is RingPlace.App ->
                opens(
                    place.shortcut.id,
                    place.shortcut.label,
                    WearMainActivity.EXTRA_SHORTCUT,
                    ActionBuilders.stringExtra(place.shortcut.id),
                )
            RingPlace.Messages -> opens("messages", getString(R.string.remote_messages), WearMainActivity.EXTRA_MESSAGES)
            RingPlace.Screen -> opens("screen", getString(R.string.remote_screen), WearMainActivity.EXTRA_SCREEN)
            RingPlace.Playing -> opens("playing", getString(R.string.remote_media), WearMainActivity.EXTRA_MEDIA)
            RingPlace.More, RingPlace.Settings -> opens("more", getString(R.string.remote_more_places), WearMainActivity.EXTRA_MORE)
        }
        modifiers.setBackground(round(halo?.text?.toArgb() ?: RemotePalette.BUTTON, PlaceRing.BUTTON))
        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(PlaceRing.BUTTON))
            .setHeight(dp(PlaceRing.BUTTON))
            .setModifiers(modifiers.build())
            .addContent(inside)
            .build()
    }

    private fun disc(size: Float, color: Int, content: LayoutElement): LayoutElementBuilders.Box.Builder =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(size))
            .setHeight(dp(size))
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setBackground(round(color, size)).build())
            .addContent(content)

    private fun round(color: Int, size: Float): ModifiersBuilders.Background =
        ModifiersBuilders.Background.Builder()
            .setColor(argb(color))
            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(size / 2)).build())
            .build()

    private fun letters(text: String): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(text)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder().setSize(sp(15f)).setColor(argb(RemotePalette.ON_BUTTON)).build(),
            )
            .build()

    private fun tinted(glyph: Glyph, size: Float): LayoutElement =
        image(glyph.resource, size, size)
            .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(RemotePalette.ON_BUTTON)).build())
            .build()

    private fun image(resource: String, width: Float, height: Float): LayoutElementBuilders.Image.Builder =
        LayoutElementBuilders.Image.Builder()
            .setResourceId(resource)
            .setWidth(dp(width))
            .setHeight(dp(height))

    /** A tap opens the app with [extra], which [WearMainActivity] knows what to do of. */
    private fun opens(
        id: String,
        said: String,
        extra: String,
        value: ActionBuilders.AndroidExtra = ActionBuilders.booleanExtra(true),
    ): ModifiersBuilders.Modifiers.Builder {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(WearMainActivity::class.java.name)
            .addKeyToExtraMapping(extra, value)
            .build()
        val tap = ModifiersBuilders.Clickable.Builder()
            .setId(id)
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity).build())
            .build()
        return ModifiersBuilders.Modifiers.Builder()
            .setClickable(tap)
            .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription(said).build())
    }

    private fun drawable(id: Int): ResourceBuilders.ImageResource =
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(id).build(),
            )
            .build()

    /** Without a format, Wear OS recognises the PNG from its content. */
    private fun picture(png: ByteArray): ResourceBuilders.ImageResource =
        ResourceBuilders.ImageResource.Builder()
            .setInlineResource(
                ResourceBuilders.InlineImageResource.Builder().setData(png).setWidthPx(ICON_PX).setHeightPx(ICON_PX).build(),
            )
            .build()

    private fun iconResource(id: String) = "icon_$id"

    private fun digitResource(digit: Int, dark: Boolean) = if (dark) "digit_dark_$digit" else "digit_$digit"

    /** The images of this app itself may change with an update, which the icons say nothing of. */
    private fun resourcesVersion(store: WearRemoteStore) = "${store.iconsVersion()}-$OWN_IMAGES"

    /** Nothing here is slow, so every answer is ready at once. */
    private class Ready<T>(private val value: T) : ListenableFuture<T> {
        override fun cancel(mayInterruptIfRunning: Boolean) = false
        override fun isCancelled() = false
        override fun isDone() = true
        override fun get(): T = value
        override fun get(timeout: Long, unit: TimeUnit): T = value
        override fun addListener(listener: Runnable, executor: Executor) = executor.execute(listener)
    }

    internal companion object {
        /** What the tile last showed of the messages. Unknown at first, as after an update of the app. */
        private var shown: Pair<Boolean, Boolean>? = null

        /** Draws the tile again when the messages on it have changed. */
        @Synchronized
        fun onMessages(context: Context) {
            val now = WearRemoteStore(context).hasMessages to (UnreadStore(context).count > 0)
            if (now == shown) return
            shown = now
            refresh(context)
        }

        fun refresh(context: Context) {
            TileService.getUpdater(context).requestUpdate(RemoteTileService::class.java)
        }

        private val MIC = Glyph("mic", R.drawable.ic_remote_mic)
        private val MESSAGES = Glyph("messages", R.drawable.ic_remote_messages)
        private val SCREEN = Glyph("screen", R.drawable.ic_remote_phone)
        private val PLAYING = Glyph("playing", R.drawable.ic_remote_media)
        private val MORE = Glyph("more", R.drawable.ic_remote_more)

        /** To be raised with each change of a drawable above, or of the digits. */
        private const val OWN_IMAGES = 4
        private const val MINUTE_MS = 60_000L
        private const val SHOWN_MINUTES = 30

        // The sizes of the page of the app.
        private const val CLOCK_DP = 86f
        private const val CLOCK_DIGIT_DP = 32f
        private const val GLYPH_DP = 24f
        private const val HALO_DP = 3f
        private const val HALO_ROOM_DP = 5f

        private const val DIGIT_PX = 96
        private const val ICON_PX = 96
        private const val BLACK = 0xFF000000.toInt()
    }
}
