package com.sza.knc.wear.ui.game

import android.view.View
import android.widget.Toast
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.sza.knc.content.AndroidGameFeedback
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.RunSummary
import com.sza.knc.wear.R
import com.sza.knc.wear.ui.common.WearAction
import com.sza.knc.wear.ui.common.WearActionColumn
import com.sza.knc.wear.ui.common.WearBackAffordanceGlyphSize
import com.sza.knc.wear.ui.common.rotaryActionSwallow
import com.sza.knc.wear.ui.common.wearBackAffordanceInset
import com.sza.knc.wear.ui.common.wearMaxSquareSide
import com.sza.knc.wear.ui.common.wearRingInset
import com.sza.knc.wear.ui.common.wearScreenProfile
import kotlinx.coroutines.delay

private const val FIRST_LEVEL_DISPLAYED = 1
private const val STAT_TEXT_ALPHA = 0.78f
private val SQUARE_ROW_SPACING = 2.dp
private const val AUTO_ADVANCE_DELAY_MS = 1000L
private const val GUIDE_ARROW_VISIBLE_MS = 1000L

private data class WearBoardKey(
    val gameType: GameType,
    val levelNumber: Int,
    val seed: Long,
)

@Composable
fun WearGameScreen(
    viewModel: WearGameViewModel,
    feedback: AndroidGameFeedback,
    onOpenRules: (String) -> Unit,
    onOpenAbout: () -> Unit,
    onBack: () -> Unit,
    onExit: () -> Unit,
    launchReturnToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val leaderboardState by viewModel.leaderboardState.collectAsStateWithLifecycle()
    val personalRecords by viewModel.personalRecords.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isRound = configuration.isScreenRound
    val shorterEdgeDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp)
    val levelConfig = uiState.level?.config
    val levelNumber = levelConfig?.levelNumber ?: FIRST_LEVEL_DISPLAYED
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var lastHandledLaunchReturnToken by rememberSaveable { mutableIntStateOf(launchReturnToken) }
    val menuScrollState = rememberScrollState()
    val summaryScrollState = rememberScrollState()
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var soundEnabled by remember(feedback) { mutableStateOf(feedback.soundEnabled) }
    var hapticsEnabled by remember(feedback) { mutableStateOf(feedback.hapticsEnabled) }

    LaunchedEffect(uiState.recordsResetNotice) {
        if (uiState.recordsResetNotice) {
            Toast.makeText(context, ContentR.string.records_corrupted_reset, Toast.LENGTH_SHORT).show()
            viewModel.dismissRecordsResetNotice()
        }
    }

    LaunchedEffect(lifecycle, viewModel, feedback, view) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.turnFeedback.collect { feedback.play(it, view) }
        }
    }

    LaunchedEffect(launchReturnToken) {
        if (launchReturnToken > lastHandledLaunchReturnToken) {
            lastHandledLaunchReturnToken = launchReturnToken
            menuOpen = false
        } else if (launchReturnToken < lastHandledLaunchReturnToken) {
            lastHandledLaunchReturnToken = launchReturnToken
        }
    }

    LaunchedEffect(isRound, shorterEdgeDp) {
        viewModel.configureScreen(isRound, shorterEdgeDp)
    }

    val boardKey = levelConfig?.let { WearBoardKey(it.gameType, it.levelNumber, it.seed) }
    val showGuideArrow = rememberGuideArrowVisibility(boardKey)

    AutoAdvanceOnWin(
        status = uiState.status,
        levelNumber = levelConfig?.levelNumber ?: FIRST_LEVEL_DISPLAYED,
        seed = levelConfig?.seed ?: 0L,
        onAdvance = { expectedLevel, expectedSeed ->
            viewModel.autoAdvanceIfUnchanged(expectedLevel, expectedSeed)
        },
    )

    val menuActions = remember(viewModel, uiState, leaderboardState, personalRecords, onOpenRules, onOpenAbout, onExit, soundEnabled, hapticsEnabled) {
        WearGameMenuActions(
            canSkip = uiState.level != null && uiState.status == GameStatus.PLAYING,
            canRestartLevel = uiState.level != null && uiState.status == GameStatus.PLAYING,
            hasActiveRun = uiState.level != null && uiState.status == GameStatus.PLAYING,
            currentMode = uiState.mode,
            currentGameType = uiState.gameType,
            soundEnabled = soundEnabled,
            hapticsEnabled = hapticsEnabled,
            onToggleSound = {
                feedback.enableSound(!soundEnabled)
                soundEnabled = feedback.soundEnabled
            },
            onToggleHaptics = {
                feedback.enableHaptics(!hapticsEnabled)
                hapticsEnabled = feedback.hapticsEnabled
            },
            onSkipTurn = { viewModel.skipTurn() },
            onRestartLevel = { viewModel.restartLevelNow() },
            onNewGame = { viewModel.startNewGame() },
            onSelectMode = { mode -> viewModel.selectMode(mode) },
            onConfirmGameType = { type -> viewModel.confirmGameTypeChange(type) },
            onOpenRules = onOpenRules,
            onOpenAbout = onOpenAbout,
            onExit = onExit,
            onDismiss = { menuOpen = false },
            leaderboardEnabled = viewModel.isLeaderboardEnabled,
            leaderboardState = leaderboardState,
            onRefreshRankings = { viewModel.refreshRankings() },
            onDeleteLeaderboardData = { viewModel.deleteLeaderboardData() },
            personalRecords = personalRecords,
            onResetPersonalRecords = { viewModel.resetPersonalRecords() },
        )
    }

    val activeRunSummary = uiState.runSummary?.takeIf { uiState.status == GameStatus.GAME_OVER && !menuOpen }

    Scaffold(
        positionIndicator = when {
            menuOpen -> {
                { PositionIndicator(menuScrollState) }
            }
            activeRunSummary != null -> {
                { PositionIndicator(summaryScrollState) }
            }
            else -> null
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colors.background)
                .rotaryActionSwallow(),
        ) {
            if (menuOpen) {
                WearGameMenuOverlay(
                    actions = menuActions,
                    scrollState = menuScrollState,
                )
            } else if (activeRunSummary != null) {
                WearRunSummaryOverlay(
                    summary = activeRunSummary,
                    scrollState = summaryScrollState,
                    onRestartLevel = {
                        viewModel.dismissRunSummary()
                        viewModel.resolveOutcome(uiState.status, levelConfig?.levelNumber ?: FIRST_LEVEL_DISPLAYED, levelConfig?.seed ?: 0L)
                    },
                    onNewGame = {
                        viewModel.dismissRunSummary()
                        viewModel.startNewGame()
                    },
                    onDismiss = { viewModel.dismissRunSummary() },
                )
            } else if (isRound) {
                RoundScreenLayout(
                    uiState = uiState,
                    levelNumber = levelNumber,
                    boardKey = boardKey,
                    showGuideArrow = showGuideArrow,
                    onMove = { direction -> viewModel.move(direction) },
                    onOpenMenu = { menuOpen = true },
                    onRestart = { viewModel.resolveOutcome(uiState.status, levelConfig?.levelNumber ?: FIRST_LEVEL_DISPLAYED, levelConfig?.seed ?: 0L) },
                    onRetryGeneration = { viewModel.retryGeneration() },
                )
            } else {
                SquareScreenLayout(
                    uiState = uiState,
                    levelNumber = levelNumber,
                    boardKey = boardKey,
                    showGuideArrow = showGuideArrow,
                    onMove = { direction -> viewModel.move(direction) },
                    onOpenMenu = { menuOpen = true },
                    onRestart = { viewModel.resolveOutcome(uiState.status, levelConfig?.levelNumber ?: FIRST_LEVEL_DISPLAYED, levelConfig?.seed ?: 0L) },
                    onRetryGeneration = { viewModel.retryGeneration() },
                )
            }

            if (!menuOpen && activeRunSummary == null) {
                WearGameSideAffordances(
                    skipVisible = uiState.level != null && uiState.status == GameStatus.PLAYING,
                    onBack = onBack,
                    onSkipTurn = { viewModel.skipTurn() },
                )
            }
        }
    }
}

