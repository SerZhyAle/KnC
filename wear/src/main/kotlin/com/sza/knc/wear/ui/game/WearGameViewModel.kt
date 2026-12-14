package com.sza.knc.wear.ui.game

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.GameFeedback
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameEvent
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameTurnResult
import com.sza.knc.core.game.feedback
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.game.RunSummary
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
import com.sza.knc.wear.data.WearGameSnapshotLoadResult
import com.sza.knc.wear.data.WearGameStateRepository
import com.sza.knc.wear.ui.common.WearBoardGeometry
import com.sza.knc.wear.ui.common.WearScreenProfile
import com.sza.knc.wear.util.WearKncLogger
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

private sealed interface WearPendingGenerationAction {
    data class InitialStart(val gameType: GameType) : WearPendingGenerationAction
    data object RestartOrAdvance : WearPendingGenerationAction
    data object RestartVoluntary : WearPendingGenerationAction
    data class NewGame(val gameType: GameType) : WearPendingGenerationAction
}

/**
 * Coordinates Wear OS gameplay state, serialized turns/saves, board generation retry safety,
 * and round/compact/square screen geometry without duplicating game rules outside :core.
 */
class WearGameViewModel(
    private val repository: WearGameStateRepository,
    private val buildStamp: BuildStamp,
    private val generator: GameBoardGenerator = GameBoardGenerator(),
    private val rulesEngine: GameRulesEngine = GameRulesEngine(),
    private val seedSource: GameSeedSource = GameSeedSource { System.currentTimeMillis() },
    private val clock: () -> Long = { System.currentTimeMillis() },
    initialScreenProfile: WearScreenProfile = WearScreenProfile(isRound = true, shorterEdgeDp = DEFAULT_SCREEN_EDGE_DP),
    autoLoad: Boolean = true,
    private val leaderboardClient: LeaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(enabled = false, baseUrl = "", edition = "wear"),
        guestStorage = MemoryLeaderboardGuestStorage(),
        transport = NoOpLeaderboardHttpTransport,
        idGenerator = { "disabled" },
    ),
) : ViewModel() {

    private val mutationMutex = Mutex()
    private var screenProfile = initialScreenProfile
    private var pendingAction: WearPendingGenerationAction? = null
    private var runMaxStreak: Int = 0
    private var recordsResetNoticePending: Boolean = false

    private val _personalRecords = MutableStateFlow(PersonalRecordsStore())
    val personalRecords: StateFlow<PersonalRecordsStore> = _personalRecords.asStateFlow()

    val isLeaderboardEnabled: Boolean
        get() = leaderboardClient.config.isActive

    private val _leaderboardState = MutableStateFlow(
        LeaderboardPanelState(
            enabled = isLeaderboardEnabled,
            gameType = GameType.ROUND_FIXED,
            boardConfiguration = "round_12x11",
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

    private val _uiState = MutableStateFlow(
        WearGameUiState(
            isLoading = autoLoad,
            buildStamp = buildStamp,
        ),
    )
    val uiState: StateFlow<WearGameUiState> = _uiState.asStateFlow()

    /** Sound and haptics of the turn just played; a turn nobody is watching is dropped, never replayed. */
    private val _turnFeedback = MutableSharedFlow<GameFeedback>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val turnFeedback: SharedFlow<GameFeedback> = _turnFeedback.asSharedFlow()

    init {
        if (autoLoad) {
            viewModelScope.launch { restoreOrStart() }
        }
    }

    /**
     * Records current screen shape/edge for future generated boards without replacing an active save.
     */
    fun configureScreen(isRound: Boolean, shorterEdgeDp: Int) {
        screenProfile = WearScreenProfile(isRound = isRound, shorterEdgeDp = shorterEdgeDp)
    }

    suspend fun restoreOrStart() {
        mutationMutex.withLock {
            val mode = repository.loadMode()
            val preferredType = repository.loadPreferredGameType()
            loadPersonalRecordsLocked()
            when (val loaded = repository.loadSnapshot()) {
                is WearGameSnapshotLoadResult.Valid -> {
                    migrateSnapshotHighScoreLocked(loaded.snapshot)
                    val levelState = loaded.snapshot.toLevelState()
                    runMaxStreak = levelState.stats.survivalStreak
                    pendingAction = null
                    leaderboardTracker.onRestoredRun()
                    _uiState.value = WearGameUiState(
                        level = levelState,
                        stats = levelState.stats,
                        status = levelState.status,
                        mode = mode,
                        gameType = levelState.config.gameType,
                        isLoading = false,
                        generationError = false,
                        buildStamp = buildStamp,
                        recordsResetNotice = consumeRecordsResetNoticeLocked(),
                    )
                }
                WearGameSnapshotLoadResult.Missing,
                is WearGameSnapshotLoadResult.Corrupted -> {
                    runMaxStreak = 0
                    if (loaded is WearGameSnapshotLoadResult.Corrupted) {
                        WearKncLogger.w(TAG, "Starting fresh after unreadable Wear save: ${loaded.reason}")
                        repository.clearSnapshot()
                    }
                    startFreshRunLocked(
                        gameType = preferredType,
                        mode = mode,
                        persistType = false,
                        pendingOnFailure = WearPendingGenerationAction.InitialStart(preferredType),
                    )
                }
            }
        }
    }

    fun move(direction: GameDirection) {
        viewModelScope.launch { moveAndPersist(direction) }
    }

    suspend fun moveAndPersist(direction: GameDirection) {
        mutationMutex.withLock {
            val current = _uiState.value.level ?: return
            val result = rulesEngine.applyMove(current, direction)
            result.feedback(_uiState.value.mode)?.let(_turnFeedback::tryEmit)
            if (!result.accepted) return
            val (capturedBy, capturedByPosition) = captureFrom(result)
            runMaxStreak = maxOf(runMaxStreak, current.stats.survivalStreak, result.state.stats.survivalStreak)
            val summary = maybeRecordDefeatLocked(result.state)
            publishAndSaveLocked(result.state, capturedBy, capturedByPosition, runSummary = summary)
            leaderboardTracker.onAction(directionToLeaderboardAction(direction))
            if (result.state.status == GameStatus.GAME_OVER) {
                leaderboardTracker.onRunEndedInLoss(result.state)
            }
        }
    }

    fun skipTurn() {
        viewModelScope.launch { skipTurnAndPersist() }
    }

    suspend fun skipTurnAndPersist() {
        mutationMutex.withLock {
            val current = _uiState.value.level ?: return
            val result = rulesEngine.applySkipTurn(current)
            result.feedback(_uiState.value.mode)?.let(_turnFeedback::tryEmit)
            if (!result.accepted) return
            val (capturedBy, capturedByPosition) = captureFrom(result)
            runMaxStreak = maxOf(runMaxStreak, current.stats.survivalStreak, result.state.stats.survivalStreak)
            val summary = maybeRecordDefeatLocked(result.state)
            publishAndSaveLocked(result.state, capturedBy, capturedByPosition, runSummary = summary)
            leaderboardTracker.onAction(LeaderboardMoveAction.SKIP)
            if (result.state.status == GameStatus.GAME_OVER) {
                leaderboardTracker.onRunEndedInLoss(result.state)
            }
        }
    }

    fun resolveOutcome(expectedStatus: GameStatus, expectedLevelNumber: Int, expectedSeed: Long) {
        viewModelScope.launch { resolveOutcomeSuspend(expectedStatus, expectedLevelNumber, expectedSeed) }
    }

    suspend fun resolveOutcomeSuspend(expectedStatus: GameStatus, expectedLevelNumber: Int, expectedSeed: Long) {
        mutationMutex.withLock {
            val current = _uiState.value.level ?: return
            if (expectedStatus == GameStatus.PLAYING || current.status != expectedStatus) return
            if (current.config.levelNumber != expectedLevelNumber || current.config.seed != expectedSeed) return
            restartOrAdvanceLocked()
        }
    }

    fun autoAdvanceIfUnchanged(expectedLevelNumber: Int, expectedSeed: Long) {
        resolveOutcome(GameStatus.LEVEL_WON, expectedLevelNumber, expectedSeed)
    }

    suspend fun autoAdvanceIfUnchangedSuspend(expectedLevelNumber: Int, expectedSeed: Long) {
        resolveOutcomeSuspend(GameStatus.LEVEL_WON, expectedLevelNumber, expectedSeed)
    }

    fun restartLevelNow() {
        viewModelScope.launch { restartLevelNowSuspend() }
    }

    suspend fun restartLevelNowSuspend() {
        mutationMutex.withLock {
            restartLevelNowLocked()
        }
    }

    fun startNewGame() {
        viewModelScope.launch { startNewGameSuspend() }
    }

    suspend fun startNewGameSuspend() {
        mutationMutex.withLock {
            val state = _uiState.value
            val targetType = state.level?.config?.gameType ?: state.gameType
            startFreshRunLocked(
                gameType = targetType,
                mode = state.mode,
                persistType = false,
                pendingOnFailure = WearPendingGenerationAction.NewGame(targetType),
            )
        }
    }

    fun selectMode(mode: GameMode) {
        viewModelScope.launch { selectModeSuspend(mode) }
    }

    suspend fun selectModeSuspend(mode: GameMode) {
        mutationMutex.withLock {
            repository.saveMode(mode)
            _uiState.value = _uiState.value.copy(mode = mode)
        }
    }

    fun confirmGameTypeChange(newType: GameType) {
        viewModelScope.launch { confirmGameTypeChangeSuspend(newType) }
    }

    suspend fun confirmGameTypeChangeSuspend(newType: GameType) {
        mutationMutex.withLock {
            val state = _uiState.value
            if (newType == state.gameType && state.level != null) {
                repository.savePreferredGameType(newType)
                return
            }
            startFreshRunLocked(
                gameType = newType,
                mode = state.mode,
                persistType = true,
                pendingOnFailure = WearPendingGenerationAction.NewGame(newType),
            )
        }
    }

    fun retryGeneration() {
        viewModelScope.launch { retryGenerationSuspend() }
    }

    suspend fun retryGenerationSuspend() {
        mutationMutex.withLock {
            val action = pendingAction ?: if (_uiState.value.level == null) {
                WearPendingGenerationAction.InitialStart(_uiState.value.gameType)
            } else {
                _uiState.value = _uiState.value.copy(generationError = false)
                return
            }
            when (action) {
                is WearPendingGenerationAction.InitialStart -> startFreshRunLocked(
                    gameType = action.gameType,
                    mode = _uiState.value.mode,
                    persistType = false,
                    pendingOnFailure = action,
                )
                WearPendingGenerationAction.RestartOrAdvance -> restartOrAdvanceLocked()
                WearPendingGenerationAction.RestartVoluntary -> restartLevelNowLocked()
                is WearPendingGenerationAction.NewGame -> startFreshRunLocked(
                    gameType = action.gameType,
                    mode = _uiState.value.mode,
                    persistType = action.gameType != _uiState.value.gameType,
                    pendingOnFailure = action,
                )
            }
        }
    }

    private suspend fun restartOrAdvanceLocked() {
        val current = _uiState.value.level
        if (current == null) {
            val type = _uiState.value.gameType
            startFreshRunLocked(
                gameType = type,
                mode = _uiState.value.mode,
                persistType = false,
                pendingOnFailure = WearPendingGenerationAction.InitialStart(type),
            )
            return
        }
        val nextLevelNumber = when (current.status) {
            GameStatus.LEVEL_WON -> current.config.levelNumber + 1
            else -> current.config.levelNumber
        }
        val generated = generateState(current.config.gameType, nextLevelNumber)
        if (generated == null) {
            recordGenerationFailureLocked(WearPendingGenerationAction.RestartOrAdvance)
            return
        }
        val next = when (current.status) {
            GameStatus.LEVEL_WON -> rulesEngine.advanceLevel(current, generated)
            GameStatus.GAME_OVER -> rulesEngine.restartLevel(current, generated)
            GameStatus.PLAYING -> rulesEngine.restartLevelVoluntarily(current, generated)
        }
        if (current.status == GameStatus.LEVEL_WON) {
            leaderboardTracker.onLevelAdvanced(next)
        } else {
            leaderboardTracker.onRunInvalidated()
        }
        publishAndSaveLocked(next)
    }

    private suspend fun restartLevelNowLocked() {
        val current = _uiState.value.level ?: return
        if (current.status != GameStatus.PLAYING) return
        val generated = generateState(current.config.gameType, current.config.levelNumber)
        if (generated == null) {
            recordGenerationFailureLocked(WearPendingGenerationAction.RestartVoluntary)
            return
        }
        leaderboardTracker.onRunInvalidated()
        publishAndSaveLocked(rulesEngine.restartLevelVoluntarily(current, generated))
    }

    private suspend fun startFreshRunLocked(
        gameType: GameType,
        mode: GameMode,
        persistType: Boolean,
        pendingOnFailure: WearPendingGenerationAction,
    ) {
        val generated = generateState(gameType, FIRST_LEVEL_NUMBER)
        if (generated == null) {
            recordGenerationFailureLocked(pendingOnFailure)
            return
        }
        if (persistType) {
            repository.savePreferredGameType(gameType)
        }
        runMaxStreak = 0
        publishAndSaveLocked(generated, modeOverride = mode)
        leaderboardTracker.onRunStarted(generated, customBoard = false)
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
        val current = _uiState.value.level
        if (current != null) {
            return current.config.gameType to current.config.boardConfigurationId()
        }
        val type = _uiState.value.gameType
        val fallbackConfig = WearBoardGeometry.levelConfigFor(
            gameType = type,
            levelNumber = FIRST_LEVEL_NUMBER,
            seed = 0L,
            screen = screenProfile,
        )
        return type to fallbackConfig.boardConfigurationId()
    }

    fun resetPersonalRecords() {
        viewModelScope.launch {
            mutationMutex.withLock {
                _personalRecords.value = PersonalRecordsStore()
                repository.clearPersonalRecords()
            }
        }
    }

    fun dismissRunSummary() {
        if (_uiState.value.runSummary != null) {
            _uiState.value = _uiState.value.copy(runSummary = null)
        }
    }

    fun dismissRecordsResetNotice() {
        if (_uiState.value.recordsResetNotice) {
            _uiState.value = _uiState.value.copy(recordsResetNotice = false)
        }
    }

    private suspend fun loadPersonalRecordsLocked() {
        when (val loaded = repository.loadPersonalRecords()) {
            PersonalRecordsLoadResult.Missing -> _personalRecords.value = PersonalRecordsStore()
            is PersonalRecordsLoadResult.Valid -> _personalRecords.value = loaded.store
            is PersonalRecordsLoadResult.Corrupted -> {
                WearKncLogger.w(TAG, "Resetting unreadable Wear personal records: ${loaded.reason}")
                _personalRecords.value = PersonalRecordsStore()
                recordsResetNoticePending = true
                repository.clearPersonalRecords()
            }
        }
    }

    private suspend fun migrateSnapshotHighScoreLocked(snapshot: GameStateSnapshot) {
        val current = _personalRecords.value
        val migrated = current.migrateFromSnapshotHighScore(snapshot.config.gameType, snapshot.stats.highScore)
        if (migrated != current) {
            _personalRecords.value = migrated
            repository.savePersonalRecords(migrated)
        }
    }

    private suspend fun maybeRecordDefeatLocked(state: GameLevelState): RunSummary? {
        if (state.status != GameStatus.GAME_OVER) return null
        val outcome = _personalRecords.value.recordFinishedRun(
            gameType = state.config.gameType,
            levelState = state,
            completedAtEpochMillis = clock(),
            runMaxStreak = runMaxStreak,
            maxTopRuns = PersonalRecordsStore.WEAR_MAX_TOP_RUNS,
        )
        _personalRecords.value = outcome.store
        repository.savePersonalRecords(outcome.store)
        return outcome.summary
    }

    private fun consumeRecordsResetNoticeLocked(): Boolean {
        val pending = recordsResetNoticePending
        recordsResetNoticePending = false
        return pending
    }

    private suspend fun publishAndSaveLocked(
        state: GameLevelState,
        capturedBy: GameEnemyType? = null,
        capturedByPosition: GamePosition? = null,
        modeOverride: GameMode? = null,
        runSummary: RunSummary? = null,
    ) {
        val snapshot = GameStateSnapshot.fromLevelState(
            state = state,
            updatedAtEpochMillis = clock(),
            rulesVersion = buildStamp.rulesVersion,
            contentVersion = buildStamp.contentVersion,
        )
        repository.saveSnapshot(snapshot)
        pendingAction = null
        _uiState.value = _uiState.value.copy(
            level = state,
            stats = state.stats,
            status = state.status,
            mode = modeOverride ?: _uiState.value.mode,
            gameType = state.config.gameType,
            capturedBy = capturedBy,
            capturedByPosition = capturedByPosition,
            isLoading = false,
            generationError = false,
            buildStamp = buildStamp,
            runSummary = runSummary,
            recordsResetNotice = _uiState.value.recordsResetNotice || consumeRecordsResetNoticeLocked(),
        )
    }

    private fun recordGenerationFailureLocked(action: WearPendingGenerationAction) {
        WearKncLogger.w(TAG, "Board generation failed; keeping existing board and recording retry action")
        pendingAction = action
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            generationError = true,
        )
    }

    private fun generateState(gameType: GameType, levelNumber: Int): GameLevelState? {
        val config = WearBoardGeometry.levelConfigFor(
            gameType = gameType,
            levelNumber = levelNumber,
            seed = seedSource.nextSeed(levelNumber),
            screen = screenProfile,
        )
        return generator.tryCreateInitialState(config)
    }

    private fun captureFrom(result: GameTurnResult): Pair<GameEnemyType?, GamePosition?> {
        val capture = result.events.filterIsInstance<GameEvent.PlayerCaptured>().firstOrNull()
            ?: return null to null
        val killer = result.state.enemies.firstOrNull { it.id == capture.enemyId }
        return capture.type to killer?.position
    }

    private companion object {
        const val TAG = "WearGameViewModel"
        const val FIRST_LEVEL_NUMBER = 1
        const val DEFAULT_SCREEN_EDGE_DP = 227
    }
}
