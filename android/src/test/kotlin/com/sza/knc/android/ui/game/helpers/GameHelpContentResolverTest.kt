package com.sza.knc.android.ui.game.helpers

import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode
import org.junit.Assert.assertEquals
import org.junit.Test

class GameHelpContentResolverTest {

    @Test
    fun resolve_mapsClassicKryvavitsaAndContrastToCanonicalResources() {
        val classic = GameHelpContentResolver.resolve(GameMode.CLASSIC)
        assertEquals(GameMode.CLASSIC, classic.mode)
        assertEquals(ContentR.string.game_help_intro, classic.introRes)
        assertEquals(ContentR.string.game_help_rules, classic.rulesRes)
        assertEquals(ContentR.drawable.bg_game_ball_player, classic.playerIconRes)
        assertEquals(ContentR.string.game_help_legend_player, classic.playerLabelRes)
        assertEquals(ContentR.drawable.bg_game_ball_kryvavitsa, classic.kryvavitsaIconRes)
        assertEquals(ContentR.string.game_help_legend_kryvavitsa, classic.kryvavitsaLabelRes)
        assertEquals(ContentR.drawable.bg_game_ball_shadow, classic.shadowIconRes)
        assertEquals(ContentR.string.game_help_legend_shadow, classic.shadowLabelRes)
        assertEquals(ContentR.drawable.bg_game_ball_exit, classic.exitIconRes)
        assertEquals(ContentR.string.game_help_legend_exit, classic.exitLabelRes)
        assertEquals(ContentR.drawable.bg_game_ball_wall, classic.wallIconRes)
        assertEquals(ContentR.string.game_help_legend_wall, classic.wallLabelRes)

        val kryvavitsa = GameHelpContentResolver.resolve(GameMode.KRYVAVITSA)
        assertEquals(GameMode.KRYVAVITSA, kryvavitsa.mode)
        assertEquals(ContentR.string.game_help_intro_kryvavitsa, kryvavitsa.introRes)
        assertEquals(ContentR.string.game_help_rules_kryvavitsa, kryvavitsa.rulesRes)
        assertEquals(ContentR.drawable.ic_game_fig_monster, kryvavitsa.playerIconRes)
        assertEquals(ContentR.string.game_help_legend_player_kryvavitsa, kryvavitsa.playerLabelRes)
        assertEquals(ContentR.drawable.ic_game_fig_kryvavitsa, kryvavitsa.kryvavitsaIconRes)
        assertEquals(ContentR.string.game_help_legend_kryvavitsa_kryvavitsa, kryvavitsa.kryvavitsaLabelRes)
        assertEquals(ContentR.drawable.ic_game_fig_shadow, kryvavitsa.shadowIconRes)
        assertEquals(ContentR.string.game_help_legend_shadow_kryvavitsa, kryvavitsa.shadowLabelRes)
        assertEquals(ContentR.drawable.ic_game_door, kryvavitsa.exitIconRes)
        assertEquals(ContentR.string.game_help_legend_exit_kryvavitsa, kryvavitsa.exitLabelRes)
        assertEquals(ContentR.drawable.bg_game_ball_wall_kryvavitsa, kryvavitsa.wallIconRes)
        assertEquals(ContentR.string.game_help_legend_wall_kryvavitsa, kryvavitsa.wallLabelRes)

        val contrast = GameHelpContentResolver.resolve(GameMode.CONTRAST)
        assertEquals(GameMode.CONTRAST, contrast.mode)
        assertEquals(classic.introRes, contrast.introRes)
        assertEquals(classic.rulesRes, contrast.rulesRes)
        assertEquals(classic.playerIconRes, contrast.playerIconRes)
        assertEquals(classic.exitIconRes, contrast.exitIconRes)
        assertEquals(classic.wallIconRes, contrast.wallIconRes)

        // Every skin has its own ContentMods entry, except the historical ones: those carry artwork
        // of their own and read the Classic texts.
        val historical = GameMode.entries.filter { HistoricalArtwork.forMode(it.name) != null }
        assertEquals(listOf(GameMode.ORIGINAL_1999, GameMode.WINDOWS_2003), historical)
        historical.forEach { mode -> assertEquals(classic, GameHelpContentResolver.resolve(mode)) }
        (GameMode.entries - historical.toSet()).forEach { mode ->
            val mod = requireNotNull(ContentMods.byGameMode(mode.name))
            assertEquals(mode.name, mod.gameMode)
            assertEquals(ContentResourceResolver.stringForKey(mod.helpStringKeys.intro), GameHelpContentResolver.resolve(mode).introRes)
            assertEquals(ContentResourceResolver.drawableForAssetId(mod.assets.legendWall), GameHelpContentResolver.resolve(mode).wallIconRes)
        }
    }

    @Test
    fun resolve_fallsBackToClassicForNullAndUnknownModes() {
        val classic = GameHelpContentResolver.resolve(GameMode.CLASSIC)
        assertEquals(classic, GameHelpContentResolver.resolve(rawModeName = null))
        assertEquals(classic, GameHelpContentResolver.resolve(rawModeName = "UNKNOWN_SKIN"))
        assertEquals(GameHelpContentResolver.resolve(GameMode.KRYVAVITSA), GameHelpContentResolver.resolve("KRYVAVITSA"))
    }
}
