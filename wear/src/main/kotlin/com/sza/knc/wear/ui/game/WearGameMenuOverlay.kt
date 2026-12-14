package com.sza.knc.wear.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardPanelState
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.wear.R
import com.sza.knc.wear.ui.common.WearAction
import com.sza.knc.wear.ui.common.WearActionColumn

data class WearGameMenuActions(
    val canSkip: Boolean,
    val canRestartLevel: Boolean,
    val hasActiveRun: Boolean,
    val currentMode: GameMode,
    val currentGameType: GameType,
    val soundEnabled: Boolean,
    val hapticsEnabled: Boolean,
    val onToggleSound: () -> Unit,
    val onToggleHaptics: () -> Unit,
    val onSkipTurn: () -> Unit,
    val onRestartLevel: () -> Unit,
    val onNewGame: () -> Unit,
    val onSelectMode: (GameMode) -> Unit,
    val onConfirmGameType: (GameType) -> Unit,
    val onOpenRules: (String) -> Unit,
    val onOpenAbout: () -> Unit,
    val onExit: () -> Unit,
    val onDismiss: () -> Unit,
    val leaderboardEnabled: Boolean = false,
    val leaderboardState: LeaderboardPanelState = LeaderboardPanelState(),
    val onRefreshRankings: () -> Unit = {},
    val onDeleteLeaderboardData: () -> Unit = {},
    val personalRecords: PersonalRecordsStore = PersonalRecordsStore(),
    val onResetPersonalRecords: () -> Unit = {},
)

private enum class WearMenuPage {
    MAIN,
    SKIN_PICKER,
    BOARD_TYPE_PICKER,
    BOARD_TYPE_CONFIRM,
    RANKINGS,
    RANKINGS_DELETE_CONFIRM,
    PERSONAL_RECORDS,
    PERSONAL_RECORDS_RESET_CONFIRM,
}

