package com.sza.knc.android.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sza.knc.android.data.GameSnapshotLoadResult
import com.sza.knc.android.data.GameStateRepository
import com.sza.knc.android.util.KncLogger
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.GameFeedback
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameEvent
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameTurnResult
import com.sza.knc.core.game.feedback
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardClientOutcome
import com.sza.knc.core.leaderboard.LeaderboardMoveAction
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardPanelState
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.MemoryLeaderboardGuestStorage
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import com.sza.knc.core.leaderboard.directionToLeaderboardAction
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private data class PersistedRunFingerprint(
    val boardInstanceId: Long,
    val levelNumber: Int,
    val turns: Int,
    val score: Int,
    val status: GameStatus,
    val seed: Long,
    val gameType: GameType,
    val customBoard: Boolean,
)

class GameViewModel(
    private val repository: GameStateRepository,
    private val boardGenerator: GameBoardGenerator,
    private val rulesEngine: GameRulesEngine,
    private val seedSource: GameSeedSource,
    private val buildStamp: BuildStamp,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val persistenceScope: CoroutineScope? = null,
    private val leaderboardClient: LeaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(enabled = false, baseUrl = "", edition = "android"),
        guestStorage = MemoryLeaderboardGuestStorage(),
        transport = NoOpLeaderboardHttpTransport,
        idGenerator = { "disabled" },
    ),
) : ViewModel() {

    private val _state = MutableStateFlow<GameUiState>(GameUiState.Loading)
    val state: StateFlow<GameUiState> = _state.asStateFlow()

    /** Sound and haptics of the turn just played; a turn nobody is watching is dropped, never replayed. */
    private val _turnFeedback = MutableSharedFlow<GameFeedback>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val turnFeedback: SharedFlow<GameFeedback> = _turnFeedback.asSharedFlow()

    private val _personalRecords = MutableStateFlow(PersonalRecordsStore())
    val personalRecords: StateFlow<PersonalRecordsStore> = _personalRecords.asStateFlow()

    val isLeaderboardEnabled: Boolean
        get() = leaderboardClient.config.isActive

    private val _leaderboardState = MutableStateFlow(
        LeaderboardPanelState(
            enabled = isLeaderboardEnabled,
            rulesVersion = buildStamp.rulesVersion,
            status = if (isLeaderboardEnabled) LeaderboardPanelLoadStatus.IDLE else LeaderboardPanelLoadStatus.DISABLED,
            guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
        )
    )
    val leaderboardState: StateFlow<LeaderboardPanelState> = _leaderboardState.asStateFlow()

    private val leaderboardTracker = LeaderboardRunTracker(
        client = leaderboardClient,
        rulesVersion = buildStamp.rulesVersion,
        contentVersion = buildStamp.contentVersion,
        rulesContentHash = ContentBuildInfo.RULES_CONTENT_HASH,
        onFeedback = { feedback ->
            _leaderboardState.value = _leaderboardState.value.copy(
                lastSubmission = feedback,
                guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym ?: _leaderboardState.value.guestPseudonym,
            )
        },
    )

    private val stateMutex = Mutex()
    private var currentMode: GameMode = GameMode.CLASSIC
    private var currentGameType: GameType = GameType.SQUARE_GROWING
    private var nextBoardInstanceId: Long = 0L
    private var runMaxStreak: Int = 0
    private var recordsResetNoticePending: Boolean = false
    @Volatile
    private var lastPersistedFingerprint: PersistedRunFingerprint? = null

    init {
        resumeGame()
    }

    fun resumeGame() {
        launchGuarded("resumeGame") {
            stateMutex.withLock {
                _state.value = GameUiState.Loading
                currentMode = repository.loadMode()
                currentGameType = repository.loadPreferredGameType()
                loadPersonalRecordsLocked()

                when (val loaded = repository.loadSnapshot()) {
                    GameSnapshotLoadResult.Missing -> {
                        runMaxStreak = 0
                        val initial = boardGenerator.createInitialState(levelConfigFor(currentGameType, levelNumber = 1))
                        publishAndPersistLocked(newReadyState(initial))
                        leaderboardTracker.onRunStarted(initial, customBoard = false)
                    }
                    is GameSnapshotLoadResult.Corrupted -> {
                        runMaxStreak = 0
                        leaderboardTracker.onRunInvalidated()
                        _state.value = GameUiState.Error(
                            message = loaded.reason,
                            mode = currentMode,
                            gameType = currentGameType,
                        )
                    }
                    is GameSnapshotLoadResult.Valid -> {
                        migrateSnapshotHighScoreLocked(loaded.snapshot)
                        runMaxStreak = loaded.snapshot.stats.survivalStreak
                        leaderboardTracker.onRestoredRun()
                        restoreValidSnapshotLocked(loaded.snapshot)
                    }
                }
            }
        }
    }

    fun startNewGame(gameType: GameType = currentGameType) {
        launchGuarded("startNewGame") {
            stateMutex.withLock {
                val previousSeed = (_state.value as? GameUiState.Ready)?.levelState?.config?.seed
                currentGameType = gameType
                runMaxStreak = 0
                withContext(NonCancellable) {
                    repository.savePreferredGameType(gameType)
                }
                val initial = boardGenerator.createInitialState(
                    levelConfigFor(gameType, levelNumber = 1, previousSeed = previousSeed)
                )
                publishAndPersistLocked(newReadyState(initial))
                leaderboardTracker.onRunStarted(initial, customBoard = false)
            }
        }
    }

    fun selectGameType(gameType: GameType) {
        launchGuarded("selectGameType") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready
                if (gameType == currentGameType && ready != null) return@withLock
                currentGameType = gameType
                runMaxStreak = 0
                withContext(NonCancellable) {
                    repository.savePreferredGameType(gameType)
                }
                val initial = boardGenerator.createInitialState(
                    levelConfigFor(gameType, levelNumber = 1, previousSeed = ready?.levelState?.config?.seed)
                )
                publishAndPersistLocked(newReadyState(initial))
                leaderboardTracker.onRunStarted(initial, customBoard = false)
            }
        }
    }

    // Visual skins never reset or persist the level snapshot.
    fun setMode(mode: GameMode) {
        launchGuarded("setMode") {
            stateMutex.withLock {
                if (mode == currentMode) return@withLock
                currentMode = mode
                withContext(NonCancellable) {
                    repository.saveMode(mode)
                }
                _state.value = when (val current = _state.value) {
                    GameUiState.Loading -> current
                    is GameUiState.Ready -> current.copy(mode = mode, turnMoves = emptyList())
                    is GameUiState.InvalidBoard -> current.copy(mode = mode)
                    is GameUiState.Error -> current.copy(mode = mode)
                }
            }
        }
    }

    /**
     * Ensures the active run is persisted when leaving or backgrounding the root activity
     * without writing duplicate snapshots when the current state is already saved.
     */
    fun persistProgressIfNeeded() {
        val ready = _state.value as? GameUiState.Ready ?: return
        if (lastPersistedFingerprint == fingerprintOf(ready)) return
        val scope = persistenceScope ?: viewModelScope
        scope.launch {
            try {
                stateMutex.withLock {
                    val current = _state.value as? GameUiState.Ready ?: return@withLock
                    if (lastPersistedFingerprint == fingerprintOf(current)) return@withLock
                    persistReadyLocked(current)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IOException) {
                KncLogger.e(TAG, "GameViewModel storage I/O failure during persistProgressIfNeeded", exception)
            } catch (exception: RuntimeException) {
                KncLogger.e(TAG, "GameViewModel failure during persistProgressIfNeeded", exception)
            }
        }
    }

    fun restartLevel() {
        launchGuarded("restartLevel") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready ?: return@withLock
                if (ready.levelState.status != GameStatus.GAME_OVER) return@withLock
                leaderboardTracker.onRunInvalidated()
                applyLevelRestartLocked(ready, rulesEngine::restartLevel)
            }
        }
    }

    fun restartCurrentLevel() {
        launchGuarded("restartCurrentLevel") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready ?: return@withLock
                if (ready.levelState.status != GameStatus.PLAYING) return@withLock
                leaderboardTracker.onRunInvalidated()
                applyLevelRestartLocked(ready, rulesEngine::restartLevelVoluntarily)
            }
        }
    }

    fun move(direction: GameDirection) {
        launchGuarded("move") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready ?: return@withLock
                if (!ready.canAcceptMoves) return@withLock
                val result = rulesEngine.applyMove(ready.levelState, direction)
                applyTurnResultLocked(ready, result)
                if (result.accepted) {
                    leaderboardTracker.onAction(directionToLeaderboardAction(direction))
                    if (result.state.status == GameStatus.GAME_OVER) {
                        leaderboardTracker.onRunEndedInLoss(result.state)
                    }
                }
            }
        }
    }

    fun skipTurn() {
        launchGuarded("skipTurn") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready ?: return@withLock
                if (!ready.canAcceptMoves) return@withLock
                val result = rulesEngine.applySkipTurn(ready.levelState)
                applyTurnResultLocked(ready, result)
                if (result.accepted) {
                    leaderboardTracker.onAction(LeaderboardMoveAction.SKIP)
                    if (result.state.status == GameStatus.GAME_OVER) {
                        leaderboardTracker.onRunEndedInLoss(result.state)
                    }
                }
            }
        }
    }

    fun advanceLevel(expectedBoardInstanceId: Long? = null) {
        launchGuarded("advanceLevel") {
            stateMutex.withLock {
                val ready = _state.value as? GameUiState.Ready ?: return@withLock
                if (expectedBoardInstanceId != null && ready.boardInstanceId != expectedBoardInstanceId) return@withLock
                if (ready.levelState.status != GameStatus.LEVEL_WON) return@withLock
                val nextConfig = nextLevelConfig(ready.levelState.config, ready.levelNumber + 1, ready.customBoard)
                val generatedNext = boardGenerator.createInitialState(nextConfig)
                val advancedState = rulesEngine.advanceLevel(ready.levelState, generatedNext)
                publishAndPersistLocked(
                    ready.copy(
                        levelState = advancedState,
                        unreadableBoardWarning = shouldWarnForUnreadableBoard(advancedState.config, ready.customBoard),
                        defeatConnection = null,
                        lastRejectReason = null,
                        turnMoves = emptyList(),
                        storageReset = false,
                        boardInstanceId = nextBoardInstanceId(),
                        showIntroHint = true,
                    )
                )
                leaderboardTracker.onLevelAdvanced(advancedState)
            }
        }
    }

    fun refreshRankings() {
        refreshRankingsInternal(preserveDeletionNotice = false)
    }

    private fun refreshRankingsInternal(preserveDeletionNotice: Boolean) {
        val (gameType, boardConfiguration) = currentBoardScope()
        if (!isLeaderboardEnabled) {
            _leaderboardState.value = _leaderboardState.value.copy(
                enabled = false,
                gameType = gameType,
                boardConfiguration = boardConfiguration,
                status = LeaderboardPanelLoadStatus.DISABLED,
            )
            return
        }
        val preservedDeletionCount = if (preserveDeletionNotice) _leaderboardState.value.deletionRemovedCount else null
        if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
            _leaderboardState.value = _leaderboardState.value.copy(
                enabled = true,
                gameType = gameType,
                boardConfiguration = boardConfiguration,
                status = LeaderboardPanelLoadStatus.UNRANKED_BOARD,
                entries = emptyList(),
                deletionRemovedCount = preservedDeletionCount,
            )
            return
        }
        _leaderboardState.value = _leaderboardState.value.copy(
            enabled = true,
            gameType = gameType,
            boardConfiguration = boardConfiguration,
            status = LeaderboardPanelLoadStatus.LOADING,
            guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
            deletionRemovedCount = preservedDeletionCount,
            updateHint = null,
        )
        leaderboardClient.fetchBoard(
            gameType = gameType,
            boardConfiguration = boardConfiguration,
            rulesVersion = buildStamp.rulesVersion,
        ) { outcome ->
            _leaderboardState.value = when (outcome) {
                is LeaderboardClientOutcome.Ok -> _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.READY,
                    seasonId = outcome.value.seasonId,
                    entries = outcome.value.entries,
                    guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
                )
                is LeaderboardClientOutcome.InactiveRulesVersion -> _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.UPDATE_REQUIRED,
                    activeRulesVersions = outcome.activeRulesVersions,
                    updateHint = outcome.updateHint,
                )
                is LeaderboardClientOutcome.Refused -> _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.UNAVAILABLE,
                )
                is LeaderboardClientOutcome.Unavailable -> _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.UNAVAILABLE,
                )
                LeaderboardClientOutcome.Disabled -> _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.DISABLED,
                )
            }
        }
    }

    fun deleteLeaderboardData() {
        if (!isLeaderboardEnabled) return
        leaderboardClient.deleteMyData { outcome ->
            when (outcome) {
                is LeaderboardClientOutcome.Ok -> {
                    _leaderboardState.value = _leaderboardState.value.copy(
                        guestPseudonym = null,
                        deletionRemovedCount = outcome.value.entriesRemoved,
                        lastSubmission = LeaderboardSubmissionFeedback.None,
                    )
                    refreshRankingsInternal(preserveDeletionNotice = true)
                }
                is LeaderboardClientOutcome.Unavailable -> _leaderboardState.value = _leaderboardState.value.copy(
                    status = LeaderboardPanelLoadStatus.UNAVAILABLE,
                )
                else -> Unit
            }
        }
    }

    private fun currentBoardScope(): Pair<GameType, String> {
        val ready = _state.value as? GameUiState.Ready
        if (ready != null) {
            return ready.gameType to ready.levelState.config.boardConfigurationId()
        }
        val fallbackConfig = GameLevelProgression.configFor(currentGameType, levelNumber = 1)
        return currentGameType to fallbackConfig.boardConfigurationId()
    }

    fun loadFixtureSnapshot(snapshot: GameStateSnapshot) {
        launchGuarded("loadFixtureSnapshot") {
            stateMutex.withLock {
                leaderboardTracker.onRunInvalidated()
                if (snapshot.customBoard && snapshot.stats.turns == 0) {
                    val validation = boardGenerator.validateCustomBoard(
                        board = snapshot.board,
                        player = snapshot.player,
                        enemies = snapshot.enemies,
                    )
                    if (!validation.isValid) {
                        _state.value = GameUiState.InvalidBoard(
                            errors = validation.errors,
                            mode = currentMode,
                            gameType = snapshot.config.gameType,
                        )
                        return@withLock
                    }
                }
                currentGameType = snapshot.config.gameType
                val levelState = snapshot.toLevelState()
                publishAndPersistLocked(
                    GameUiState.Ready(
                        levelState = levelState,
                        mode = currentMode,
                        customBoard = snapshot.customBoard,
                        unreadableBoardWarning = shouldWarnForUnreadableBoard(levelState.config, snapshot.customBoard),
                        buildStamp = buildStamp,
                        boardInstanceId = nextBoardInstanceId(),
                        showIntroHint = true,
                    )
                )
            }
        }
    }

    private suspend fun restoreValidSnapshotLocked(snapshot: GameStateSnapshot) {
        if (snapshot.customBoard && snapshot.stats.turns == 0) {
            val validation = boardGenerator.validateCustomBoard(
                board = snapshot.board,
                player = snapshot.player,
                enemies = snapshot.enemies,
            )
            if (!validation.isValid) {
                _state.value = GameUiState.InvalidBoard(
                    errors = validation.errors,
                    mode = currentMode,
                    gameType = snapshot.config.gameType,
                )
                return
            }
        }
        currentGameType = snapshot.config.gameType
        val levelState = snapshot.toLevelState()
        val restored = GameUiState.Ready(
            levelState = levelState,
            mode = currentMode,
            customBoard = snapshot.customBoard,
            unreadableBoardWarning = shouldWarnForUnreadableBoard(levelState.config, snapshot.customBoard),
            buildStamp = buildStamp,
            boardInstanceId = nextBoardInstanceId(),
            showIntroHint = levelState.stats.turns == 0,
            bestScore = _personalRecords.value.liveBestScore(levelState.config.gameType, levelState.stats.score, levelState.stats.highScore),
            recordsResetNotice = consumeRecordsResetNoticeLocked(),
        )
        _state.value = ensurePlayableOnResumeLocked(restored)
    }

    private suspend fun ensurePlayableOnResumeLocked(ready: GameUiState.Ready): GameUiState.Ready =
        when (ready.levelState.status) {
            GameStatus.PLAYING -> {
                lastPersistedFingerprint = fingerprintOf(ready)
                ready
            }
            GameStatus.GAME_OVER -> {
                val restartConfig = ready.levelState.config.copy(
                    seed = nextDistinctSeed(ready.levelNumber, ready.levelState.config.seed)
                )
                val generated = boardGenerator.createInitialState(restartConfig)
                val healed = rulesEngine.restartLevel(ready.levelState, generated)
                persistHealedLocked(ready, healed)
            }
            GameStatus.LEVEL_WON -> {
                val nextConfig = nextLevelConfig(ready.levelState.config, ready.levelNumber + 1, ready.customBoard)
                val generated = boardGenerator.createInitialState(nextConfig)
                val healed = rulesEngine.advanceLevel(ready.levelState, generated)
                persistHealedLocked(ready, healed)
            }
        }

    private suspend fun persistHealedLocked(ready: GameUiState.Ready, healed: GameLevelState): GameUiState.Ready {
        val next = ready.copy(
            levelState = healed,
            unreadableBoardWarning = shouldWarnForUnreadableBoard(healed.config, ready.customBoard),
            defeatConnection = null,
            lastRejectReason = null,
            turnMoves = emptyList(),
            boardInstanceId = nextBoardInstanceId(),
            showIntroHint = true,
        )
        persistReadyLocked(next)
        return next
    }

    private suspend fun applyLevelRestartLocked(
        ready: GameUiState.Ready,
        restart: (GameLevelState, GameLevelState) -> GameLevelState,
    ) {
        val currentConfig = ready.levelState.config
        val restartConfig = currentConfig.copy(seed = nextDistinctSeed(currentConfig.levelNumber, currentConfig.seed))
        val generated = boardGenerator.createInitialState(restartConfig)
        val restartedState = restart(ready.levelState, generated)
        publishAndPersistLocked(
            ready.copy(
                levelState = restartedState,
                unreadableBoardWarning = shouldWarnForUnreadableBoard(restartedState.config, ready.customBoard),
                defeatConnection = null,
                lastRejectReason = null,
                turnMoves = emptyList(),
                storageReset = false,
                boardInstanceId = nextBoardInstanceId(),
                showIntroHint = true,
                bestScore = _personalRecords.value.liveBestScore(restartedState.config.gameType, restartedState.stats.score, restartedState.stats.highScore),
                runSummary = null,
            )
        )
    }

    fun resetPersonalRecords() {
        launchGuarded("resetPersonalRecords") {
            stateMutex.withLock {
                val empty = PersonalRecordsStore()
                _personalRecords.value = empty
                withContext(NonCancellable) {
                    repository.clearPersonalRecords()
                }
                val current = _state.value as? GameUiState.Ready ?: return@withLock
                _state.value = current.copy(
                    bestScore = empty.liveBestScore(current.gameType, current.score, current.levelState.stats.highScore),
                )
            }
        }
    }

    fun dismissRunSummary() {
        val current = _state.value as? GameUiState.Ready ?: return
        if (current.runSummary != null) {
            _state.value = current.copy(runSummary = null)
        }
    }

    fun dismissRecordsResetNotice() {
        val current = _state.value as? GameUiState.Ready ?: return
        if (current.recordsResetNotice) {
            _state.value = current.copy(recordsResetNotice = false)
        }
    }

    private suspend fun loadPersonalRecordsLocked() {
        when (val loaded = repository.loadPersonalRecords()) {
            PersonalRecordsLoadResult.Missing -> _personalRecords.value = PersonalRecordsStore()
            is PersonalRecordsLoadResult.Valid -> _personalRecords.value = loaded.store
            is PersonalRecordsLoadResult.Corrupted -> {
                KncLogger.w(TAG, "Resetting unreadable personal records: ${loaded.reason}")
                _personalRecords.value = PersonalRecordsStore()
                recordsResetNoticePending = true
                withContext(NonCancellable) {
                    repository.clearPersonalRecords()
                }
            }
        }
    }

    private suspend fun migrateSnapshotHighScoreLocked(snapshot: GameStateSnapshot) {
        val current = _personalRecords.value
        val migrated = current.migrateFromSnapshotHighScore(snapshot.config.gameType, snapshot.stats.highScore)
        if (migrated != current) {
            _personalRecords.value = migrated
            withContext(NonCancellable) {
                repository.savePersonalRecords(migrated)
            }
        }
    }

    private fun consumeRecordsResetNoticeLocked(): Boolean {
        val pending = recordsResetNoticePending
        recordsResetNoticePending = false
        return pending
    }

    private suspend fun applyTurnResultLocked(ready: GameUiState.Ready, result: GameTurnResult) {
        result.feedback(ready.mode)?.let(_turnFeedback::tryEmit)
        if (!result.accepted) {
            _state.value = ready.copy(
                lastRejectReason = result.rejectReason,
                turnMoves = emptyList(),
            )
            return
        }
        runMaxStreak = maxOf(runMaxStreak, ready.levelState.stats.survivalStreak, result.state.stats.survivalStreak)
        val summary = if (result.state.status == GameStatus.GAME_OVER) {
            val outcome = _personalRecords.value.recordFinishedRun(
                gameType = ready.gameType,
                levelState = result.state,
                completedAtEpochMillis = clockMillis(),
                runMaxStreak = runMaxStreak,
                maxTopRuns = PersonalRecordsStore.DEFAULT_MAX_TOP_RUNS,
            )
            _personalRecords.value = outcome.store
            withContext(NonCancellable) {
                repository.savePersonalRecords(outcome.store)
            }
            outcome.summary
        } else {
            null
        }
        val liveBest = _personalRecords.value.liveBestScore(ready.gameType, result.state.stats.score, result.state.stats.highScore)
        publishAndPersistLocked(
            ready.copy(
                levelState = result.state,
                unreadableBoardWarning = shouldWarnForUnreadableBoard(result.state.config, ready.customBoard),
                defeatConnection = result.defeatConnection(),
                lastRejectReason = null,
                turnMoves = result.toActorMoves(),
                storageReset = false,
                showIntroHint = false,
                bestScore = liveBest,
                runSummary = summary,
            )
        )
    }

    private suspend fun publishAndPersistLocked(ready: GameUiState.Ready) {
        _state.value = ready
        persistReadyLocked(ready)
    }

    private suspend fun persistReadyLocked(ready: GameUiState.Ready) {
        withContext(NonCancellable) {
            repository.saveSnapshot(
                GameStateSnapshot.fromLevelState(
                    state = ready.levelState,
                    customBoard = ready.customBoard,
                    updatedAtEpochMillis = clockMillis(),
                    rulesVersion = buildStamp.rulesVersion,
                    contentVersion = buildStamp.contentVersion,
                )
            )
            lastPersistedFingerprint = fingerprintOf(ready)
        }
    }

    private fun fingerprintOf(ready: GameUiState.Ready): PersistedRunFingerprint = PersistedRunFingerprint(
        boardInstanceId = ready.boardInstanceId,
        levelNumber = ready.levelNumber,
        turns = ready.turns,
        score = ready.score,
        status = ready.levelState.status,
        seed = ready.levelState.config.seed,
        gameType = ready.gameType,
        customBoard = ready.customBoard,
    )

    private fun newReadyState(levelState: GameLevelState): GameUiState.Ready = GameUiState.Ready(
        levelState = levelState,
        mode = currentMode,
        customBoard = false,
        unreadableBoardWarning = false,
        buildStamp = buildStamp,
        boardInstanceId = nextBoardInstanceId(),
        showIntroHint = true,
        bestScore = _personalRecords.value.liveBestScore(levelState.config.gameType, levelState.stats.score, levelState.stats.highScore),
        recordsResetNotice = consumeRecordsResetNoticeLocked(),
    )

    private fun nextBoardInstanceId(): Long {
        nextBoardInstanceId += 1L
        return nextBoardInstanceId
    }

    private fun nextDistinctSeed(levelNumber: Int, previousSeed: Long? = null): Long {
        val candidate = seedSource.nextSeed(levelNumber)
        return if (previousSeed != null && candidate == previousSeed) candidate xor 1L else candidate
    }

    private fun levelConfigFor(
        gameType: GameType,
        levelNumber: Int,
        previousSeed: Long? = null,
    ): GameLevelConfig =
        GameLevelProgression.configFor(
            gameType = gameType,
            levelNumber = levelNumber,
            seed = nextDistinctSeed(levelNumber, previousSeed),
        )

    private fun nextLevelConfig(
        previous: GameLevelConfig,
        nextLevelNumber: Int,
        customBoard: Boolean,
    ): GameLevelConfig = if (customBoard) {
        previous.copy(
            levelNumber = nextLevelNumber,
            seed = nextDistinctSeed(nextLevelNumber, previous.seed),
        )
    } else {
        levelConfigFor(previous.gameType, nextLevelNumber, previous.seed)
    }

    private fun launchGuarded(action: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IOException) {
                KncLogger.e(TAG, "GameViewModel storage I/O failure during $action", exception)
                _state.value = GameUiState.Error(
                    message = exception.message,
                    mode = currentMode,
                    gameType = currentGameType,
                )
            } catch (exception: RuntimeException) {
                KncLogger.e(TAG, "GameViewModel failure during $action", exception)
                _state.value = GameUiState.Error(
                    message = exception.message,
                    mode = currentMode,
                    gameType = currentGameType,
                )
            }
        }
    }

    private fun GameTurnResult.toActorMoves(): List<GameActorMove> = events.mapNotNull { event ->
        when (event) {
            is GameEvent.PlayerMoved -> GameActorMove(GameMoveActor.PLAYER, event.from, event.to)
            is GameEvent.EnemyMoved -> GameActorMove(event.type.toMoveActor(), event.from, event.to)
            else -> null
        }
    }

    private fun GameEnemyType.toMoveActor(): GameMoveActor = when (this) {
        GameEnemyType.KRYVAVITSA -> GameMoveActor.KRYVAVITSA
        GameEnemyType.SHADOW -> GameMoveActor.SHADOW
    }

    private fun GameTurnResult.defeatConnection(): GameDefeatConnection? {
        if (state.status != GameStatus.GAME_OVER) return null
        val capture = events.filterIsInstance<GameEvent.PlayerCaptured>().lastOrNull() ?: return null
        val enemy = state.enemies.firstOrNull { it.id == capture.enemyId } ?: return null
        return GameDefeatConnection(
            playerPosition = state.player.position,
            enemyPosition = enemy.position,
            enemyType = enemy.type,
        )
    }

    private fun shouldWarnForUnreadableBoard(config: GameLevelConfig, customBoard: Boolean): Boolean =
        customBoard && (config.width > LARGE_CUSTOM_BOARD_SIZE || config.height > LARGE_CUSTOM_BOARD_SIZE)

    companion object {
        private const val TAG = "GameViewModel"
        private const val LARGE_CUSTOM_BOARD_SIZE = 18
    }
}
