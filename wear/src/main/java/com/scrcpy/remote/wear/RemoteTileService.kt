package com.scrcpy.remote.wear

import android.content.Context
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
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * The voice remote one swipe away from the watch face: the microphone with the shortcuts around it,
 * under the icons the phone sent. A tap opens the app, which sends the command and shows the answer.
 */
class RemoteTileService : TileService() {
    /** One round button. Its [action] is an extra of [WearMainActivity]. */
    private class Cell(
        val label: String,
        val content: Content,
        val action: Pair<String, ActionBuilders.AndroidExtra>,
        /** A number on the corner of the button, when there is something to count. */
        val count: Int = 0,
    )

    private sealed interface Content {
        /** An app's own icon, which fills the button. */
        class AppIcon(val resource: String) : Content
        class Glyph(val resource: String, val color: Int, val background: Int) : Content
        class Letters(val text: String) : Content
    }

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val store = WearRemoteStore(this)
        val shortcuts = store.shortcuts().map { shortcut ->
            Cell(
                label = shortcut.label,
                content = if (store.icon(shortcut.id) != null) {
                    Content.AppIcon(iconResource(shortcut.id))
                } else {
                    Content.Letters(monogram(shortcut.label))
                },
                action = WearMainActivity.EXTRA_SHORTCUT to ActionBuilders.stringExtra(shortcut.id),
            )
        }
        val media = Cell(
            label = getString(R.string.remote_media),
            content = Content.Glyph(RESOURCE_MEDIA, RemotePalette.ON_BUTTON, RemotePalette.BUTTON),
            action = WearMainActivity.EXTRA_MEDIA to ActionBuilders.booleanExtra(true),
        )
        val messages = Cell(
            label = getString(R.string.remote_messages),
            content = Content.Glyph(RESOURCE_MESSAGES, RemotePalette.ON_BUTTON, RemotePalette.BUTTON),
            action = WearMainActivity.EXTRA_MESSAGES to ActionBuilders.booleanExtra(true),
            count = ChatBook.unread,
        ).takeIf { store.hasMessages }
        val microphone = Cell(
            label = getString(R.string.remote_dictate),
            content = Content.Glyph(RESOURCE_MIC, RemotePalette.ON_ACCENT, RemotePalette.ACCENT),
            action = WearMainActivity.EXTRA_DICTATE to ActionBuilders.booleanExtra(true),
        )

        val column = LayoutElementBuilders.Column.Builder()
        // Messages always have one of the six places, playback only one that the shortcuts have left.
        val kept = shortcuts.take(if (messages == null) MAX_AROUND else MAX_AROUND - 1)
        val around = (kept + listOfNotNull(messages) + media).take(MAX_AROUND)
        aroundCenter(around, microphone).forEachIndexed { index, cells ->
            if (index > 0) column.addContent(space(GAP_DP))
            column.addContent(row(cells))
        }
        val root = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .addContent(column.build())
            .build()
        return Ready(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(resourcesVersion(store))
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build(),
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val store = WearRemoteStore(this)
        val resources = ResourceBuilders.Resources.Builder()
            .setVersion(resourcesVersion(store))
            .addIdToImageMapping(RESOURCE_MIC, drawable(R.drawable.ic_remote_mic))
            .addIdToImageMapping(RESOURCE_MEDIA, drawable(R.drawable.ic_remote_media))
            .addIdToImageMapping(RESOURCE_MESSAGES, drawable(R.drawable.ic_face_chat))
        for (shortcut in store.shortcuts()) {
            val png = store.icon(shortcut.id) ?: continue
            // Without a format, Wear OS recognises the PNG from its content.
            val image = ResourceBuilders.InlineImageResource.Builder()
                .setData(png)
                .setWidthPx(ICON_PX)
                .setHeightPx(ICON_PX)
                .build()
            resources.addIdToImageMapping(
                iconResource(shortcut.id),
                ResourceBuilders.ImageResource.Builder().setInlineResource(image).build(),
            )
        }
        return Ready(resources.build())
    }

