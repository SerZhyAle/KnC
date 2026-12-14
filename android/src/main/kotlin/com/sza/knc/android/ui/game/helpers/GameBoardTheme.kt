package com.sza.knc.android.ui.game.helpers

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import com.sza.knc.content.ContentModDescriptor
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.loadBitmaps
import com.sza.knc.core.game.GameMode

/**
 * Presentation-only board theme resolved directly from canonical [ContentMods] descriptors.
 */
class GameBoardTheme private constructor(
    val floorColor: Int,
    val wallColor: Int,
    val exitColor: Int,
    val playerColor: Int,
    val kryvavitsaColor: Int,
    val shadowColor: Int,
    val stomp: Boolean,
    val playerDrawable: Drawable?,
    val kryvavitsaDrawable: Drawable?,
    val shadowDrawable: Drawable?,
    val doorDrawable: Drawable?,
    val filledActors: Boolean,
    val filledExitColor: Int?,
    val steppedMove: Boolean,
    val historical: HistoricalArtwork?,
    val historicalSprites: Map<String, BitmapDrawable>,
) {
    companion object {
        fun forMode(context: Context, mode: GameMode): GameBoardTheme {
            val descriptor = ContentMods.byGameMode(mode.name)
                ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
                ?: error("Canonical classic mod descriptor is missing.")
            val artwork = HistoricalArtwork.forMode(mode.name)
            val frames = artwork?.loadBitmaps(context.resources)
            return fromDescriptor(context, descriptor, artwork?.takeIf { frames != null }, frames.orEmpty().mapValues {
                BitmapDrawable(context.resources, it.value).apply { isFilterBitmap = false }
            })
        }

        private fun fromDescriptor(
            context: Context,
            mod: ContentModDescriptor,
            artwork: HistoricalArtwork?,
            frames: Map<String, BitmapDrawable>,
        ): GameBoardTheme {
            val theme = mod.theme
            val assets = mod.assets
            val exitColor = Color.parseColor(theme.exitColor)
            return GameBoardTheme(
                floorColor = Color.parseColor(artwork?.floorColor ?: theme.floorColor),
                wallColor = Color.parseColor(theme.wallColor),
                exitColor = exitColor,
                playerColor = Color.parseColor(theme.playerColor),
                kryvavitsaColor = Color.parseColor(theme.kryvavitsaColor),
                shadowColor = Color.parseColor(theme.shadowColor),
                stomp = theme.stompAnimation,
                playerDrawable = artwork?.let { frames[it.player] } ?: assets.player?.let { loadDrawable(context, it) },
                kryvavitsaDrawable = artwork?.let { frames[it.kryvavitsa] } ?: assets.kryvavitsa?.let { loadDrawable(context, it) },
                shadowDrawable = assets.shadow?.let { loadDrawable(context, it) },
                doorDrawable = artwork?.let { frames[it.exit] } ?: assets.exit?.let { loadDrawable(context, it) },
                filledActors = theme.filledActors,
                filledExitColor = if (theme.filledActors && assets.exit == null) exitColor else null,
                steppedMove = theme.steppedMove,
                historical = artwork,
                historicalSprites = frames,
            )
        }

        private fun loadDrawable(context: Context, assetId: String): Drawable? =
            AppCompatResources.getDrawable(context, ContentResourceResolver.drawableForAssetId(assetId))
    }
}