@Composable
fun WearGameMenuOverlay(
    actions: WearGameMenuActions,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    var page by rememberSaveable { mutableStateOf(WearMenuPage.MAIN) }
    var pendingGameType by remember { mutableStateOf<GameType?>(null) }
    var recordsTab by rememberSaveable { mutableStateOf(actions.currentGameType) }

    BackHandler {
        when (page) {
            WearMenuPage.MAIN -> actions.onDismiss()
            WearMenuPage.SKIN_PICKER,
            WearMenuPage.BOARD_TYPE_PICKER,
            WearMenuPage.RANKINGS,
            WearMenuPage.PERSONAL_RECORDS -> page = WearMenuPage.MAIN
            WearMenuPage.RANKINGS_DELETE_CONFIRM -> page = WearMenuPage.RANKINGS
            WearMenuPage.PERSONAL_RECORDS_RESET_CONFIRM -> page = WearMenuPage.PERSONAL_RECORDS
            WearMenuPage.BOARD_TYPE_CONFIRM -> {
                pendingGameType = null
                page = WearMenuPage.MAIN
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background),
    ) {
        when (page) {
            WearMenuPage.MAIN -> MainMenuPage(
                actions = actions,
                scrollState = scrollState,
                onOpenSkinPicker = { page = WearMenuPage.SKIN_PICKER },
                onOpenBoardTypePicker = { page = WearMenuPage.BOARD_TYPE_PICKER },
                onOpenRankings = {
                    actions.onRefreshRankings()
                    page = WearMenuPage.RANKINGS
                },
                onOpenPersonalRecords = {
                    recordsTab = actions.currentGameType
                    page = WearMenuPage.PERSONAL_RECORDS
                },
            )
            WearMenuPage.SKIN_PICKER -> SkinPickerPage(
                currentMode = actions.currentMode,
                scrollState = scrollState,
                onSelect = { mode ->
                    actions.onSelectMode(mode)
                    actions.onDismiss()
                },
                onBack = { page = WearMenuPage.MAIN },
                onRules = { actions.onOpenRules("wear.SKIN_PICKER") },
            )
            WearMenuPage.BOARD_TYPE_PICKER -> BoardTypePickerPage(
                currentType = actions.currentGameType,
                scrollState = scrollState,
                onSelect = { selected ->
                    if (selected == actions.currentGameType || !actions.hasActiveRun) {
                        actions.onConfirmGameType(selected)
                        actions.onDismiss()
                    } else {
                        pendingGameType = selected
                        page = WearMenuPage.BOARD_TYPE_CONFIRM
                    }
                },
                onBack = { page = WearMenuPage.MAIN },
                onRules = { actions.onOpenRules("wear.BOARD_TYPE_PICKER") },
            )
            WearMenuPage.BOARD_TYPE_CONFIRM -> BoardTypeConfirmPage(
                pendingType = pendingGameType ?: actions.currentGameType,
                scrollState = scrollState,
                onConfirm = { target ->
                    actions.onConfirmGameType(target)
                    actions.onDismiss()
                },
                onCancel = {
                    pendingGameType = null
                    page = WearMenuPage.MAIN
                },
            )
            WearMenuPage.RANKINGS -> RankingsPage(
                state = actions.leaderboardState,
                scrollState = scrollState,
                onRetry = actions.onRefreshRankings,
                onRequestDelete = { page = WearMenuPage.RANKINGS_DELETE_CONFIRM },
                onBack = { page = WearMenuPage.MAIN },
            )
            WearMenuPage.RANKINGS_DELETE_CONFIRM -> RankingsDeleteConfirmPage(
                scrollState = scrollState,
                onConfirm = {
                    actions.onDeleteLeaderboardData()
                    page = WearMenuPage.RANKINGS
                },
                onCancel = { page = WearMenuPage.RANKINGS },
            )
            WearMenuPage.PERSONAL_RECORDS -> PersonalRecordsPage(
                store = actions.personalRecords,
                selectedType = recordsTab,
                scrollState = scrollState,
                onSelectType = { recordsTab = it },
                onRequestReset = { page = WearMenuPage.PERSONAL_RECORDS_RESET_CONFIRM },
                onBack = { page = WearMenuPage.MAIN },
            )
            WearMenuPage.PERSONAL_RECORDS_RESET_CONFIRM -> PersonalRecordsResetConfirmPage(
                scrollState = scrollState,
                onConfirm = {
                    actions.onResetPersonalRecords()
                    page = WearMenuPage.PERSONAL_RECORDS
                },
                onCancel = { page = WearMenuPage.PERSONAL_RECORDS },
            )
        }
    }
}

@Composable
private fun MainMenuPage(
    actions: WearGameMenuActions,
    scrollState: ScrollState,
    onOpenSkinPicker: () -> Unit,
    onOpenBoardTypePicker: () -> Unit,
    onOpenRankings: () -> Unit,
    onOpenPersonalRecords: () -> Unit,
) {
    val skinLabel = stringResource(WearContentResolver.stringForKey("game_mode_${actions.currentMode.name.lowercase()}"))
    val typeLabel = stringResource(WearContentResolver.gameTypeLabelRes(actions.currentGameType))

    val items = buildList {
        add(
            WearAction(
                label = stringResource(ContentR.string.wear_game_menu_skip_turn),
                icon = { Icon(imageVector = Icons.Default.FastForward, contentDescription = null) },
                enabled = actions.canSkip,
                onClick = {
                    actions.onSkipTurn()
                    actions.onDismiss()
                },
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.wear_game_menu_restart_level),
                icon = { Icon(imageVector = Icons.Default.Refresh, contentDescription = null) },
                enabled = actions.canRestartLevel,
                onClick = {
                    actions.onRestartLevel()
                    actions.onDismiss()
                },
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.wear_game_menu_new_game),
                icon = { Icon(imageVector = Icons.Default.Add, contentDescription = null) },
                onClick = {
                    actions.onNewGame()
                    actions.onDismiss()
                },
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.records_title),
                secondaryLabel = typeLabel,
                icon = { Icon(imageVector = Icons.Default.Leaderboard, contentDescription = null) },
                onClick = onOpenPersonalRecords,
            ),
        )
        if (actions.leaderboardEnabled) {
            add(
                WearAction(
                    label = stringResource(ContentR.string.leaderboard_menu_rankings),
                    secondaryLabel = typeLabel,
                    icon = { Icon(imageVector = Icons.Default.Leaderboard, contentDescription = null) },
                    onClick = onOpenRankings,
                ),
            )
        }
        add(
            WearAction(
                label = stringResource(R.string.wear_game_menu_skin),
                secondaryLabel = skinLabel,
                icon = { Icon(imageVector = Icons.Default.Palette, contentDescription = null) },
                onClick = onOpenSkinPicker,
            ),
        )
        add(
            WearAction(
                label = stringResource(R.string.wear_game_menu_board_type),
                secondaryLabel = typeLabel,
                icon = { Icon(imageVector = Icons.Default.GridView, contentDescription = null) },
                onClick = onOpenBoardTypePicker,
            ),
        )
        add(feedbackToggle(stringResource(ContentR.string.game_feedback_sound), actions.soundEnabled, actions.onToggleSound))
        add(feedbackToggle(stringResource(ContentR.string.game_feedback_haptics), actions.hapticsEnabled, actions.onToggleHaptics))
        add(
            WearAction(
                label = stringResource(R.string.wear_about_title),
                icon = { Icon(imageVector = Icons.Default.Info, contentDescription = null) },
                onClick = {
                    actions.onDismiss()
                    actions.onOpenAbout()
                },
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.wear_game_menu_exit),
                icon = { Icon(imageVector = Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null) },
                onClick = {
                    actions.onDismiss()
                    actions.onExit()
                },
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.wear_game_menu_close),
                icon = { Icon(imageVector = Icons.Default.Close, contentDescription = null) },
                onClick = actions.onDismiss,
            ),
        )
        add(rulesAction { actions.onOpenRules("wear.game") })
    }

    WearActionColumn(
        actions = items,
        onDismiss = actions.onDismiss,
        scrollState = scrollState,
    )
}

