package com.sza.knc.core.game

import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.core.CoreBuildInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameModelsAndSnapshotTest {

    @Test
    fun rcMode01_contrastAndFallbackWorkAcrossStorageNames() {
        assertTrue(GameMode.entries.contains(GameMode.CONTRAST))
        assertEquals(GameMode.CONTRAST, GameMode.fromStorageName("CONTRAST"))
        assertEquals(GameMode.CLASSIC, GameMode.fromStorageName("nope"))
        assertEquals(GameMode.CLASSIC, GameMode.fromStorageName(null))
    }

    @Test
    fun progressionMatchesPhoneAndWatchRulesAndRankKeyExcludesDifficulty() {
        assertEquals(8, GameLevelProgression.squareBoardSizeForLevel(1))
        assertEquals(9, GameLevelProgression.squareBoardSizeForLevel(3))
        assertEquals(20, GameLevelProgression.squareBoardSizeForLevel(50))
        assertEquals(7, GameLevelProgression.squareShadowCountForLevel(7))

        assertEquals(2, GameLevelProgression.roundShadowCountForLevel(1))
        assertEquals(3, GameLevelProgression.roundShadowCountForLevel(4))
        assertEquals(5, GameLevelProgression.roundShadowCountForLevel(20))
        assertEquals(GameDifficulty.EASY, GameLevelProgression.roundDifficultyForLevel(1))
        assertEquals(GameDifficulty.NORMAL, GameLevelProgression.roundDifficultyForLevel(4))
        assertEquals(GameDifficulty.HARD, GameLevelProgression.roundDifficultyForLevel(10))

        val squareLevel1 = GameLevelProgression.configFor(GameType.SQUARE_GROWING, levelNumber = 1, seed = 42L)
        val squareLevel1Hard = squareLevel1.copy(difficulty = GameDifficulty.HARD)
        assertEquals(squareLevel1.rankKey(), squareLevel1Hard.rankKey())
        assertEquals(GameRankKey(GameType.SQUARE_GROWING, "square_growing", CoreBuildInfo.RULES_VERSION), squareLevel1.rankKey())

        val watch9x9UnderSquare = GameLevelConfig(
            levelNumber = 1,
            width = 9,
            height = 9,
            shadowCount = 2,
            seed = 42L,
            gameType = GameType.SQUARE_GROWING
        )
        assertEquals("square_custom_9x9", watch9x9UnderSquare.boardConfigurationId())

        val roundStandard = GameLevelProgression.configFor(GameType.ROUND_FIXED, levelNumber = 5, seed = 7L)
        assertEquals("round_12x11", roundStandard.boardConfigurationId())
        val roundCompact = GameLevelProgression.configFor(GameType.ROUND_FIXED, levelNumber = 5, seed = 7L, roundCompact = true)
        assertEquals("round_10x9", roundCompact.boardConfigurationId())
    }

    @Test
    fun fromRowListStrictThrowsWhileLenientDegradesToFloor() {
        assertFailsWith<IllegalStateException> {
            GameBoard.fromRows("...", ".?.", "...")
        }
        val lenient = GameBoard.fromRowList(listOf("...", ".?.", "..."), lenient = true)
        assertEquals(GameCell.FLOOR, lenient.cellAt(GamePosition(1, 1)))
    }

    @Test
    fun snapshotRoundTripsSquareAndRoundBoardsWithVersionsAndRejectsCorruptInput() {
        val roundBoard = GameBoard.createRoundTemplate(
            GameBoard.ROUND_STANDARD_WIDTH,
            GameBoard.ROUND_STANDARD_HEIGHT
        )
        val original = GameLevelState(
            board = roundBoard,
            player = GameActor(GamePosition(5, 5)),
            enemies = listOf(
                GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(2, 2)),
                GameEnemy("shadow_1", GameEnemyType.SHADOW, GamePosition(6, 7))
            ),
            stats = GameStats(
                turns = 10,
                wallPushes = 2,
                levelsCompleted = 1,
                survivalStreak = 3,
                score = 150,
                highScore = 900
            ),
            config = GameLevelConfig(
                levelNumber = 2,
                difficulty = GameDifficulty.EASY,
                width = GameBoard.ROUND_STANDARD_WIDTH,
                height = GameBoard.ROUND_STANDARD_HEIGHT,
                shadowCount = 2,
                seed = 9999L,
                gameType = GameType.ROUND_FIXED
            ),
            status = GameStatus.PLAYING
        )

        val snapshot = GameStateSnapshot.fromLevelState(original, customBoard = true, updatedAtEpochMillis = 123456L)
        assertEquals(CoreBuildInfo.RULES_VERSION, snapshot.rulesVersion)
        assertEquals(ContentBuildInfo.CONTENT_VERSION, snapshot.contentVersion)

        val stored = snapshot.toStorage()
        val restored = GameStateSnapshot.fromStorage(stored)
        assertEquals(snapshot, restored)
        assertEquals(original, restored?.toLevelState())
        assertEquals(GameCell.VOID, restored?.board?.cellAt(GamePosition(0, 0)))

        assertNull(GameStateSnapshot.fromStorage(null))
        assertNull(GameStateSnapshot.fromStorage(stored.substringBeforeLast("\u001F")))
        val foreignSchema = stored.replaceFirst("1\u001F", "2\u001F")
        assertNull(GameStateSnapshot.fromStorage(foreignSchema))
    }

    @Test
    fun seedSourceUsesNonceAndGuideArrowFindsNearestManhattanExit() {
        val seedSource = GameSeedSource(clock = { 1000L })
        assertEquals(1000L + 104729L + 1L, seedSource.nextSeed(1))
        assertEquals(1000L + 2L * 104729L + 1L, seedSource.nextSeed(1))

        val board = GameBoard.fromRows(
            "E....",
            ".....",
            "...P.",
            "....E",
            "....."
        )
        val state = GameLevelState(
            board = board,
            player = GameActor(GamePosition(2, 3)),
            enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(0, 4)))
        )
        assertEquals(GamePosition(3, 4), GameGuideArrow.targetFor(state))
    }
}
