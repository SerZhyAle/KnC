package com.sza.knc.wear.ui.game

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameType
import com.sza.knc.wear.R

/**
 * Maps canonical string keys and SVG asset IDs from :content descriptors to generated R IDs.
 */
object WearContentResolver {

    @DrawableRes
    fun drawableForAssetId(assetId: String): Int = when (assetId) {
        "bg_game_ball_exit" -> ContentR.drawable.bg_game_ball_exit
        "bg_game_ball_kryvavitsa" -> ContentR.drawable.bg_game_ball_kryvavitsa
        "bg_game_ball_player" -> ContentR.drawable.bg_game_ball_player
        "bg_game_ball_shadow" -> ContentR.drawable.bg_game_ball_shadow
        "bg_game_ball_wall" -> ContentR.drawable.bg_game_ball_wall
        "bg_game_ball_wall_kryvavitsa" -> ContentR.drawable.bg_game_ball_wall_kryvavitsa
        "ic_app_game" -> ContentR.drawable.ic_app_game
        "ic_game_door" -> ContentR.drawable.ic_game_door
        "ic_game_fig_kryvavitsa" -> ContentR.drawable.ic_game_fig_kryvavitsa
        "ic_game_fig_monster" -> ContentR.drawable.ic_game_fig_monster
        "ic_game_fig_shadow" -> ContentR.drawable.ic_game_fig_shadow
        "ic_game_kryvavitsa" -> ContentR.drawable.ic_game_kryvavitsa
        "ic_widget_game_launch_accent" -> ContentR.drawable.ic_widget_game_launch_accent
        else -> error("Unknown canonical content drawable id: $assetId")
    }

    @StringRes
    fun stringForKey(key: String): Int = when (key) {
        "game_mode_classic" -> ContentR.string.game_mode_classic
        "game_mode_contrast" -> ContentR.string.game_mode_contrast
        "game_mode_kryvavitsa" -> ContentR.string.game_mode_kryvavitsa
        "game_mode_original_1999" -> ContentR.string.game_mode_original_1999
        "game_mode_windows_2003" -> ContentR.string.game_mode_windows_2003
        "game_mode_classic_hint" -> ContentR.string.game_mode_classic_hint
        "game_mode_contrast_hint" -> ContentR.string.game_mode_contrast_hint
        "game_mode_kryvavitsa_hint" -> ContentR.string.game_mode_kryvavitsa_hint
        "game_mode_original_1999_hint" -> ContentR.string.game_mode_original_1999_hint
        "game_mode_windows_2003_hint" -> ContentR.string.game_mode_windows_2003_hint
        "game_help_intro" -> ContentR.string.game_help_intro
        "game_help_intro_kryvavitsa" -> ContentR.string.game_help_intro_kryvavitsa
        "game_help_rules" -> ContentR.string.game_help_rules
        "game_help_rules_kryvavitsa" -> ContentR.string.game_help_rules_kryvavitsa
        "game_help_legend_player" -> ContentR.string.game_help_legend_player
        "game_help_legend_player_kryvavitsa" -> ContentR.string.game_help_legend_player_kryvavitsa
        "game_help_legend_kryvavitsa" -> ContentR.string.game_help_legend_kryvavitsa
        "game_help_legend_kryvavitsa_kryvavitsa" -> ContentR.string.game_help_legend_kryvavitsa_kryvavitsa
        "game_help_legend_shadow" -> ContentR.string.game_help_legend_shadow
        "game_help_legend_shadow_kryvavitsa" -> ContentR.string.game_help_legend_shadow_kryvavitsa
        "game_help_legend_exit" -> ContentR.string.game_help_legend_exit
        "game_help_legend_exit_kryvavitsa" -> ContentR.string.game_help_legend_exit_kryvavitsa
        "game_help_legend_wall" -> ContentR.string.game_help_legend_wall
        "game_help_legend_wall_kryvavitsa" -> ContentR.string.game_help_legend_wall_kryvavitsa
        else -> error("Unknown canonical content string key: $key")
    }

    @StringRes
    fun gameTypeLabelRes(gameType: GameType): Int = when (gameType) {
        GameType.ROUND_FIXED -> R.string.wear_game_type_round_fixed
        GameType.SQUARE_GROWING -> R.string.wear_game_type_square_growing
    }
}