@Composable
private fun AutoAdvanceOnWin(
    status: GameStatus,
    levelNumber: Int,
    seed: Long,
    onAdvance: (Int, Long) -> Unit,
) {
    LaunchedEffect(status, levelNumber, seed) {
        if (status == GameStatus.LEVEL_WON) {
            delay(AUTO_ADVANCE_DELAY_MS)
            onAdvance(levelNumber, seed)
        }
    }
}

@Composable
private fun rememberGuideArrowVisibility(boardKey: WearBoardKey?): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(boardKey) {
        if (boardKey == null) {
            visible = false
            return@LaunchedEffect
        }
        visible = true
        delay(GUIDE_ARROW_VISIBLE_MS)
        visible = false
    }
    return visible
}

@Composable
private fun BoxScope.RoundScreenLayout(
    uiState: WearGameUiState,
    levelNumber: Int,
    boardKey: WearBoardKey?,
    showGuideArrow: Boolean,
    onMove: (GameDirection) -> Unit,
    onOpenMenu: () -> Unit,
    onRestart: () -> Unit,
    onRetryGeneration: () -> Unit,
) {
    val glyphGutter = wearBackAffordanceInset() + WearBackAffordanceGlyphSize
    val safeWidth = (wearScreenProfile().shorterEdgeDp.dp - glyphGutter * 2).coerceAtLeast(0.dp)
    val boardSide = minOf(wearMaxSquareSide(), safeWidth)
    Column(
        modifier = Modifier
            .align(Alignment.Center)
            .size(boardSide),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        WearGameBoard(
            uiState = uiState,
            modifier = Modifier.weight(1f, fill = false),
            boardKey = boardKey,
            showGuideArrow = showGuideArrow,
            onMove = onMove,
            onOpenMenu = onOpenMenu,
        )
        if (uiState.generationError) {
            GenerationErrorChip(onRetry = onRetryGeneration)
        } else if (uiState.level != null && uiState.status != GameStatus.PLAYING) {
            GameOutcomeChip(status = uiState.status, capturedBy = uiState.capturedBy, onAct = onRestart)
        }
    }
    WearGameStatsRing(stats = uiState.stats, levelNumber = levelNumber)
}