    private fun row(cells: List<Cell?>): LayoutElement {
        val row = LayoutElementBuilders.Row.Builder()
        cells.forEachIndexed { index, cell ->
            if (index > 0) row.addContent(space(GAP_DP))
            row.addContent(if (cell == null) space(CELL_DP) else button(cell))
        }
        return row.build()
    }

    private fun button(cell: Cell): LayoutElement {
        val plain = plainButton(cell)
        if (cell.count == 0) return plain
        val number = LayoutElementBuilders.Text.Builder()
            .setText(if (cell.count > 9) "9+" else cell.count.toString())
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(11f))
                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                    .setColor(argb(RemotePalette.ON_ACCENT))
                    .build(),
            )
            .build()
        val badge = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(BADGE_DP))
            .setHeight(dp(BADGE_DP))
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setBackground(disc(RemotePalette.ACCENT, BADGE_DP)).build())
            .addContent(number)
            .build()
        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(CELL_DP))
            .setHeight(dp(CELL_DP))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_END)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_TOP)
            .addContent(plain)
            .addContent(badge)
            .build()
    }

    private fun plainButton(cell: Cell): LayoutElement {
        val said = if (cell.count == 0) cell.label else getString(R.string.remote_unread, cell.label, cell.count)
        val modifiers = ModifiersBuilders.Modifiers.Builder()
            .setClickable(opens(cell))
            .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription(said).build())
        val content: LayoutElement = when (val content = cell.content) {
            is Content.AppIcon -> image(content.resource, CELL_DP).build()
            is Content.Glyph -> {
                modifiers.setBackground(disc(content.background))
                image(content.resource, GLYPH_DP)
                    .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(content.color)).build())
                    .build()
            }
            is Content.Letters -> {
                modifiers.setBackground(disc(RemotePalette.BUTTON))
                LayoutElementBuilders.Text.Builder()
                    .setText(content.text)
                    .setFontStyle(
                        LayoutElementBuilders.FontStyle.Builder()
                            .setSize(sp(16f))
                            .setColor(argb(RemotePalette.ON_BUTTON))
                            .build(),
                    )
                    .build()
            }
        }
        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(CELL_DP))
            .setHeight(dp(CELL_DP))
            .setModifiers(modifiers.build())
            .addContent(content)
            .build()
    }

    private fun disc(color: Int, size: Float = CELL_DP): ModifiersBuilders.Background =
        ModifiersBuilders.Background.Builder()
            .setColor(argb(color))
            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(size / 2)).build())
            .build()

    private fun image(resource: String, size: Float): LayoutElementBuilders.Image.Builder =
        LayoutElementBuilders.Image.Builder()
            .setResourceId(resource)
            .setWidth(dp(size))
            .setHeight(dp(size))

    private fun space(size: Float): LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setWidth(dp(size)).setHeight(dp(size)).build()

    private fun opens(cell: Cell): ModifiersBuilders.Clickable {
        val (key, value) = cell.action
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(WearMainActivity::class.java.name)
            .addKeyToExtraMapping(key, value)
            .build()
        return ModifiersBuilders.Clickable.Builder()
            .setId(cell.label)
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity).build())
            .build()
    }

    private fun drawable(id: Int): ResourceBuilders.ImageResource =
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(id).build(),
            )
            .build()

    private fun iconResource(id: String) = "icon_$id"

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
        private var shown: Pair<Boolean, Int>? = null

        /** Draws the tile again when the messages on it have changed. */
        @Synchronized
        fun onMessages(context: Context) {
            val now = WearRemoteStore(context).hasMessages to ChatBook.unread
            if (now == shown) return
            shown = now
            TileService.getUpdater(context).requestUpdate(RemoteTileService::class.java)
        }

        private const val RESOURCE_MIC = "mic"
        private const val RESOURCE_MEDIA = "media"
        private const val RESOURCE_MESSAGES = "messages"

        /** To be raised with each change of a drawable above. */
        private const val OWN_IMAGES = 2
        private const val BADGE_DP = 18f
        private const val MAX_AROUND = 6
        private const val ICON_PX = 96
        private const val CELL_DP = 50f
        private const val GLYPH_DP = 26f
        private const val GAP_DP = 4f
    }
}
