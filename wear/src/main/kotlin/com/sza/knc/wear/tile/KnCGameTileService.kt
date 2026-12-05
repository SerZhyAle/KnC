package com.sza.knc.wear.tile

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.Button
import androidx.wear.protolayout.material.ButtonColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.sza.knc.content.R as ContentR
import com.sza.knc.wear.R

/**
 * Standalone single-destination Wear OS Tile launching WearMainActivity directly into the active
 * or fresh game session without a companion phone or multi-app host grid (W08).
 */
class KnCGameTileService : TileService() {

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = CallbackToFutureAdapter.getFuture { completer ->
        val model = WearTileLayoutSpec.buildModel(
            packageName = packageName,
            title = getString(ContentR.string.game_widget_label),
            actionLabel = getString(R.string.wear_tile_play_action),
        )
        val layoutElement = buildTileLayout(model, requestParams.deviceConfiguration)
        val timeline = TimelineBuilders.Timeline.fromLayoutElement(layoutElement)
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(model.resourcesVersion)
            .setTileTimeline(timeline)
            .build()
        completer.set(tile)
        "KnCGameTileService.onTileRequest"
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = CallbackToFutureAdapter.getFuture { completer ->
        val resources = ResourceBuilders.Resources.Builder()
            .setVersion(WearTileLayoutSpec.RESOURCES_VERSION)
            .addIdToImageMapping(
                WearTileLayoutSpec.ICON_RESOURCE_ID,
                ResourceBuilders.ImageResource.Builder()
                    .setAndroidResourceByResId(
                        ResourceBuilders.AndroidImageResourceByResId.Builder()
                            .setResourceId(ContentR.drawable.ic_app_game)
                            .build(),
                    )
                    .build(),
            )
            .build()
        completer.set(resources)
        "KnCGameTileService.onTileResourcesRequest"
    }

    private fun buildTileLayout(
        model: WearTileContentModel,
        deviceParameters: DeviceParametersBuilders.DeviceParameters,
    ): LayoutElementBuilders.LayoutElement {
        val launchAction = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(model.packageName)
                    .setClassName(model.activityClassName)
                    .build(),
            )
            .build()

        val clickable = ModifiersBuilders.Clickable.Builder()
            .setOnClick(launchAction)
            .setId(model.clickId)
            .build()

        val title = Text.Builder(this, model.title)
            .setTypography(Typography.TYPOGRAPHY_TITLE3)
            .setColor(ColorBuilders.argb(WearTileLayoutSpec.SURFACE_TEXT_ARGB))
            .setMaxLines(1)
            .build()

        val iconButton = Button.Builder(this, clickable)
            .setButtonColors(
                ButtonColors(
                    WearTileLayoutSpec.PRIMARY_COLOR_ARGB,
                    WearTileLayoutSpec.ON_PRIMARY_ARGB,
                ),
            )
            .setIconContent(
                model.iconResourceId,
                DimensionBuilders.dp(WearTileLayoutSpec.TILE_ICON_SIZE_DP),
            )
            .setContentDescription(model.title)
            .build()

        val chip = CompactChip.Builder(
            this,
            model.actionLabel,
            clickable,
            deviceParameters,
        )
            .setContentDescription(model.actionLabel)
            .build()

        return PrimaryLayout.Builder(deviceParameters)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(title)
            .setContent(iconButton)
            .setPrimaryChipContent(chip)
            .build()
    }
}