private fun feedbackToggle(label: String, checked: Boolean, onClick: () -> Unit) = WearAction(
    label = label,
    checked = checked,
    icon = {
        Icon(
            imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
            contentDescription = null,
        )
    },
    onClick = onClick,
)

@Composable
private fun SkinPickerPage(
    currentMode: GameMode,
    scrollState: ScrollState,
    onSelect: (GameMode) -> Unit,
    onBack: () -> Unit,
    onRules: () -> Unit,
) {
    val items = buildList {
        GameMode.entries.forEach { mode ->
            val nameKey = "game_mode_${mode.name.lowercase()}"
            val name = stringResource(WearContentResolver.stringForKey(nameKey))
            val hint = stringResource(WearContentResolver.stringForKey("${nameKey}_hint"))
            add(
                WearAction(
                    label = name,
                    secondaryLabel = hint,
                    primary = mode == currentMode,
                    onClick = { onSelect(mode) },
                ),
            )
        }
        add(
            WearAction(
                label = stringResource(R.string.wear_navigate_back),
                icon = { Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = onBack,
            ),
        )
        add(rulesAction(onRules))
    }

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.game_mode_picker_title),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
        },
        onDismiss = onBack,
        scrollState = scrollState,
    )
}

@Composable
private fun BoardTypePickerPage(
    currentType: GameType,
    scrollState: ScrollState,
    onSelect: (GameType) -> Unit,
    onBack: () -> Unit,
    onRules: () -> Unit,
) {
    val items = buildList {
        GameType.entries.forEach { type ->
            add(
                WearAction(
                    label = stringResource(WearContentResolver.gameTypeLabelRes(type)),
                    primary = type == currentType,
                    onClick = { onSelect(type) },
                ),
            )
        }
        add(
            WearAction(
                label = stringResource(R.string.wear_navigate_back),
                icon = { Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = onBack,
            ),
        )
        add(rulesAction(onRules))
    }

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(R.string.wear_game_menu_board_type),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
        },
        onDismiss = onBack,
        scrollState = scrollState,
    )
}

