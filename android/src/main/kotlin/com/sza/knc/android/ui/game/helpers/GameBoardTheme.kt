package com.sza.knc.android.ui.game.helpers

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import com.sza.knc.content.ContentModDescriptor
import com.sza.knc.content.ContentMods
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
) {
    companion object {
        fun forMode(context: Context, mode: GameMode): GameBoardTheme {
            val descriptor = ContentMods.byGameMode(mode.name)
                ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
                ?: error("Canonical classic mod descriptor is missing.")
            return fromDescriptor(context, descriptor)
        }

        private fun fromDescriptor(context: Context, mod: ContentModDescriptor): GameBoardTheme {
            val theme = mod.theme
            val assets = mod.assets
            val exitColor = Color.parseColor(theme.exitColor)
            return GameBoardTheme(
                floorColor = Color.parseColor(theme.floorColor),
                wallColor = Color.parseColor(theme.wallColor),
                exitColor = exitColor,
                playerColor = Color.parseColor(theme.playerColor),
                kryvavitsaColor = Color.parseColor(theme.kryvavitsaColor),
                shadowColor = Color.parseColor(theme.shadowColor),
                stomp = theme.stompAnimation,
                playerDrawable = assets.player?.let { loadDrawable(context, it) },
                kryvavitsaDrawable = assets.kryvavitsa?.let { loadDrawable(context, it) },
                shadowDrawable = assets.shadow?.let { loadDrawable(context, it) },
                doorDrawable = assets.exit?.let { loadDrawable(context, it) },
                filledActors = theme.filledActors,
                filledExitColor = if (theme.filledActors && assets.exit == null) exitColor else null,
                steppedMove = theme.steppedMove,
            )
        }

        private fun loadDrawable(context: Context, assetId: String): Drawable? =
            AppCompatResources.getDrawable(context, ContentResourceResolver.drawableForAssetId(assetId))
    }
}