@Composable
private fun SquareScreenLayout(
    uiState: WearGameUiState,
    levelNumber: Int,
    boardKey: WearBoardKey?,
    showGuideArrow: Boolean,
    onMove: (GameDirection) -> Unit,
    onOpenMenu: () -> Unit,
    onRestart: () -> Unit,
    onRetryGeneration: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(wearRingInset()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SQUARE_ROW_SPACING, Alignment.CenterVertically),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Text(
                text = stringResource(ContentR.string.wear_game_score_description, uiState.stats.score),
                style = MaterialTheme.typography.caption2,
                color = LocalContentColor.current.copy(alpha = STAT_TEXT_ALPHA),
            )
            Text(
                text = stringResource(ContentR.string.wear_game_level_description, levelNumber),
                style = MaterialTheme.typography.caption2,
                color = LocalContentColor.current.copy(alpha = STAT_TEXT_ALPHA),
            )
            Text(
                text = stringResource(ContentR.string.wear_game_turns_description, uiState.stats.turns),
                style = MaterialTheme.typography.caption2,
                color = LocalContentColor.current.copy(alpha = STAT_TEXT_ALPHA),
            )
        }
        val side = wearMaxSquareSide()
        WearGameBoard(
            uiState = uiState,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = WearBackAffordanceGlyphSize)
                .sizeIn(maxWidth = side, maxHeight = side),
            boardKey = boardKey,
            showGuideArrow = showGuideArrow,
            onMove = onMove,
            onOpenMenu = onOpenMenu,
        )
        if (uiState.generationError) {
            GenerationErrorChip(
                modifier = Modifier.fillMaxWidth(),
                onRetry = onRetryGeneration,
            )
        } else if (uiState.level != null && uiState.status != GameStatus.PLAYING) {
            GameOutcomeChip(
                status = uiState.status,
                modifier = Modifier.fillMaxWidth(),
                capturedBy = uiState.capturedBy,
                onAct = onRestart,
            )
        }
    }
}

@Composable
private fun WearGameBoard(
    uiState: WearGameUiState,
    modifier: Modifier = Modifier,
    boardKey: WearBoardKey?,
    showGuideArrow: Boolean,
    onMove: (GameDirection) -> Unit,
    onOpenMenu: () -> Unit,
) {
    val level = uiState.level ?: return
    val view = LocalView.current
    val currentMove by rememberUpdatedState(onMove)
    val currentOpenMenu by rememberUpdatedState(onOpenMenu)
    WearGameBoardCanvas(
        level = level,
        mode = uiState.mode,
        contentDescription = stringResource(ContentR.string.wear_game_board_description),
        showGuideArrow = showGuideArrow,
        capturedBy = uiState.capturedBy,
        capturedByPosition = uiState.capturedByPosition,
        modifier = modifier
            .aspectRatio(1f)
            .boardGestures(boardKey, view, { currentMove(it) }, { currentOpenMenu() })
            .semantics {
                onLongClick {
                    currentOpenMenu()
                    true
                }
            },
    )
}