@Composable
private fun rulesAction(onClick: () -> Unit) = WearAction(
    label = stringResource(ContentR.string.wear_game_menu_rules),
    icon = { Icon(painter = painterResource(ContentR.drawable.ic_app_help), contentDescription = null) },
    onClick = onClick,
)

@Composable
private fun BoardTypeConfirmPage(
    pendingType: GameType,
    scrollState: ScrollState,
    onConfirm: (GameType) -> Unit,
    onCancel: () -> Unit,
) {
    val items = listOf(
        WearAction(
            label = stringResource(R.string.wear_action_confirm_new_run),
            destructive = true,
            onClick = { onConfirm(pendingType) },
        ),
        WearAction(
            label = stringResource(R.string.wear_action_cancel),
            onClick = onCancel,
        ),
    )

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(R.string.wear_game_type_switch_confirm_title),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(R.string.wear_game_type_switch_confirm_message),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            )
        },
        onDismiss = onCancel,
        scrollState = scrollState,
    )
}

@Composable
private fun RankingsPage(
    state: LeaderboardPanelState,
    scrollState: ScrollState,
    onRetry: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val typeLabel = stringResource(WearContentResolver.gameTypeLabelRes(state.gameType))
    val scopeLine = stringResource(
        ContentR.string.leaderboard_board_scope,
        "$typeLabel (${state.boardConfiguration}, r${state.rulesVersion})",
    )
    val statusLine = when (state.status) {
        LeaderboardPanelLoadStatus.LOADING,
        LeaderboardPanelLoadStatus.IDLE -> stringResource(ContentR.string.leaderboard_loading)
        LeaderboardPanelLoadStatus.UNAVAILABLE -> stringResource(ContentR.string.leaderboard_unavailable)
        LeaderboardPanelLoadStatus.UPDATE_REQUIRED ->
            state.updateHint?.takeIf { it.isNotBlank() }
                ?: stringResource(ContentR.string.leaderboard_update_required)
        LeaderboardPanelLoadStatus.UNRANKED_BOARD -> stringResource(ContentR.string.leaderboard_unranked_board)
        LeaderboardPanelLoadStatus.DISABLED -> stringResource(ContentR.string.leaderboard_unavailable)
        LeaderboardPanelLoadStatus.READY ->
            if (state.entries.isEmpty()) stringResource(ContentR.string.leaderboard_empty) else null
    }

    val items = buildList {
        if (state.status == LeaderboardPanelLoadStatus.READY) {
            state.entries.forEachIndexed { index, entry ->
                add(
                    WearAction(
                        label = stringResource(
                            ContentR.string.leaderboard_entry_row,
                            index + 1,
                            entry.pseudonym,
                            entry.score,
                            entry.moves,
                        ),
                        onClick = {},
                    ),
                )
            }
        }
        add(
            WearAction(
                label = stringResource(ContentR.string.leaderboard_retry),
                icon = { Icon(imageVector = Icons.Default.Refresh, contentDescription = null) },
                onClick = onRetry,
            ),
        )
        add(
            WearAction(
                label = stringResource(ContentR.string.leaderboard_delete_data),
                icon = { Icon(imageVector = Icons.Default.Delete, contentDescription = null) },
                destructive = true,
                onClick = onRequestDelete,
            ),
        )
        add(
            WearAction(
                label = stringResource(R.string.wear_navigate_back),
                icon = { Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = onBack,
            ),
        )
    }

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.leaderboard_title),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = scopeLine,
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (state.seasonId.isNotBlank()) {
                Text(
                    text = stringResource(ContentR.string.leaderboard_season_label, state.seasonId),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
            }
            state.guestPseudonym?.let { pseudonym ->
                Text(
                    text = stringResource(ContentR.string.leaderboard_guest_label, pseudonym),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
            }
            state.deletionRemovedCount?.let { removed ->
                Text(
                    text = stringResource(ContentR.string.leaderboard_delete_done, removed),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
            }
            when (val sub = state.lastSubmission) {
                is LeaderboardSubmissionFeedback.Accepted -> Text(
                    text = stringResource(ContentR.string.leaderboard_submission_accepted, sub.entry.pseudonym, sub.entry.score),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
                is LeaderboardSubmissionFeedback.UpdateRequired -> Text(
                    text = sub.updateHint.ifBlank { stringResource(ContentR.string.leaderboard_update_required) },
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
                else -> Unit
            }
            if (statusLine != null) {
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        },
        onDismiss = onBack,
        scrollState = scrollState,
    )
}

@Composable
private fun RankingsDeleteConfirmPage(
    scrollState: ScrollState,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val items = listOf(
        WearAction(
            label = stringResource(ContentR.string.leaderboard_delete_data),
            destructive = true,
            onClick = onConfirm,
        ),
        WearAction(
            label = stringResource(R.string.wear_action_cancel),
            onClick = onCancel,
        ),
    )

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.leaderboard_delete_data),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.leaderboard_delete_confirm),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            )
        },
        onDismiss = onCancel,
        scrollState = scrollState,
    )
}

