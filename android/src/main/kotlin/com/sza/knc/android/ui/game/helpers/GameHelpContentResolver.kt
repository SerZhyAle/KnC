package com.sza.knc.android.ui.game.helpers

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.sza.knc.content.ContentMods
import com.sza.knc.core.game.GameMode

data class GameHelpContent(
    val mode: GameMode,
    @StringRes val introRes: Int,
    @StringRes val rulesRes: Int,
    @DrawableRes val playerIconRes: Int,
    @StringRes val playerLabelRes: Int,
    @DrawableRes val kryvavitsaIconRes: Int,
    @StringRes val kryvavitsaLabelRes: Int,
    @DrawableRes val shadowIconRes: Int,
    @StringRes val shadowLabelRes: Int,
    @DrawableRes val exitIconRes: Int,
    @StringRes val exitLabelRes: Int,
    @DrawableRes val wallIconRes: Int,
    @StringRes val wallLabelRes: Int,
)

/**
 * Resolves skin-matched help text and legend resources from canonical :content descriptors,
 * falling back to Classic for null or unknown mode identifiers.
 */
object GameHelpContentResolver {

    fun resolve(rawModeName: String?): GameHelpContent =
        resolve(GameMode.fromStorageName(rawModeName))

    fun resolve(mode: GameMode): GameHelpContent {
        val mod = ContentMods.byGameMode(mode.name)
            ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
            ?: error("Canonical classic mod descriptor is missing.")
        val resolvedMode = GameMode.fromStorageName(mod.gameMode)

        return GameHelpContent(
            mode = resolvedMode,
            introRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.intro),
            rulesRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.rules),
            playerIconRes = ContentResourceResolver.drawableForAssetId(mod.assets.legendPlayer),
            playerLabelRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.legendPlayer),
            kryvavitsaIconRes = ContentResourceResolver.drawableForAssetId(mod.assets.legendKryvavitsa),
            kryvavitsaLabelRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.legendKryvavitsa),
            shadowIconRes = ContentResourceResolver.drawableForAssetId(mod.assets.legendShadow),
            shadowLabelRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.legendShadow),
            exitIconRes = ContentResourceResolver.drawableForAssetId(mod.assets.legendExit),
            exitLabelRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.legendExit),
            wallIconRes = ContentResourceResolver.drawableForAssetId(mod.assets.legendWall),
            wallLabelRes = ContentResourceResolver.stringForKey(mod.helpStringKeys.legendWall),
        )
    }
}
