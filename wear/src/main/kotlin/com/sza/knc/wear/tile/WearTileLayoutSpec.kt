package com.sza.knc.wear.tile

data class WearTileContentModel(
    val title: String,
    val actionLabel: String,
    val packageName: String,
    val activityClassName: String = WearTileLayoutSpec.ACTIVITY_CLASS_NAME,
    val iconResourceId: String = WearTileLayoutSpec.ICON_RESOURCE_ID,
    val clickId: String = WearTileLayoutSpec.CLICK_ID,
    val resourcesVersion: String = WearTileLayoutSpec.RESOURCES_VERSION,
)

/**
 * Pure layout specification for the single-destination KnC Wear OS launcher tile (W08).
 */
object WearTileLayoutSpec {
    const val ACTIVITY_CLASS_NAME = "com.sza.knc.wear.WearMainActivity"
    const val ICON_RESOURCE_ID = "knc_tile_icon"
    const val CLICK_ID = "open_knc_game"
    const val RESOURCES_VERSION = "knc-tile-v1"
    const val TILE_ICON_SIZE_DP = 36f
    const val PRIMARY_COLOR_ARGB = 0xFF1976D2.toInt()
    const val ON_PRIMARY_ARGB = 0xFFFFFFFF.toInt()
    const val SURFACE_TEXT_ARGB = 0xFFFFFFFF.toInt()

    fun buildModel(
        packageName: String,
        title: String,
        actionLabel: String,
    ): WearTileContentModel = WearTileContentModel(
        title = title,
        actionLabel = actionLabel,
        packageName = packageName,
    )
}
