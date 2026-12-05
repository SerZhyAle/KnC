package com.sza.knc.wear

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameCell
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStats
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.GameActor
import com.sza.knc.wear.data.WearGameSnapshotLoadResult
import com.sza.knc.wear.data.WearGameStateRepository
import com.sza.knc.wear.ui.common.WearScreenProfile
import com.sza.knc.wear.ui.game.WearGameViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeWearGameStateRepository(
    initialSnapshot: GameStateSnapshot? = null,
    initialMode: GameMode = GameMode.CLASSIC,
    initialGameType: GameType = GameType.ROUND_FIXED,
) : WearGameStateRepository {
    var storedSnapshot: GameStateSnapshot? = initialSnapshot
    var storedMode: GameMode = initialMode
    var storedGameType: GameType = initialGameType
    var corruptedReason: String? = null

    override suspend fun loadSnapshot(): WearGameSnapshotLoadResult = when {
        corruptedReason != null -> WearGameSnapshotLoadResult.Corrupted(corruptedReason!!)
        storedSnapshot != null -> WearGameSnapshotLoadResult.Valid(storedSnapshot!!)
        else -> WearGameSnapshotLoadResult.Missing
    }

    override suspend fun saveSnapshot(snapshot: GameStateSnapshot) {
        corruptedReason = null
        storedSnapshot = snapshot
    }

    override suspend fun clearSnapshot() {
        corruptedReason = null
        storedSnapshot = null
    }

    override suspend fun loadMode(): GameMode = storedMode

    override suspend fun saveMode(mode: GameMode) {
        storedMode = mode
    }

    override suspend fun loadPreferredGameType(): GameType = storedGameType

    override suspend fun savePreferredGameType(gameType: GameType) {
        storedGameType = gameType
    }
}

class WearGameViewModelTest {

    private val stamp = BuildStamp(
        appVersion = "2.61.2021.500",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    @Test
    fun firstStartUsesInitialScreenProfile() = runTest {
        for ((profile, expectedWidth, expectedHeight) in listOf(
            Triple(WearScreenProfile(true, 192), 10, 9),
            Triple(WearScreenProfile(false, 220), 9, 9),
        )) {
            val vm = WearGameViewModel(
                repository = FakeWearGameStateRepository(),
                buildStamp = stamp,
                seedSource = GameSeedSource { 1000L },
                initialScreenProfile = profile,
                autoLoad = false,
            )
            vm.restoreOrStart()
            assertEquals(expectedWidth, vm.uiState.value.level?.board?.width)
            assertEquals(expectedHeight, vm.uiState.value.level?.board?.height)
        }
    }

    @Test
    fun firstLaunchDefaultsToRoundFixedAndClassicWithVersionStamps() = runTest {
        val repo = FakeWearGameStateRepository()
        val vm = WearGameViewModel(
            repository = repo,
            buildStamp = stamp,
            seedSource = GameSeedSource { 1000L },
            clock = { 5000L },
            autoLoad = false,
        )
        vm.configureScreen(isRound = true, shorterEdgeDp = 227)
        vm.restoreOrStart()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(GameType.ROUND_FIXED, state.gameType)
        assertEquals(GameMode.CLASSIC, state.mode)
        assertNotNull(state.level)
        assertEquals(GameBoard.ROUND_STANDARD_WIDTH, state.level!!.board.width)
        assertEquals(1, repo.storedSnapshot?.rulesVersion)
        assertEquals(1, repo.storedSnapshot?.contentVersion)
        assertEquals(5000L, repo.storedSnapshot?.updatedAtEpochMillis)
    }

    @Test
    fun modeSelectionDoesNotResetActiveBoardOrStats() = runTest {
        val repo = FakeWearGameStateRepository()
        val vm = WearGameViewModel(
            repository = repo,
            buildStamp = stamp,
            seedSource = GameSeedSource { 2000L },
            clock = { 6000L },
            autoLoad = false,
        )
        vm.restoreOrStart()
        vm.skipTurnAndPersist()
        val before = vm.uiState.value

        vm.selectModeSuspend(GameMode.CONTRAST)
        val after = vm.uiState.value

        assertEquals(GameMode.CONTRAST, after.mode)
        assertEquals(GameMode.CONTRAST, repo.storedMode)
        assertEquals(before.level?.config?.seed, after.level?.config?.seed)
        assertEquals(before.stats.turns, after.stats.turns)
        assertEquals(before.stats.score, after.stats.score)
    }

    @Test
    fun autoAdvanceAndManualContinueNeverDoubleAdvance() = runTest {
        val wonState = GameLevelState(
            board = GameBoard.createRoundTemplate(12, 11).withCell(GamePosition(5, 5), GameCell.EXIT),
            player = GameActor(GamePosition(5, 5)),
            enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(2, 2))),
            stats = GameStats(turns = 3, levelsCompleted = 1, survivalStreak = 1, score = 970, highScore = 970),
            config = GameLevelConfig(levelNumber = 1, width = 12, height = 11, seed = 42L, gameType = GameType.ROUND_FIXED),
            status = GameStatus.LEVEL_WON,
        )
        val repo = FakeWearGameStateRepository(
            initialSnapshot = GameStateSnapshot.fromLevelState(wonState, rulesVersion = 1, contentVersion = 1),
        )
        val vm = WearGameViewModel(
            repository = repo,
            buildStamp = stamp,
            seedSource = GameSeedSource { 3000L },
            clock = { 7000L },
            autoLoad = false,
        )
        vm.restoreOrStart()
        assertEquals(GameStatus.LEVEL_WON, vm.uiState.value.status)

