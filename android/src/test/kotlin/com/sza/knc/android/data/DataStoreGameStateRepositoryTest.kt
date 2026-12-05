package com.sza.knc.android.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sza.knc.core.game.GameActor
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameDifficulty
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStats
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataStoreGameStateRepositoryTest {

    @Test
    fun missingPreferences_defaultsToMissingClassicAndSquareGrowing() = runBlocking {
        val repo = DataStoreGameStateRepository(InMemoryDataStore())

        assertEquals(GameSnapshotLoadResult.Missing, repo.loadSnapshot())
        assertEquals(GameMode.CLASSIC, repo.loadMode())
        assertEquals(GameType.SQUARE_GROWING, repo.loadPreferredGameType())
    }

    @Test
    fun saveAndLoad_preservesExactSnapshotVersionsGameTypeAndMode() = runBlocking {
        val store = InMemoryDataStore()
        val repo = DataStoreGameStateRepository(store)
        val board = GameBoard.createRoundTemplate(
            GameBoard.ROUND_STANDARD_WIDTH,
            GameBoard.ROUND_STANDARD_HEIGHT,
        ).withCell(GamePosition(1, 9), com.sza.knc.core.game.GameCell.EXIT)
        val state = GameLevelState(
            board = board,
            player = GameActor(GamePosition(5, 5)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(7, 7))),
            stats = GameStats(
                turns = 5,
                wallPushes = 2,
                levelsCompleted = 1,
                survivalStreak = 1,
                score = 1350,
                highScore = 1500,
            ),
            config = GameLevelConfig(
                levelNumber = 2,
                difficulty = GameDifficulty.EASY,
                width = GameBoard.ROUND_STANDARD_WIDTH,
                height = GameBoard.ROUND_STANDARD_HEIGHT,
                shadowCount = 2,
                seed = 987654L,
                gameType = GameType.ROUND_FIXED,
            ),
            status = GameStatus.PLAYING,
        )
        val snapshot = GameStateSnapshot.fromLevelState(
            state = state,
            updatedAtEpochMillis = 424242L,
            rulesVersion = 7,
            contentVersion = 3,
        )

        repo.saveMode(GameMode.KRYVAVITSA)
        repo.savePreferredGameType(GameType.ROUND_FIXED)
        repo.saveSnapshot(snapshot)

        val loaded = repo.loadSnapshot() as GameSnapshotLoadResult.Valid
        assertEquals(7, loaded.snapshot.rulesVersion)
        assertEquals(3, loaded.snapshot.contentVersion)
        assertEquals(GameType.ROUND_FIXED, loaded.snapshot.config.gameType)
        assertEquals(987654L, loaded.snapshot.config.seed)
        assertEquals(1500, loaded.snapshot.stats.highScore)
        assertEquals(GameMode.KRYVAVITSA, repo.loadMode())
        assertEquals(GameType.ROUND_FIXED, repo.loadPreferredGameType())
    }

    @Test
    fun unknownModeAndGameType_fallBackToClassicAndSquareGrowing() = runBlocking {
        val store = InMemoryDataStore(
            mutablePreferencesOf(
                DataStoreGameStateRepository.KEY_GAME_MODE to "UNKNOWN_SKIN",
                DataStoreGameStateRepository.KEY_GAME_TYPE to "UNKNOWN_TYPE",
            )
        )
        val repo = DataStoreGameStateRepository(store)

        assertEquals(GameMode.CLASSIC, repo.loadMode())
        assertEquals(GameType.SQUARE_GROWING, repo.loadPreferredGameType())
    }

    @Test
    fun corruptedAndStructurallyInvalidSnapshots_returnCorruptedWithoutClearingPreferences() = runBlocking {
        val unrelatedKey = stringPreferencesKey("unrelated_pref")
        val malformedStore = InMemoryDataStore(
            mutablePreferencesOf(
                DataStoreGameStateRepository.KEY_GAME_STATE to "not-a-valid-snapshot",
                DataStoreGameStateRepository.KEY_GAME_MODE to GameMode.CONTRAST.name,
                DataStoreGameStateRepository.KEY_GAME_TYPE to GameType.ROUND_FIXED.name,
                unrelatedKey to "keep-me",
            )
        )
        val malformedRepo = DataStoreGameStateRepository(malformedStore)

        assertTrue(malformedRepo.loadSnapshot() is GameSnapshotLoadResult.Corrupted)
        assertEquals(GameMode.CONTRAST, malformedRepo.loadMode())
        assertEquals(GameType.ROUND_FIXED, malformedRepo.loadPreferredGameType())
        assertEquals("keep-me", malformedStore.data.first()[unrelatedKey])

        // Structurally inconsistent snapshot (level mismatch with config.levelNumber) is also rejected.
        val validSnapshot = GameStateSnapshot.fromLevelState(
            GameLevelState(
                board = GameBoard.fromRows(".......E", "........", "........", "........", "........", "........", "........", "........"),
                player = GameActor(GamePosition(0, 0)),
                enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(7, 7))),
                config = GameLevelConfig(levelNumber = 1, width = 8, height = 8, seed = 1L),
            )
        )
        val inconsistent = validSnapshot.copy(level = 4)
        val inconsistentStore = InMemoryDataStore(
            mutablePreferencesOf(
                DataStoreGameStateRepository.KEY_GAME_STATE to inconsistent.toStorage(),
                DataStoreGameStateRepository.KEY_GAME_MODE to GameMode.KRYVAVITSA.name,
            )
        )
        val inconsistentRepo = DataStoreGameStateRepository(inconsistentStore)
        assertTrue(inconsistentRepo.loadSnapshot() is GameSnapshotLoadResult.Corrupted)
        assertEquals(GameMode.KRYVAVITSA, inconsistentRepo.loadMode())
    }

    private class InMemoryDataStore(
        initial: Preferences = emptyPreferences(),
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(initial)
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }
}