@Composable
private fun PersonalRecordsPage(
    store: PersonalRecordsStore,
    selectedType: GameType,
    scrollState: ScrollState,
    onSelectType: (GameType) -> Unit,
    onRequestReset: () -> Unit,
    onBack: () -> Unit,
) {
    val section = store.forGameType(selectedType)
    val otherType = if (selectedType == GameType.ROUND_FIXED) GameType.SQUARE_GROWING else GameType.ROUND_FIXED
    val currentLabel = stringResource(WearContentResolver.gameTypeLabelRes(selectedType))
    val otherLabel = stringResource(WearContentResolver.gameTypeLabelRes(otherType))

    val items = buildList {
        add(
            WearAction(
                label = otherLabel,
                secondaryLabel = currentLabel,
                icon = { Icon(imageVector = Icons.Default.GridView, contentDescription = null) },
                onClick = { onSelectType(otherType) },
            ),
        )
        section.topRuns.take(PersonalRecordsStore.WEAR_MAX_TOP_RUNS).forEachIndexed { index, run ->
            add(
                WearAction(
                    label = stringResource(
                        ContentR.string.records_run_row,
                        index + 1,
                        PersonalRecordsStore.formatEpochDate(run.completedAtEpochMillis),
                        run.score,
                        run.levelReached,
                        run.turns,
                    ),
                    onClick = {},
                ),
            )
        }
        add(
            WearAction(
                label = stringResource(ContentR.string.records_reset),
                icon = { Icon(imageVector = Icons.Default.Delete, contentDescription = null) },
                destructive = true,
                onClick = onRequestReset,
            ),
        )
        add(
            WearAction(
                label = stringResource(R.string.wear_navigate_back),
                icon = { Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                onClick = onBack,
            ),
        )
    }

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.records_title),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = currentLabel,
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (section.isEmpty) {
                Text(
                    text = stringResource(ContentR.string.records_empty),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                )
            } else {
                Text(
                    text = stringResource(ContentR.string.records_best_score, section.bestScore),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
                if (section.hasFinishedRuns) {
                    Text(
                        text = stringResource(ContentR.string.records_deepest_level, section.deepestLevel),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                    Text(
                        text = stringResource(ContentR.string.records_longest_streak, section.longestStreak),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                    Text(
                        text = stringResource(ContentR.string.records_total_games, section.totalGames),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                    Text(
                        text = stringResource(ContentR.string.records_total_shadows, section.totalShadowsCrushed),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                }
            }
        },
        onDismiss = onBack,
        scrollState = scrollState,
    )
}

@Composable
private fun PersonalRecordsResetConfirmPage(
    scrollState: ScrollState,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val items = listOf(
        WearAction(
            label = stringResource(ContentR.string.records_reset),
            destructive = true,
            onClick = onConfirm,
        ),
        WearAction(
            label = stringResource(R.string.wear_action_cancel),
            onClick = onCancel,
        ),
    )

    WearActionColumn(
        actions = items,
        header = {
            Text(
                text = stringResource(ContentR.string.records_reset),
                style = MaterialTheme.typography.caption1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(ContentR.string.records_reset_confirm),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            )
        },
        onDismiss = onCancel,
        scrollState = scrollState,
    )
}