        vm.resolveOutcomeSuspend(GameStatus.LEVEL_WON, 1, 42L)
        assertEquals(2, vm.uiState.value.level?.config?.levelNumber)
        assertEquals(GameStatus.PLAYING, vm.uiState.value.status)

        // Late timer firing for level 1 must be ignored.
        vm.autoAdvanceIfUnchangedSuspend(expectedLevelNumber = 1, expectedSeed = 42L)
        assertEquals(2, vm.uiState.value.level?.config?.levelNumber)

        val secondRepo = FakeWearGameStateRepository(
            initialSnapshot = GameStateSnapshot.fromLevelState(wonState, rulesVersion = 1, contentVersion = 1),
        )
        val secondVm = WearGameViewModel(repository = secondRepo, buildStamp = stamp,
            seedSource = GameSeedSource { 3000L }, autoLoad = false)
        secondVm.restoreOrStart()
        secondVm.autoAdvanceIfUnchangedSuspend(1, 42L)
        val advanced = secondVm.uiState.value.level
        secondVm.resolveOutcomeSuspend(GameStatus.LEVEL_WON, 1, 42L)
        assertEquals(advanced, secondVm.uiState.value.level)
    }

    @Test
    fun confirmGameTypeChangeSwitchesToSquareGrowing() = runTest {
        val repo = FakeWearGameStateRepository()
        val vm = WearGameViewModel(
            repository = repo,
            buildStamp = stamp,
            seedSource = GameSeedSource { 4000L },
            clock = { 8000L },
            autoLoad = false,
        )
        vm.restoreOrStart()
        vm.confirmGameTypeChangeSuspend(GameType.SQUARE_GROWING)

        val state = vm.uiState.value
        assertEquals(GameType.SQUARE_GROWING, state.gameType)
        assertEquals(GameType.SQUARE_GROWING, repo.storedGameType)
        assertEquals(8, state.level?.board?.width)
        assertEquals(8, state.level?.board?.height)
    }

    @Test
    fun generationFailurePreservesPriorBoardWithoutDoublePenalty() = runTest {
        val baseSnapshot = GameStateSnapshot.fromLevelState(
            GameBoardGenerator().createInitialState(
                GameLevelConfig(levelNumber = 1, width = 12, height = 11, seed = 99L, gameType = GameType.ROUND_FIXED),
            ),
            rulesVersion = 1,
            contentVersion = 1,
        )
        val repo = FakeWearGameStateRepository(initialSnapshot = baseSnapshot)
        val vm = WearGameViewModel(
            repository = repo,
            buildStamp = stamp,
            generator = GameBoardGenerator(maxGenerationAttempts = 0),
            seedSource = GameSeedSource { 5000L },
            clock = { 9000L },
            autoLoad = false,
        )
        vm.restoreOrStart()
        val beforeScore = vm.uiState.value.stats.score
        val beforeSeed = vm.uiState.value.level?.config?.seed

        vm.restartLevelNowSuspend()

        assertTrue(vm.uiState.value.generationError)
        assertEquals(beforeScore, vm.uiState.value.stats.score)
        assertEquals(beforeSeed, vm.uiState.value.level?.config?.seed)

        // Move still works cleanly when playing and state persists.
        vm.moveAndPersist(GameDirection.LEFT)
    }
}
