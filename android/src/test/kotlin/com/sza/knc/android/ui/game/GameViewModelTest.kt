package com.sza.knc.android.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.sza.knc.android.data.GameSnapshotLoadResult
import com.sza.knc.android.data.GameStateRepository
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameActor
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDifficulty
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemy
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStats
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val buildStamp = BuildStamp(
        appVersion = "1.0",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun cleanStart_defaultsToSquareGrowingAndClassicWithVersionStamps() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val ready = vm.state.value as GameUiState.Ready
        assertEquals(GameType.SQUARE_GROWING, ready.gameType)
        assertEquals(GameMode.CLASSIC, ready.mode)
        assertEquals(1, ready.levelNumber)
        assertEquals(1, repo.savedSnapshot?.rulesVersion)
        assertEquals(1, repo.savedSnapshot?.contentVersion)
    }

    @Test
    fun skipTurnAndSetMode_keepRunIntactWhilePersistingPreferences() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val initialSeed = (vm.state.value as GameUiState.Ready).levelState.config.seed
        vm.skipTurn()
        advanceUntilIdle()

        val afterSkip = vm.state.value as GameUiState.Ready
        assertEquals(1, afterSkip.turns)
        val savesBeforeMode = repo.saveSnapshotCount

        vm.setMode(GameMode.KRYVAVITSA)
        advanceUntilIdle()

        val afterMode = vm.state.value as GameUiState.Ready
        assertEquals(GameMode.KRYVAVITSA, afterMode.mode)
        assertEquals(1, afterMode.turns)
        assertEquals(initialSeed, afterMode.levelState.config.seed)
        assertEquals(savesBeforeMode, repo.saveSnapshotCount)
        assertEquals(GameMode.KRYVAVITSA, repo.storedMode)
    }

    @Test
    fun selectGameType_switchesToRoundFixedAndPersists() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        vm.selectGameType(GameType.ROUND_FIXED)
        advanceUntilIdle()

        val ready = vm.state.value as GameUiState.Ready
        assertEquals(GameType.ROUND_FIXED, ready.gameType)
        assertEquals(GameBoard.ROUND_STANDARD_WIDTH, ready.levelState.board.width)
        assertEquals(GameType.ROUND_FIXED, repo.storedGameType)
    }

    @Test
    fun concurrentAdvanceLevel_advancesOnceWithSingleBonus() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(wonLevelOneState(), rulesVersion = 1, contentVersion = 1)
            )
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val healed = vm.state.value as GameUiState.Ready
        assertEquals(2, healed.levelNumber)
        assertEquals(1000, healed.score)

        // Load a playable level adjacent to exit, win it, then fire two concurrent advanceLevel calls.
        val nearExit = nearExitState(score = 500)
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(nearExit, rulesVersion = 1, contentVersion = 1))
        advanceUntilIdle()

        vm.move(GameDirection.RIGHT)
        advanceUntilIdle()
        val won = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.LEVEL_WON, won.levelState.status)
        assertEquals(1490, won.score)

        vm.advanceLevel()
        vm.advanceLevel()
        advanceUntilIdle()

        val advanced = vm.state.value as GameUiState.Ready
        assertEquals(2, advanced.levelNumber)
        assertEquals(1490, advanced.score)
        assertEquals(GameStatus.PLAYING, advanced.levelState.status)
    }

    @Test
    fun voluntaryRestart_appliesPenaltyOnceAndGeneratesFreshSeed() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(nearExitState(score = 700), rulesVersion = 1, contentVersion = 1)
            )
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val before = vm.state.value as GameUiState.Ready
        vm.restartCurrentLevel()
        advanceUntilIdle()

        val after = vm.state.value as GameUiState.Ready
        assertEquals(200, after.score)
        assertNotEquals(before.levelState.config.seed, after.levelState.config.seed)
        assertEquals(GameStatus.PLAYING, after.levelState.status)
    }

    @Test
    fun resumeFromSavedLoss_healsOnceToPlayableRetry() = runTest(testDispatcher) {
        val lostState = nearExitState(score = 600).copy(status = GameStatus.GAME_OVER)
        val repo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(lostState, rulesVersion = 1, contentVersion = 1)
            )
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val ready = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.PLAYING, ready.levelState.status)
        assertEquals(100, ready.score)
        assertEquals(1, ready.levelNumber)
    }

    @Test
    fun corruptedStorage_emitsErrorWithoutClearingModeOrGameType() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Corrupted("bad payload"),
            storedMode = GameMode.CONTRAST,
            storedGameType = GameType.ROUND_FIXED,
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val error = vm.state.value as GameUiState.Error
        assertEquals(GameMode.CONTRAST, error.mode)
        assertEquals(GameType.ROUND_FIXED, error.gameType)
        assertEquals(GameMode.CONTRAST, repo.storedMode)
        assertEquals(GameType.ROUND_FIXED, repo.storedGameType)
    }

    @Test
    fun loadFixtureSnapshot_validatesInvalidAndLargeCustomBoards() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val invalidBoard = GameBoard.fromRows(
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        )
        val invalidState = GameLevelState(
            board = invalidBoard,
            player = GameActor(GamePosition(1, 1)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(6, 6))),
            config = GameLevelConfig(width = 8, height = 8, seed = 42L),
        )
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(invalidState, customBoard = true))
        advanceUntilIdle()
        assertTrue(vm.state.value is GameUiState.InvalidBoard)

        val largeBoard = GameBoard.fromRowList(
            List(19) { row ->
                if (row == 0) "..................E" else "..................."
            }
        )
        val largeState = GameLevelState(
            board = largeBoard,
            player = GameActor(GamePosition(10, 10)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(18, 18))),
            config = GameLevelConfig(width = 19, height = 19, seed = 99L),
        )
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(largeState, customBoard = true))
        advanceUntilIdle()

        val ready = vm.state.value as GameUiState.Ready
        assertTrue(ready.unreadableBoardWarning)
        assertFalse(ready.levelState.board.width <= 18)
    }

    @Test
    fun blockedMoveAndBoardInstanceLifecycle_spendTurnAndPreserveInstanceUntilBoardChanges() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val cornerBoard = GameBoard.fromRows(
            ".......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        )
        val fixture = GameLevelState(
            board = cornerBoard,
            player = GameActor(GamePosition(0, 0)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(7, 7))),
            config = GameLevelConfig(levelNumber = 1, width = 8, height = 8, seed = 77L),
            status = GameStatus.PLAYING,
        )
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(fixture, rulesVersion = 1, contentVersion = 1))
        advanceUntilIdle()

        val initial = vm.state.value as GameUiState.Ready
        val initialInstanceId = initial.boardInstanceId
        assertTrue(initial.showIntroHint)

        // Moving UP at top edge is blocked for the player, yet still accepted as a turn that advances enemies.
        vm.move(GameDirection.UP)
        advanceUntilIdle()

        val afterBlockedMove = vm.state.value as GameUiState.Ready
        assertEquals(1, afterBlockedMove.turns)
        assertEquals(GamePosition(0, 0), afterBlockedMove.levelState.player.position)
        assertTrue(afterBlockedMove.turnMoves.any { it.actor == GameMoveActor.KRYVAVITSA })
        assertFalse(afterBlockedMove.showIntroHint)
        assertEquals(initialInstanceId, afterBlockedMove.boardInstanceId)

        // Skin change keeps both boardInstanceId and showIntroHint state intact.
        vm.setMode(GameMode.CONTRAST)
        advanceUntilIdle()
        val afterMode = vm.state.value as GameUiState.Ready
        assertEquals(initialInstanceId, afterMode.boardInstanceId)
        assertFalse(afterMode.showIntroHint)

        // Restarting or starting a new game allocates a new boardInstanceId and re-enables the intro hint.
        vm.restartCurrentLevel()
        advanceUntilIdle()
        val afterRestart = vm.state.value as GameUiState.Ready
        assertTrue(afterRestart.boardInstanceId > initialInstanceId)
        assertTrue(afterRestart.showIntroHint)

        vm.startNewGame()
        advanceUntilIdle()
        val afterNewGame = vm.state.value as GameUiState.Ready
        assertTrue(afterNewGame.boardInstanceId > afterRestart.boardInstanceId)
        assertTrue(afterNewGame.showIntroHint)
    }

    @Test
    fun scoredRunSequence_handlesVoluntaryRestartCaptureRetryNewGameAndTwoConsecutiveWins() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(nearExitState(score = 1200), rulesVersion = 1, contentVersion = 1)
            )
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val initial = vm.state.value as GameUiState.Ready
        val initialSeed = initial.levelState.config.seed
        vm.restartCurrentLevel()
        advanceUntilIdle()
        val afterVoluntary = vm.state.value as GameUiState.Ready
        assertEquals(700, afterVoluntary.score)
        assertNotEquals(initialSeed, afterVoluntary.levelState.config.seed)

        // Load a board with an enemy directly right of player, capture, and retry.
        val captureBoard = GameBoard.fromRows(
            ".......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        )
        val nearEnemy = GameLevelState(
            board = captureBoard,
            player = GameActor(GamePosition(0, 0)),
            enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(0, 1))),
            stats = GameStats(turns = 2, survivalStreak = 2, score = 700, highScore = 1200),
            config = GameLevelConfig(levelNumber = 2, width = 8, height = 8, seed = 88L),
            status = GameStatus.PLAYING,
        )
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(nearEnemy, rulesVersion = 1, contentVersion = 1))
        advanceUntilIdle()

        vm.move(GameDirection.RIGHT)
        advanceUntilIdle()
        val lost = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.GAME_OVER, lost.levelState.status)
        assertEquals(0, lost.levelState.stats.survivalStreak)
        assertEquals(690, lost.score)

        // Terminal controls cannot spend turns.
        val savesAtLoss = repo.saveSnapshotCount
        vm.move(GameDirection.LEFT)
        vm.skipTurn()
        advanceUntilIdle()
        val stillLost = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.GAME_OVER, stillLost.levelState.status)
        assertEquals(3, stillLost.turns)
        assertEquals(savesAtLoss, repo.saveSnapshotCount)

        vm.restartLevel()
        advanceUntilIdle()
        val afterLossRetry = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.PLAYING, afterLossRetry.levelState.status)
        assertEquals(190, afterLossRetry.score)
        assertEquals(2, afterLossRetry.levelNumber)
        assertNotEquals(88L, afterLossRetry.levelState.config.seed)

        // New game resets level, stats, and seed.
        vm.startNewGame()
        advanceUntilIdle()
        val fresh = vm.state.value as GameUiState.Ready
        assertEquals(1, fresh.levelNumber)
        assertEquals(0, fresh.score)
        assertEquals(0, fresh.turns)
        assertEquals(0, fresh.levelState.stats.survivalStreak)
        assertNotEquals(afterLossRetry.levelState.config.seed, fresh.levelState.config.seed)

        // Win two consecutive levels.
        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(nearExitState(score = 100), rulesVersion = 1, contentVersion = 1))
        advanceUntilIdle()
        vm.move(GameDirection.RIGHT)
        advanceUntilIdle()
        val won1 = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.LEVEL_WON, won1.levelState.status)
        assertEquals(1090, won1.score)
        assertEquals(1, won1.levelState.stats.survivalStreak)

        // Terminal move/skip while won does not spend turns or save.
        val savesAtWin = repo.saveSnapshotCount
        vm.move(GameDirection.LEFT)
        vm.skipTurn()
        advanceUntilIdle()
        assertEquals(savesAtWin, repo.saveSnapshotCount)
        assertEquals(2, (vm.state.value as GameUiState.Ready).turns)

        vm.advanceLevel(expectedBoardInstanceId = won1.boardInstanceId)
        advanceUntilIdle()
        val level2 = vm.state.value as GameUiState.Ready
        assertEquals(2, level2.levelNumber)
        assertEquals(GameStatus.PLAYING, level2.levelState.status)

        vm.loadFixtureSnapshot(
            GameStateSnapshot.fromLevelState(
                nearExitState(score = level2.score).copy(
                    config = GameLevelConfig(levelNumber = 2, width = 8, height = 8, seed = 202L),
                    stats = level2.levelState.stats,
                ),
                rulesVersion = 1,
                contentVersion = 1,
            )
        )
        advanceUntilIdle()
        vm.move(GameDirection.RIGHT)
        advanceUntilIdle()
        val won2 = vm.state.value as GameUiState.Ready
        assertEquals(GameStatus.LEVEL_WON, won2.levelState.status)
        assertEquals(2080, won2.score)
        assertEquals(2, won2.levelState.stats.survivalStreak)
        assertEquals(2080, won2.levelState.stats.highScore)

        vm.advanceLevel(expectedBoardInstanceId = won2.boardInstanceId)
        advanceUntilIdle()
        val level3 = vm.state.value as GameUiState.Ready
        assertEquals(3, level3.levelNumber)
        assertEquals(GameStatus.PLAYING, level3.levelState.status)
    }

    @Test
    fun staleTimedAdvance_isIgnoredAfterNewGameOrManualAdvance() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        vm.loadFixtureSnapshot(GameStateSnapshot.fromLevelState(nearExitState(score = 500), rulesVersion = 1, contentVersion = 1))
        advanceUntilIdle()
        vm.move(GameDirection.RIGHT)
        advanceUntilIdle()
        val won = vm.state.value as GameUiState.Ready
        val staleBoardId = won.boardInstanceId

        vm.startNewGame()
        advanceUntilIdle()
        val newRun = vm.state.value as GameUiState.Ready
        assertEquals(1, newRun.levelNumber)
        assertEquals(0, newRun.score)

        // Stale timer firing for the previous won board cannot affect the new run.
        vm.advanceLevel(expectedBoardInstanceId = staleBoardId)
        advanceUntilIdle()
        val afterStaleTimer = vm.state.value as GameUiState.Ready
        assertEquals(newRun.boardInstanceId, afterStaleTimer.boardInstanceId)
        assertEquals(1, afterStaleTimer.levelNumber)
        assertEquals(0, afterStaleTimer.score)
    }

    @Test
    fun resumeActiveAndTerminalRuns_preservesExactStateHealsOnceAndRecoversFromStorageIoError() = runTest(testDispatcher) {
        val activeBoard = GameBoard.createRoundTemplate(
            GameBoard.ROUND_STANDARD_WIDTH,
            GameBoard.ROUND_STANDARD_HEIGHT,
        ).withCell(GamePosition(1, 9), com.sza.knc.core.game.GameCell.EXIT)
        val activeState = GameLevelState(
            board = activeBoard,
            player = GameActor(GamePosition(5, 4)),
            enemies = listOf(
                GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(8, 8)),
                GameEnemy("s1", GameEnemyType.SHADOW, GamePosition(2, 3)),
            ),
            stats = GameStats(
                turns = 4,
                wallPushes = 1,
                levelsCompleted = 2,
                survivalStreak = 2,
                score = 2150,
                highScore = 2400,
            ),
            config = GameLevelConfig(
                levelNumber = 3,
                difficulty = GameDifficulty.EASY,
                width = GameBoard.ROUND_STANDARD_WIDTH,
                height = GameBoard.ROUND_STANDARD_HEIGHT,
                shadowCount = 2,
                seed = 777L,
                gameType = GameType.ROUND_FIXED,
            ),
            status = GameStatus.PLAYING,
        )
        val activeRepo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(activeState, rulesVersion = 1, contentVersion = 1)
            )
        )
        val activeVm = createViewModel(activeRepo)
        advanceUntilIdle()

        val resumed = activeVm.state.value as GameUiState.Ready
        assertEquals(777L, resumed.levelState.config.seed)
        assertEquals(GameType.ROUND_FIXED, resumed.gameType)
        assertEquals(activeBoard, resumed.levelState.board)
        assertEquals(GamePosition(5, 4), resumed.levelState.player.position)
        assertEquals(2, resumed.levelState.enemies.size)
        assertEquals(4, resumed.turns)
        assertEquals(2, resumed.levelState.stats.survivalStreak)
        assertEquals(2400, resumed.levelState.stats.highScore)
        assertFalse(resumed.showIntroHint)

        // Saved win heals once; re-resuming does not advance again.
        val winRepo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(wonLevelOneState(), rulesVersion = 1, contentVersion = 1)
            )
        )
        val winVm = createViewModel(winRepo)
        advanceUntilIdle()
        val healedWin = winVm.state.value as GameUiState.Ready
        assertEquals(2, healedWin.levelNumber)
        assertEquals(1000, healedWin.score)
        assertTrue(healedWin.showIntroHint)

        winVm.resumeGame()
        advanceUntilIdle()
        val reResumedWin = winVm.state.value as GameUiState.Ready
        assertEquals(2, reResumedWin.levelNumber)
        assertEquals(1000, reResumedWin.score)

        // Saved loss heals once; re-resuming does not penalize again.
        val lossRepo = FakeGameStateRepository(
            snapshotResult = GameSnapshotLoadResult.Valid(
                GameStateSnapshot.fromLevelState(nearExitState(score = 600).copy(status = GameStatus.GAME_OVER))
            )
        )
        val lossVm = createViewModel(lossRepo)
        advanceUntilIdle()
        val healedLoss = lossVm.state.value as GameUiState.Ready
        assertEquals(100, healedLoss.score)
        assertEquals(GameStatus.PLAYING, healedLoss.levelState.status)
        lossVm.resumeGame()
        advanceUntilIdle()
        assertEquals(100, (lossVm.state.value as GameUiState.Ready).score)

        // Rejected action (advanceLevel while PLAYING) cannot overwrite saved snapshot.
        val savesBeforeRejected = lossRepo.saveSnapshotCount
        lossVm.advanceLevel()
        advanceUntilIdle()
        assertEquals(savesBeforeRejected, lossRepo.saveSnapshotCount)

        // Storage IOException moves to Error without crashing and recovers via startNewGame().
        val ioRepo = FakeGameStateRepository(loadException = IOException("Disk read failure"))
        val ioVm = createViewModel(ioRepo)
        advanceUntilIdle()
        assertTrue(ioVm.state.value is GameUiState.Error)
        ioRepo.loadException = null
        ioVm.startNewGame()
        advanceUntilIdle()
        assertTrue(ioVm.state.value is GameUiState.Ready)
    }

    @Test
    fun rapidEntryResumeAndExitFlush_avoidDuplicateSnapshotsAndResumeExactRunAcrossEntries() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val persistenceScope = TestScope(testDispatcher)
        val firstEntryVm = createViewModel(repo, persistenceScope = persistenceScope)
        firstEntryVm.resumeGame()
        advanceUntilIdle()

        val initial = firstEntryVm.state.value as GameUiState.Ready
        assertEquals(1, repo.saveSnapshotCount)
        assertEquals(1, initial.levelNumber)

        firstEntryVm.skipTurn()
        advanceUntilIdle()
        val afterTurn = firstEntryVm.state.value as GameUiState.Ready
        assertEquals(1, afterTurn.turns)
        val savesAfterTurn = repo.saveSnapshotCount

        // Leaving root game checks persistence without writing duplicate snapshots.
        firstEntryVm.persistProgressIfNeeded()
        firstEntryVm.persistProgressIfNeeded()
        persistenceScope.advanceUntilIdle()
        assertEquals(savesAfterTurn, repo.saveSnapshotCount)

        // Re-entering from the other entry point restores the exact saved run without extra writes.
        val otherEntryVm = createViewModel(repo, persistenceScope = persistenceScope)
        advanceUntilIdle()
        val resumed = otherEntryVm.state.value as GameUiState.Ready
        assertEquals(afterTurn.levelState.config.seed, resumed.levelState.config.seed)
        assertEquals(afterTurn.turns, resumed.turns)
        assertEquals(afterTurn.score, resumed.score)
        assertEquals(afterTurn.levelState.player.position, resumed.levelState.player.position)
        assertEquals(savesAfterTurn, repo.saveSnapshotCount)
    }

    @Test
    fun leavingImmediatelyDuringSave_completesNonCancellableSnapshotWrite() = runTest(testDispatcher) {
        val repo = FakeGameStateRepository()
        val persistenceScope = TestScope(testDispatcher)
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                createViewModel(repo, persistenceScope = persistenceScope) as T
        }
        val vm = ViewModelProvider(store, factory)[GameViewModel::class.java]
        advanceUntilIdle()

        val gate = CompletableDeferred<Unit>()
        repo.saveGate = gate
        vm.skipTurn()
        runCurrent()

        // Simulate MainActivity.finish() clearing ViewModelStore while DataStore write is still in flight.
        vm.persistProgressIfNeeded()
        store.clear()
        gate.complete(Unit)
        advanceUntilIdle()
        persistenceScope.advanceUntilIdle()

        assertEquals(1, repo.savedSnapshot?.stats?.turns)
        assertEquals(2, repo.saveSnapshotCount)
    }

    private fun createViewModel(
        repo: FakeGameStateRepository,
        persistenceScope: CoroutineScope? = null,
    ): GameViewModel {
        var tick = 1000L
        return GameViewModel(
            repository = repo,
            boardGenerator = GameBoardGenerator(),
            rulesEngine = GameRulesEngine(),
            seedSource = GameSeedSource { tick += 10L; tick },
            buildStamp = buildStamp,
            clockMillis = { 123456L },
            persistenceScope = persistenceScope,
        )
    }

    private fun wonLevelOneState(): GameLevelState = GameLevelState(
        board = GameBoard.fromRows(
            ".......E",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        ),
        player = GameActor(GamePosition(0, 7)),
        enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(7, 0))),
        stats = GameStats(turns = 3, levelsCompleted = 1, survivalStreak = 1, score = 1000, highScore = 1000),
        config = GameLevelConfig(levelNumber = 1, difficulty = GameDifficulty.NORMAL, width = 8, height = 8, seed = 1L),
        status = GameStatus.LEVEL_WON,
    )

    private fun nearExitState(score: Int): GameLevelState = GameLevelState(
        board = GameBoard.fromRows(
            "......E.",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
            "........",
        ),
        player = GameActor(GamePosition(0, 5)),
        enemies = listOf(GameEnemy("k", GameEnemyType.KRYVAVITSA, GamePosition(7, 0))),
        stats = GameStats(turns = 1, score = score, highScore = score),
        config = GameLevelConfig(levelNumber = 1, difficulty = GameDifficulty.NORMAL, width = 8, height = 8, seed = 5L),
        status = GameStatus.PLAYING,
    )

    private class FakeGameStateRepository(
        private var snapshotResult: GameSnapshotLoadResult = GameSnapshotLoadResult.Missing,
        var storedMode: GameMode = GameMode.CLASSIC,
        var storedGameType: GameType = GameType.SQUARE_GROWING,
        var loadException: Throwable? = null,
    ) : GameStateRepository {
        var savedSnapshot: GameStateSnapshot? = null
        var saveSnapshotCount: Int = 0
        var saveGate: CompletableDeferred<Unit>? = null

        override suspend fun loadSnapshot(): GameSnapshotLoadResult {
            loadException?.let { throw it }
            return snapshotResult
        }

        override suspend fun saveSnapshot(snapshot: GameStateSnapshot) {
            saveGate?.await()
            savedSnapshot = snapshot
            snapshotResult = GameSnapshotLoadResult.Valid(snapshot)
            saveSnapshotCount += 1
        }

        override suspend fun clearSnapshot() {
            savedSnapshot = null
            snapshotResult = GameSnapshotLoadResult.Missing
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
}
