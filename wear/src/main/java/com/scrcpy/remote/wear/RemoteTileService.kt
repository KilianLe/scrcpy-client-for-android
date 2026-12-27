package com.scrcpy.remote.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.Chip
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** Wear OS Tile of the voice remote: dictate at once, or open the shortcuts. */
class RemoteTileService : TileService() {
    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val device = requestParams.deviceConfiguration
        val layout = PrimaryLayout.Builder(device)
            .setPrimaryLabelTextContent(
                Text.Builder(this, getString(R.string.remote_title))
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(0xFFB2DFDB.toInt()))
                    .build(),
            )
            .setContent(
                Chip.Builder(this, opens(ID_DICTATE, dictate = true), device)
                    .setPrimaryLabelContent(getString(R.string.remote_dictate))
                    .build(),
            )
            .setPrimaryChipContent(
                CompactChip.Builder(
                    this,
                    getString(R.string.remote_shortcuts),
                    opens(ID_SHORTCUTS, dictate = false),
                    device,
                ).build(),
            )
            .build()
        return Ready(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
                .build(),
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        Ready(ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build())

    private fun opens(id: String, dictate: Boolean): ModifiersBuilders.Clickable {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(WearMainActivity::class.java.name)
            .addKeyToExtraMapping(WearMainActivity.EXTRA_DICTATE, ActionBuilders.booleanExtra(dictate))
            .build()
        return ModifiersBuilders.Clickable.Builder()
            .setId(id)
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity).build())
            .build()
    }

    /** Nothing here is slow, so every answer is ready at once. */
    private class Ready<T>(private val value: T) : ListenableFuture<T> {
        override fun cancel(mayInterruptIfRunning: Boolean) = false
        override fun isCancelled() = false
        override fun isDone() = true
        override fun get(): T = value
        override fun get(timeout: Long, unit: TimeUnit): T = value
        override fun addListener(listener: Runnable, executor: Executor) = executor.execute(listener)
    }

    private companion object {
        const val RESOURCES_VERSION = "1"
        const val ID_DICTATE = "dictate"
        const val ID_SHORTCUTS = "shortcuts"
    }
}
