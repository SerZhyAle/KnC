package com.sza.knc.wear.ui.game

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStats
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.RunSummary

data class WearGameUiState(
    val level: GameLevelState? = null,
    val stats: GameStats = GameStats(),
    val status: GameStatus = GameStatus.PLAYING,
    val mode: GameMode = GameMode.CLASSIC,
    val gameType: GameType = GameType.ROUND_FIXED,
    val capturedBy: GameEnemyType? = null,
    val capturedByPosition: GamePosition? = null,
    val isLoading: Boolean = true,
    val generationError: Boolean = false,
    val buildStamp: BuildStamp? = null,
    val runSummary: RunSummary? = null,
    val recordsResetNotice: Boolean = false,
)