private fun Modifier.boardGestures(
    boardKey: WearBoardKey?,
    view: View,
    onMove: (GameDirection) -> Unit,
    onOpenMenu: () -> Unit,
): Modifier =
    pointerInput(boardKey, view) {
        val threshold = WearSwipeGestureClassifier.MIN_SWIPE_TRAVEL_DP.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Final)
            // Only board-started touches opt out of legacy window interception. The rim stays native.
            view.parent?.requestDisallowInterceptTouchEvent(true)
            var longPressRemaining = viewConfiguration.longPressTimeoutMillis
            while (true) {
                val event = if (longPressRemaining > 0) {
                    withTimeoutOrNull(longPressRemaining) { awaitPointerEvent(PointerEventPass.Final) }
                } else {
                    awaitPointerEvent(PointerEventPass.Final)
                }
                if (event == null) {
                    onOpenMenu()
                    break
                }
                val change = event.changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed) break
                val travel = change.position - down.position
                val direction = WearSwipeGestureClassifier.directionOf(travel.x, travel.y, threshold)
                if (!change.pressed) {
                    if (direction != null) {
                        change.consume()
                        onMove(direction)
                    }
                    break
                }
                if (direction != null) change.consume()
                if (longPressRemaining > 0) {
                    longPressRemaining = if (direction != null || travel.getDistance() >= viewConfiguration.touchSlop) {
                        0
                    } else {
                        (viewConfiguration.longPressTimeoutMillis - (change.uptimeMillis - down.uptimeMillis))
                            .coerceAtLeast(1)
                    }
                }
            }
        }
    }

@Composable
private fun GameOutcomeChip(
    status: GameStatus,
    modifier: Modifier = Modifier,
    capturedBy: GameEnemyType? = null,
    onAct: () -> Unit,
) {
    val won = status == GameStatus.LEVEL_WON
    val outcome = when {
        won -> ContentR.string.wear_game_level_completed
        capturedBy == GameEnemyType.KRYVAVITSA -> ContentR.string.wear_game_caught_by_kryvavitsa
        capturedBy == GameEnemyType.SHADOW -> ContentR.string.wear_game_caught_by_shadow
        else -> ContentR.string.wear_game_level_lost
    }
    val action = if (won) ContentR.string.wear_game_continue else ContentR.string.wear_game_restart
    Chip(
        onClick = onAct,
        colors = ChipDefaults.primaryChipColors(),
        label = { Text(text = stringResource(action)) },
        secondaryLabel = { Text(text = stringResource(outcome)) },
        modifier = modifier,
    )
}

@Composable
private fun GenerationErrorChip(
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
) {
    Chip(
        onClick = onRetry,
        colors = ChipDefaults.secondaryChipColors(),
        label = { Text(text = stringResource(R.string.wear_game_retry)) },
        secondaryLabel = { Text(text = stringResource(R.string.wear_game_generation_error)) },
        modifier = modifier,
    )
}

@Composable
private fun WearRunSummaryOverlay(
    summary: RunSummary,
    scrollState: ScrollState,
    onRestartLevel: () -> Unit,
    onNewGame: () -> Unit,
    onDismiss: () -> Unit,
) {
    val items = listOf(
        WearAction(
            label = stringResource(ContentR.string.wear_game_menu_restart_level),
            primary = true,
            onClick = onRestartLevel,
        ),
        WearAction(
            label = stringResource(ContentR.string.wear_game_menu_new_game),
            onClick = onNewGame,
        ),
        WearAction(
            label = stringResource(ContentR.string.wear_game_menu_close),
            onClick = onDismiss,
        ),
    )

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.run_summary_title),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            if (summary.isNewPersonalBest) {
                Text(
                    text = stringResource(ContentR.string.run_summary_new_best),
                    style = MaterialTheme.typography.caption1,
                    color = MaterialTheme.colors.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            Text(
                text = stringResource(ContentR.string.run_summary_score, summary.score),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.run_summary_level, summary.levelReached),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.run_summary_turns, summary.turns),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.run_summary_walls, summary.wallPushes),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.run_summary_shadows, summary.shadowsCrushed),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
        },
        onDismiss = onDismiss,
        scrollState = scrollState,
    )
}
