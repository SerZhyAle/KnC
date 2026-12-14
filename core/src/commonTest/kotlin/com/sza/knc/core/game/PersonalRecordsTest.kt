package com.sza.knc.core.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PersonalRecordsTest {

    @Test
    fun recordsSeparateBoardTypesSortAndCapTopRuns() {
        var store = PersonalRecordsStore()

        for (i in 1..12) {
            val outcome = store.recordFinishedRun(
                gameType = GameType.SQUARE_GROWING,
                run = PersonalRunRecord(
                    completedAtEpochMillis = 1_700_000_000_000L + i * 1_000L,
                    score = i * 100,
                    levelReached = i,
                    turns = 20 + i,
                    wallPushes = i,
                    shadowsCrushed = 2,
                    maxStreak = i - 1
                ),
                maxTopRuns = PersonalRecordsStore.DEFAULT_MAX_TOP_RUNS
            )
            store = outcome.store
            assertTrue(outcome.summary.isNewPersonalBest)
            assertEquals(i * 100, outcome.summary.bestScore)
        }

        val square = store.forGameType(GameType.SQUARE_GROWING)
        assertEquals(1200, square.bestScore)
        assertEquals(12, square.deepestLevel)
        assertEquals(11, square.longestStreak)
        assertEquals(12, square.totalGames)
        assertEquals(24, square.totalShadowsCrushed)
        assertEquals(10, square.topRuns.size)
        assertEquals(1200, square.topRuns.first().score)
        assertEquals(300, square.topRuns.last().score)

        assertTrue(store.forGameType(GameType.ROUND_FIXED).isEmpty)

        val lowerRun = store.recordFinishedRun(
            gameType = GameType.SQUARE_GROWING,
            run = PersonalRunRecord(
                completedAtEpochMillis = 1_700_000_999_000L,
                score = 500,
                levelReached = 3,
                turns = 15,
                wallPushes = 1,
                shadowsCrushed = 1,
                maxStreak = 2
            ),
            maxTopRuns = PersonalRecordsStore.WEAR_MAX_TOP_RUNS
        )
        assertFalse(lowerRun.summary.isNewPersonalBest)
        assertEquals(1200, lowerRun.summary.bestScore)
        assertEquals(5, lowerRun.store.forGameType(GameType.SQUARE_GROWING).topRuns.size)
    }

    @Test
    fun storageRoundTripAndCorruptionDetection() {
        val initial = PersonalRecordsStore()
            .recordFinishedRun(
                GameType.SQUARE_GROWING,
                PersonalRunRecord(1_734_048_000_000L, score = 1500, levelReached = 4, turns = 42, wallPushes = 6, shadowsCrushed = 3, maxStreak = 3)
            ).store
            .recordFinishedRun(
                GameType.ROUND_FIXED,
                PersonalRunRecord(1_734_134_400_000L, score = 950, levelReached = 2, turns = 18, wallPushes = 2, shadowsCrushed = 1, maxStreak = 1)
            ).store

        val encoded = initial.toStorage()
        val decoded = PersonalRecordsStore.fromStorage(encoded)
        val valid = assertIs<PersonalRecordsLoadResult.Valid>(decoded)
        assertEquals(initial, valid.store)

        assertIs<PersonalRecordsLoadResult.Missing>(PersonalRecordsStore.fromStorage(null))
        assertIs<PersonalRecordsLoadResult.Missing>(PersonalRecordsStore.fromStorage("   "))
        assertIs<PersonalRecordsLoadResult.Corrupted>(PersonalRecordsStore.fromStorage("corrupt-data"))
        assertIs<PersonalRecordsLoadResult.Corrupted>(PersonalRecordsStore.fromStorage("2\u001F0,0,0,0,0\u001E\u001F0,0,0,0,0\u001E"))
    }

    @Test
    fun bestScoreIsTheHighestScoreOfTheRunNotTheFinalOne() {
        val state = GameLevelState(
            board = GameBoard.fromRows("...", "...", "..."),
            player = GameActor(GamePosition(0, 0)),
            enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(2, 2))),
            stats = GameStats(turns = 11, levelsCompleted = 1, score = 970, highScore = 1000),
            config = GameLevelConfig(levelNumber = 2, width = 3, height = 3, shadowCount = 0)
        )
        val outcome = PersonalRecordsStore().recordFinishedRun(GameType.SQUARE_GROWING, state, completedAtEpochMillis = 0L)
        val section = outcome.store.forGameType(GameType.SQUARE_GROWING)

        assertTrue(outcome.summary.isNewPersonalBest)
        assertEquals(970, outcome.summary.score)
        assertEquals(1000, outcome.summary.bestScore)
        assertEquals(1000, section.bestScore)
        assertEquals(970, section.topRuns.single().score)
    }

    @Test
    fun migratesSnapshotHighScoreAndFormatsUtcDate() {
        val migrated = PersonalRecordsStore().migrateFromSnapshotHighScore(GameType.SQUARE_GROWING, 850)
        assertEquals(850, migrated.forGameType(GameType.SQUARE_GROWING).bestScore)
        assertEquals(850, migrated.liveBestScore(GameType.SQUARE_GROWING, currentScore = 200))
        assertEquals(1100, migrated.liveBestScore(GameType.SQUARE_GROWING, currentScore = 1100))
        assertEquals(0, migrated.forGameType(GameType.ROUND_FIXED).bestScore)

        assertEquals("-", PersonalRecordsStore.formatEpochDate(0L))
        assertEquals("1970-01-01", PersonalRecordsStore.formatEpochDate(1_000L))
        assertEquals("2024-12-13", PersonalRecordsStore.formatEpochDate(1_734_048_000_000L))
    }

    @Test
    fun snapshotDecodesLegacySixFieldStatsAndRoundTripsShadowsCrushed() {
        val board = GameBoard.fromRows("...", "...", "...")
        val state = GameLevelState(
            board = board,
            player = GameActor(GamePosition(0, 0)),
            enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(2, 2))),
            stats = GameStats(turns = 5, wallPushes = 2, levelsCompleted = 1, survivalStreak = 1, score = 1050, highScore = 1050, shadowsCrushed = 3),
            config = GameLevelConfig(levelNumber = 2, width = 3, height = 3, shadowCount = 0, seed = 7L)
        )
        val snapshot = GameStateSnapshot.fromLevelState(state, updatedAtEpochMillis = 42L)
        val stored = snapshot.toStorage()
        val restored = GameStateSnapshot.fromStorage(stored)
        assertNotNull(restored)
        assertEquals(3, restored.stats.shadowsCrushed)

        val parts = stored.split("\u001F").toMutableList()
        parts[10] = "5,2,1,1,1050,1050"
        val legacyRestored = GameStateSnapshot.fromStorage(parts.joinToString("\u001F"))
        assertNotNull(legacyRestored)
        assertEquals(0, legacyRestored.stats.shadowsCrushed)
        assertEquals(1050, legacyRestored.stats.highScore)
    }
}
