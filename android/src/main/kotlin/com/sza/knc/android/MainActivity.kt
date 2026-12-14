package com.sza.knc.android

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.databinding.ActivityGameBinding
import com.sza.knc.android.ui.game.GameBoardView
import com.sza.knc.android.ui.game.GameUiState
import com.sza.knc.android.ui.game.GameViewModel
import com.sza.knc.android.ui.game.helpers.GameBoardAccessibilityLabels
import com.sza.knc.android.ui.game.helpers.GameBoardRenderMapper
import com.sza.knc.android.ui.game.helpers.GameHelpContentResolver
import com.sza.knc.android.ui.game.helpers.GameInputManager
import com.sza.knc.android.ui.game.helpers.GameModeMenuManager
import com.sza.knc.android.ui.game.helpers.GameSessionUiPolicy
import com.sza.knc.android.ui.game.helpers.GameTypeMenuManager
import com.sza.knc.android.ui.game.helpers.GamepadNavIntent
import com.sza.knc.android.ui.game.helpers.GamepadNavigationTranslator
import com.sza.knc.android.ui.game.helpers.HelpLayerController
import com.sza.knc.android.ui.game.helpers.HelpLayerItem
import com.sza.knc.android.ui.game.helpers.PersonalRecordsDialogManager
import com.sza.knc.android.ui.game.helpers.RankingsDialogManager
import com.sza.knc.android.ui.game.helpers.RunSummaryDialogManager
import com.sza.knc.android.ui.game.helpers.ResetButtonAction
import com.sza.knc.android.util.applySystemBarAndCutoutInsets
import com.sza.knc.android.util.applySystemBarIconContrast
import com.sza.knc.android.util.handleHelpShortcut
import com.sza.knc.android.util.setHelpTooltip
import com.sza.knc.android.widget.BackSource
import com.sza.knc.android.widget.GameLaunchRouting
import com.sza.knc.android.widget.RootBackDecision
import com.sza.knc.content.AndroidGameFeedback
import com.sza.knc.content.ContentHelp
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameBoardValidationError
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameBinding
    private val viewModel: GameViewModel by viewModels {
        (application as KncApplication).container.gameViewModelFactory
    }

    private val renderMapper = GameBoardRenderMapper()
    private val gamepadTranslator = GamepadNavigationTranslator()
    private lateinit var boardView: GameBoardView
    private lateinit var inputManager: GameInputManager
    private lateinit var modeMenuManager: GameModeMenuManager
    private lateinit var typeMenuManager: GameTypeMenuManager
    private lateinit var rankingsDialogManager: RankingsDialogManager
    private lateinit var personalRecordsDialogManager: PersonalRecordsDialogManager
    private lateinit var runSummaryDialogManager: RunSummaryDialogManager
    private lateinit var helpLayer: HelpLayerController

    private var lastShownOutcomeKey: String? = null
    private var autoAdvanceJob: Job? = null
    private var scheduledAutoAdvanceBoardId: Long? = null
    private var defaultResetTint: ColorStateList? = null
    private var defaultResetTextColors: ColorStateList? = null
    private lateinit var feedback: AndroidGameFeedback
    private var feedbackDialog: AlertDialog? = null

    private val accessibilityLabels by lazy(LazyThreadSafetyMode.NONE) {
        GameBoardAccessibilityLabels(
            player = getString(ContentR.string.game_cell_player),
            summary = { actorLabel, row, column, width, height ->
                getString(ContentR.string.game_board_accessibility_summary, actorLabel, row, column, width, height)
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        feedback = AndroidGameFeedback(this, soundDefault = true)
        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarAndCutoutInsets(binding.root)
        applySystemBarIconContrast()
        setupViews()
        savedInstanceState?.let(::restoreBoardTransientState)
        observeData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::boardView.isInitialized) return
        boardView.renderedIntroHighlightKey()?.let { outState.putInt(KEY_RENDERED_INTRO_KEY, it) }
        boardView.animatedTurnKey()?.let { outState.putInt(KEY_ANIMATED_TURN_KEY, it) }
        outState.putBoolean(KEY_BOARD_MOVEMENT_FOCUSED, boardView.isBoardMovementFocused())
        lastShownOutcomeKey?.let { outState.putString(KEY_LAST_OUTCOME_FEEDBACK_KEY, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dismissOpenDialogs()
    }

    override fun onStart() {
        super.onStart()
        feedback.start()
    }

    override fun onStop() {
        feedback.stop()
        cancelAutoAdvance()
        viewModel.persistProgressIfNeeded()
        super.onStop()
    }

    override fun onDestroy() {
        feedback.close()
        cancelAutoAdvance()
        dismissOpenDialogs()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBarIconContrast()
        if (::boardView.isInitialized) {
            boardView.requestLayout()
        }
        if (::binding.isInitialized) binding.btnGameHelp.setHelpTooltip()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::helpLayer.isInitialized && helpLayer.handleKeyEvent(event)) return true
        if (::binding.isInitialized && binding.btnGameHelp.handleHelpShortcut(event, ::openFocusedHelp)) return true
        if (::inputManager.isInitialized && inputManager.handleKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isGamepadMotionEvent(event)) {
            when (val intent = gamepadTranslator.translate(event)) {
                is GamepadNavIntent.FocusMove -> {
                    if (::boardView.isInitialized && boardView.isBoardMovementFocused()) {
                        focusMoveToDirection(intent.direction)?.let(viewModel::move)
                    } else {
                        val anchor = currentFocus ?: binding.btnGameUp
                        anchor.focusSearch(intent.direction)?.requestFocus()
                    }
                    return true
                }
                is GamepadNavIntent.Scroll -> return false
                GamepadNavIntent.Consumed -> return true
                null -> Unit
            }
        }
        return super.onGenericMotionEvent(event)
    }

    private fun setupViews() {
        defaultResetTint = binding.btnGameReset.backgroundTintList
        defaultResetTextColors = binding.btnGameReset.textColors

        boardView = GameBoardView(this).apply {
            id = R.id.gameBoardView
        }
        binding.gameBoardContainer.addView(
            boardView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        inputManager = GameInputManager(
            onDirection = viewModel::move,
            onPrimaryAction = ::handleResetAction,
            onRestartLevel = ::handleRestartLevelShortcut,
            onBack = { handleBackNavigation(BackSource.SYSTEM_OR_KEY) },
            isBoardMovementFocused = boardView::isBoardMovementFocused,
            onToggleBoardMovementFocus = {
                boardView.setBoardMovementFocused(!boardView.isBoardMovementFocused())
            },
            onExitBoardMovementFocus = {
                boardView.setBoardMovementFocused(false)
                boardView.requestFocus()
            },
            isBoardFocused = { currentFocus === boardView || boardView.isFocused },
            isAnyControlFocused = ::isActionControlFocused,
        )
        inputManager.attachBoard(boardView)
        inputManager.bindDirectionControls(
            up = binding.btnGameUp,
            down = binding.btnGameDown,
            left = binding.btnGameLeft,
            right = binding.btnGameRight,
        )
        inputManager.bindPrimaryAction(binding.btnGameReset)

        boardView.onBoardMovementFocusChanged = { updateStatusBanner(viewModel.state.value) }
        boardView.setOnFocusChangeListener { _, _ -> updateStatusBanner(viewModel.state.value) }

        modeMenuManager = GameModeMenuManager(this)
        typeMenuManager = GameTypeMenuManager(this)
        rankingsDialogManager = RankingsDialogManager(this)
        personalRecordsDialogManager = PersonalRecordsDialogManager(this)
        runSummaryDialogManager = RunSummaryDialogManager(this)
        helpLayer = HelpLayerController(findViewById(android.R.id.content), binding.btnGameHelp)

        binding.btnGameSkip.setOnClickListener { viewModel.skipTurn() }
        binding.btnGameRestartLevel.setOnClickListener { viewModel.restartCurrentLevel() }
        binding.btnGameBack.setOnClickListener { handleBackNavigation(BackSource.TITLE_BUTTON) }
        binding.btnGameMode.setOnClickListener {
            modeMenuManager.show(
                currentMode(),
                onHelp = { openHelp("android.game_mode_picker_title") },
                onFeedbackSettings = ::showFeedbackSettings,
            ) {
                selected -> viewModel.setMode(selected)
            }
        }
        binding.btnGameType.setOnClickListener {
            typeMenuManager.show(
                current = currentGameType(),
                shouldConfirm = { selected ->
                    GameSessionUiPolicy.needsGameTypeSwitchConfirmation(viewModel.state.value, selected)
                },
                onHelp = { openHelp("android.game_type_picker_title") },
            ) { selected ->
                cancelAutoAdvance()
                viewModel.selectGameType(selected)
            }
        }
        binding.btnGameHelp.setHelpTooltip()
        binding.btnGameHelp.setOnClickListener {
            openHelpLayer()
        }
        binding.btnGameAbout.setOnClickListener {
            startActivity(GameLaunchRouting.createAboutIntent(this, currentMode()))
        }
        binding.btnGameRecords.setOnClickListener {
            openPersonalRecordsDialog()
        }
        binding.btnGameRankings.isVisible = viewModel.isLeaderboardEnabled
        binding.btnGameRankings.setOnClickListener {
            openRankingsDialog()
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (::helpLayer.isInitialized && helpLayer.isOpen) {
                        helpLayer.dismiss()
                    } else {
                        handleBackNavigation(BackSource.SYSTEM_OR_KEY)
                    }
                }
            },
        )
    }

    private fun showFeedbackSettings() {
        val labels = arrayOf(getText(ContentR.string.game_feedback_sound), getText(ContentR.string.game_feedback_haptics))
        feedbackDialog = MaterialAlertDialogBuilder(this)
            .setTitle(ContentR.string.game_feedback_settings)
            .setMultiChoiceItems(labels, booleanArrayOf(feedback.soundEnabled, feedback.hapticsEnabled)) { _, item, enabled ->
                when (item) {
                    0 -> feedback.enableSound(enabled)
                    1 -> feedback.enableHaptics(enabled)
                }
            }
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { feedbackDialog = null }
            .show()
    }

    private fun observeData() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.turnFeedback.collect { feedback.play(it, boardView) }
                }
                launch {
                    viewModel.state.collect { state -> render(state) }
                }
                launch {
                    viewModel.leaderboardState.collect { lbState ->
                        if (::rankingsDialogManager.isInitialized && rankingsDialogManager.isOpen) {
                            rankingsDialogManager.update(lbState)
                        }
                    }
                }
                launch {
                    viewModel.personalRecords.collect { records ->
                        if (::personalRecordsDialogManager.isInitialized && personalRecordsDialogManager.isOpen) {
                            personalRecordsDialogManager.update(records)
                        }
                    }
                }
            }
        }
    }

    private fun openPersonalRecordsDialog() {
        personalRecordsDialogManager.show(
            store = viewModel.personalRecords.value,
            initialGameType = currentGameType(),
            onResetRecords = viewModel::resetPersonalRecords,
        )
    }

    private fun openRankingsDialog() {
        if (!viewModel.isLeaderboardEnabled) return
        viewModel.refreshRankings()
        rankingsDialogManager.show(
            state = viewModel.leaderboardState.value,
            onRetry = viewModel::refreshRankings,
            onDeleteData = viewModel::deleteLeaderboardData,
        )
    }

    private fun handleRestartLevelShortcut() {
        val ready = viewModel.state.value as? GameUiState.Ready ?: return
        when (ready.levelState.status) {
            GameStatus.PLAYING -> viewModel.restartCurrentLevel()
            GameStatus.GAME_OVER -> viewModel.restartLevel()
            GameStatus.LEVEL_WON -> Unit
        }
    }

    private fun handleBackNavigation(source: BackSource) {
        val boardMovementFocused = ::boardView.isInitialized && boardView.isBoardMovementFocused()
        when (GameLaunchRouting.decideRootBack(source, boardMovementFocused)) {
            RootBackDecision.EXIT_BOARD_MOVEMENT_FOCUS -> {
                boardView.setBoardMovementFocused(false)
                boardView.requestFocus()
            }
            RootBackDecision.LEAVE_ROOT_GAME -> leaveRootGame()
        }
    }

    private fun leaveRootGame() {
        if (::boardView.isInitialized && boardView.isBoardMovementFocused()) {
            boardView.setBoardMovementFocused(false)
        }
        cancelAutoAdvance()
        dismissOpenDialogs()
        viewModel.persistProgressIfNeeded()
        finish()
    }

    private fun openHelp(surface: String, anchor: String? = null) {
        startActivity(GameLaunchRouting.createHelpIntent(this, currentMode(), surface, anchor))
    }

    private fun openHelpLayer(anchor: String? = null) {
        val target = ContentHelp.resolve("android.MainActivity", anchor) ?: return
        val introText = getString(GameHelpContentResolver.resolve(currentMode()).introRes)
        val moveDisabled = getString(R.string.help_move_disabled)
        val loadingDisabled = getString(R.string.help_loading_disabled)
        val items = listOf(
            HelpLayerItem(
                anchor = "back",
                view = binding.btnGameBack,
                label = getString(R.string.action_back),
                explanation = getString(R.string.help_back_desc),
            ),
            HelpLayerItem(
                anchor = "level",
                view = binding.txtGameLevel,
                label = binding.txtGameLevel.text.toString().ifBlank { getString(ContentR.string.game_level, 1) },
                explanation = getString(R.string.help_level_desc),
            ),
            HelpLayerItem(
                anchor = "score",
                view = binding.txtGameScore,
                label = binding.txtGameScore.text.toString().ifBlank { getString(ContentR.string.game_score, 0) },
                explanation = getString(R.string.help_score_desc),
            ),
            HelpLayerItem(
                anchor = "turns",
                view = binding.txtGameTurns,
                label = binding.txtGameTurns.text.toString().ifBlank { getString(ContentR.string.game_turns, 0) },
                explanation = getString(R.string.help_turns_desc),
            ),
            HelpLayerItem(
                anchor = "board-view",
                view = boardView,
                label = getString(ContentR.string.game_board_content_description),
                explanation = getString(R.string.help_board_view_desc),
            ),
            HelpLayerItem(
                anchor = "reset",
                view = binding.btnGameReset,
                label = binding.btnGameReset.text.toString(),
                explanation = getString(R.string.help_reset_desc),
                disabledReason = loadingDisabled,
            ),
            HelpLayerItem(
                anchor = "about",
                view = binding.btnGameAbout,
                label = getString(R.string.about_title),
                explanation = getString(R.string.help_about_desc),
            ),
            HelpLayerItem(
                anchor = "mode",
                view = binding.btnGameMode,
                label = getString(ContentR.string.game_mode_picker_title),
                explanation = getString(ContentR.string.game_help_visual_mode) + " " +
                    getString(ContentR.string.game_help_feedback),
                disabledReason = loadingDisabled,
            ),
            HelpLayerItem(
                anchor = "board",
                view = binding.btnGameType,
                label = getString(R.string.game_type_picker_title),
                explanation = getString(ContentR.string.game_help_board_type),
                disabledReason = loadingDisabled,
            ),
            HelpLayerItem(
                anchor = "restart",
                view = binding.btnGameRestartLevel,
                label = getString(ContentR.string.game_restart_level),
                explanation = getString(R.string.help_restart_desc),
            ),
            HelpLayerItem(
                anchor = "up",
                view = binding.btnGameUp,
                label = getString(ContentR.string.game_move_up),
                explanation = getString(R.string.help_move_desc),
                disabledReason = moveDisabled,
            ),
            HelpLayerItem(
                anchor = "left",
                view = binding.btnGameLeft,
                label = getString(ContentR.string.game_move_left),
                explanation = getString(R.string.help_move_desc),
                disabledReason = moveDisabled,
            ),
            HelpLayerItem(
                anchor = "skip",
                view = binding.btnGameSkip,
                label = getString(ContentR.string.game_skip_turn),
                explanation = getString(R.string.help_skip_desc),
                disabledReason = moveDisabled,
            ),
            HelpLayerItem(
                anchor = "right",
                view = binding.btnGameRight,
                label = getString(ContentR.string.game_move_right),
                explanation = getString(R.string.help_move_desc),
                disabledReason = moveDisabled,
            ),
            HelpLayerItem(
                anchor = "down",
                view = binding.btnGameDown,
                label = getString(ContentR.string.game_move_down),
                explanation = getString(R.string.help_move_desc),
                disabledReason = moveDisabled,
            ),
        )
        helpLayer.show(
            title = getString(ContentR.string.game_help_title),
            overviewText = introText,
            items = items,
            initialAnchor = target.anchor,
            fullHelpLabel = getString(R.string.help_full_rules),
            onFullHelp = { openHelp("android.MainActivity") },
        )
    }

    private fun openFocusedHelp() {
        val anchor = when (currentFocus) {
            binding.btnGameBack -> "back"
            boardView -> "board-view"
            binding.btnGameReset -> "reset"
            binding.btnGameAbout -> "about"
            binding.btnGameMode -> "mode"
            binding.btnGameType -> "board"
            binding.btnGameRestartLevel -> "restart"
            binding.btnGameUp -> "up"
            binding.btnGameLeft -> "left"
            binding.btnGameSkip -> "skip"
            binding.btnGameRight -> "right"
            binding.btnGameDown -> "down"
            else -> null
        }
        openHelpLayer(anchor)
    }

    private fun dismissOpenDialogs() {
        feedbackDialog?.dismiss()
        if (::helpLayer.isInitialized) {
            helpLayer.dismiss()
        }
        if (::modeMenuManager.isInitialized) {
            modeMenuManager.dismiss()
        }
        if (::typeMenuManager.isInitialized) {
            typeMenuManager.dismiss()
        }
        if (::rankingsDialogManager.isInitialized) {
            rankingsDialogManager.dismiss()
        }
        if (::personalRecordsDialogManager.isInitialized) {
            personalRecordsDialogManager.dismiss()
        }
        if (::runSummaryDialogManager.isInitialized) {
            runSummaryDialogManager.dismiss()
        }
    }

    private fun isActionControlFocused(): Boolean {
        val focused = currentFocus ?: return false
        return focused === binding.btnGameBack ||
            focused === binding.btnGameReset ||
            focused === binding.btnGameRestartLevel ||
            focused === binding.btnGameHelp ||
            focused === binding.btnGameAbout ||
            focused === binding.btnGameRecords ||
            focused === binding.btnGameRankings ||
            focused === binding.btnGameMode ||
            focused === binding.btnGameType ||
            focused === binding.btnGameUp ||
            focused === binding.btnGameDown ||
            focused === binding.btnGameLeft ||
            focused === binding.btnGameRight ||
            focused === binding.btnGameSkip
    }

    private fun currentMode(): GameMode = when (val current = viewModel.state.value) {
        is GameUiState.Ready -> current.mode
        is GameUiState.InvalidBoard -> current.mode
        is GameUiState.Error -> current.mode
        GameUiState.Loading -> GameMode.CLASSIC
    }

    private fun currentGameType(): GameType = when (val current = viewModel.state.value) {
        is GameUiState.Ready -> current.gameType
        is GameUiState.InvalidBoard -> current.gameType
        is GameUiState.Error -> current.gameType
        GameUiState.Loading -> GameType.SQUARE_GROWING
    }

    private fun handleResetAction() {
        val controls = GameSessionUiPolicy.controlsFor(viewModel.state.value)
        if (!controls.resetButtonEnabled) return
        cancelAutoAdvance()
        val ready = viewModel.state.value as? GameUiState.Ready
        if (ready == null) {
            viewModel.startNewGame()
            return
        }
        when (ready.levelState.status) {
            GameStatus.LEVEL_WON -> viewModel.advanceLevel()
            GameStatus.GAME_OVER -> viewModel.restartLevel()
            GameStatus.PLAYING -> viewModel.startNewGame()
        }
    }

    private fun render(state: GameUiState) {
        val controls = GameSessionUiPolicy.controlsFor(state)
        if (!controls.allowBoardMovementFocus && boardView.isBoardMovementFocused()) {
            boardView.setBoardMovementFocused(false)
        }
        applyControlsPolicy(controls)
        when (state) {
            GameUiState.Loading -> renderLoading()
            is GameUiState.Ready -> renderReady(state)
            is GameUiState.InvalidBoard -> renderInvalidBoard(state)
            is GameUiState.Error -> renderError(state)
        }
        updateStatusBanner(state)
    }

    private fun applyControlsPolicy(controls: com.sza.knc.android.ui.game.helpers.SessionControlsPolicy) {
        setMoveControlsEnabled(controls.moveControlsEnabled)
        binding.btnGameMode.isEnabled = controls.selectorsEnabled
        binding.btnGameType.isEnabled = controls.selectorsEnabled
        binding.btnGameReset.isEnabled = controls.resetButtonEnabled
        binding.btnGameReset.setText(resetActionTextRes(controls.resetAction))
        applyResetButtonRole(destructive = controls.resetDestructive)
        binding.btnGameRestartLevel.isVisible = controls.showRestartLevelButton
    }

    private fun renderLoading() {
        binding.txtGameBoardPlaceholder.isVisible = true
        binding.txtGameBoardPlaceholder.setText(ContentR.string.game_loading)
        boardView.setRenderState(null)
        cancelAutoAdvance()
    }

    private fun renderReady(ready: GameUiState.Ready) {
        binding.txtGameBoardPlaceholder.isVisible = false
        boardView.setRenderState(renderMapper.map(ready, accessibilityLabels))
        binding.txtGameLevel.text = getString(ContentR.string.game_level, ready.levelNumber)
        binding.txtGameScore.text = getString(ContentR.string.game_score, ready.score)
        binding.txtGameBest.text = getString(ContentR.string.game_best_score, ready.bestScore)
        binding.txtGameTurns.text = getString(ContentR.string.game_turns, ready.turns)
        bindModeAndTypeLabels(ready.mode, ready.gameType)
        if (ready.recordsResetNotice) {
            Toast.makeText(this, ContentR.string.records_corrupted_reset, Toast.LENGTH_SHORT).show()
            viewModel.dismissRecordsResetNotice()
        }
        val summary = ready.runSummary
        if (summary != null && ready.levelState.status == GameStatus.GAME_OVER && !runSummaryDialogManager.isOpen) {
            runSummaryDialogManager.show(
                summary = summary,
                onRestartLevel = {
                    viewModel.dismissRunSummary()
                    viewModel.restartLevel()
                },
                onNewGame = {
                    viewModel.dismissRunSummary()
                    viewModel.startNewGame()
                },
                onDismiss = { viewModel.dismissRunSummary() },
            )
        } else if (summary == null && ::runSummaryDialogManager.isInitialized && runSummaryDialogManager.isOpen) {
            runSummaryDialogManager.dismiss()
        }
        maybeShowOutcomeToast(ready)
        maybeScheduleAutoAdvance(ready)
    }

    private fun renderInvalidBoard(state: GameUiState.InvalidBoard) {
        binding.txtGameBoardPlaceholder.isVisible = true
        binding.txtGameBoardPlaceholder.setText(ContentR.string.game_status_invalid_board)
        boardView.setRenderState(null)
        bindModeAndTypeLabels(state.mode, state.gameType)
        cancelAutoAdvance()
    }

    private fun renderError(state: GameUiState.Error) {
        binding.txtGameBoardPlaceholder.isVisible = true
        binding.txtGameBoardPlaceholder.setText(ContentR.string.game_status_storage_reset)
        boardView.setRenderState(null)
        bindModeAndTypeLabels(state.mode, state.gameType)
        cancelAutoAdvance()
    }

    private fun bindModeAndTypeLabels(mode: GameMode, gameType: GameType) {
        val modeLabel = getString(GameModeMenuManager.labelRes(mode))
        binding.btnGameMode.text = modeLabel
        binding.btnGameMode.contentDescription =
            getString(ContentR.string.game_mode_button_content_description, modeLabel)

        val typeLabel = getString(GameTypeMenuManager.labelRes(gameType))
        binding.btnGameType.text = typeLabel
        binding.btnGameType.contentDescription =
            getString(R.string.game_type_button_content_description, typeLabel)
    }

    private fun updateStatusBanner(state: GameUiState) {
        val bannerText = when {
            state is GameUiState.InvalidBoard -> {
                val reasons = state.errors.joinToString(", ") { validationErrorText(it) }
                getString(R.string.game_invalid_board_reason, reasons)
            }
            ::boardView.isInitialized && boardView.isBoardMovementFocused() ->
                getString(R.string.game_board_focus_active)
            ::boardView.isInitialized && boardView.isFocused ->
                getString(R.string.game_board_focus_hint)
            state is GameUiState.Ready && state.unreadableBoardWarning ->
                getString(ContentR.string.game_unreadable_board_warning)
            else -> null
        }
        binding.txtGameStatusBanner.isVisible = bannerText != null
        binding.txtGameStatusBanner.text = bannerText.orEmpty()
    }

    private fun validationErrorText(error: GameBoardValidationError): String = when (error) {
        GameBoardValidationError.INVALID_SIZE -> getString(R.string.game_invalid_board_invalid_size)
        GameBoardValidationError.MISSING_PLAYER -> getString(R.string.game_invalid_board_missing_player)
        GameBoardValidationError.MISSING_KRYVAVITSA -> getString(R.string.game_invalid_board_missing_kryvavitsa)
        GameBoardValidationError.MISSING_EXIT -> getString(R.string.game_invalid_board_missing_exit)
        GameBoardValidationError.EXIT_NOT_REACHABLE -> getString(R.string.game_invalid_board_exit_unreachable)
        GameBoardValidationError.KRYVAVITSA_NOT_REACHABLE -> getString(R.string.game_invalid_board_kryvavitsa_unreachable)
        GameBoardValidationError.PLAYER_START_ADJACENT_TO_ENEMY -> getString(R.string.game_invalid_board_adjacent_enemy)
    }

    private fun setMoveControlsEnabled(enabled: Boolean) {
        binding.btnGameUp.isEnabled = enabled
        binding.btnGameDown.isEnabled = enabled
        binding.btnGameLeft.isEnabled = enabled
        binding.btnGameRight.isEnabled = enabled
        binding.btnGameSkip.isEnabled = enabled
    }

    private fun resetActionTextRes(action: ResetButtonAction): Int = when (action) {
        ResetButtonAction.NEXT_LEVEL -> ContentR.string.game_next_level
        ResetButtonAction.RESTART_LEVEL -> ContentR.string.game_restart_level
        ResetButtonAction.NEW_GAME -> ContentR.string.game_new_game
    }

    private fun applyResetButtonRole(destructive: Boolean) {
        val button = binding.btnGameReset
        if (destructive) {
            button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.delete_button))
            button.setTextColor(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.knc_widget_text)))
        } else {
            button.backgroundTintList = defaultResetTint
            defaultResetTextColors?.let(button::setTextColor)
        }
    }

    private fun maybeShowOutcomeToast(ready: GameUiState.Ready) {
        if (!GameSessionUiPolicy.shouldShowOutcomeToast(ready, lastShownOutcomeKey)) return
        lastShownOutcomeKey = GameSessionUiPolicy.outcomeFeedbackKey(ready)
        // The next board replaces a won one after AUTO_ADVANCE_DELAY_MS, so the level change needs words.
        val message = if (ready.levelState.status == GameStatus.LEVEL_WON) {
            getString(ContentR.string.game_level_complete_toast, ready.levelNumber)
        } else {
            getString(ContentR.string.game_defeat_toast)
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun maybeScheduleAutoAdvance(ready: GameUiState.Ready) {
        if (ready.levelState.status != GameStatus.LEVEL_WON) {
            cancelAutoAdvance()
            return
        }
        val targetBoardId = GameSessionUiPolicy.autoAdvanceTargetBoardId(ready, scheduledAutoAdvanceBoardId)
            ?: return
        if (autoAdvanceJob?.isActive == true && scheduledAutoAdvanceBoardId == targetBoardId) return

        cancelAutoAdvance()
        scheduledAutoAdvanceBoardId = targetBoardId
        autoAdvanceJob = lifecycleScope.launch {
            delay(AUTO_ADVANCE_DELAY_MS)
            if (GameSessionUiPolicy.canAutoAdvanceFire(viewModel.state.value, targetBoardId)) {
                viewModel.advanceLevel(expectedBoardInstanceId = targetBoardId)
            }
        }
    }

    private fun cancelAutoAdvance() {
        autoAdvanceJob?.cancel()
        autoAdvanceJob = null
        scheduledAutoAdvanceBoardId = null
    }

    private fun isGamepadMotionEvent(event: MotionEvent): Boolean =
        (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD

    private fun focusMoveToDirection(focusDirection: Int): GameDirection? = when (focusDirection) {
        View.FOCUS_UP -> GameDirection.UP
        View.FOCUS_DOWN -> GameDirection.DOWN
        View.FOCUS_LEFT -> GameDirection.LEFT
        View.FOCUS_RIGHT -> GameDirection.RIGHT
        else -> null
    }

    private fun restoreBoardTransientState(savedInstanceState: Bundle) {
        lastShownOutcomeKey = savedInstanceState.getString(KEY_LAST_OUTCOME_FEEDBACK_KEY)
        if (!::boardView.isInitialized) return
        val introKey = if (savedInstanceState.containsKey(KEY_RENDERED_INTRO_KEY)) {
            savedInstanceState.getInt(KEY_RENDERED_INTRO_KEY)
        } else {
            null
        }
        val turnKey = if (savedInstanceState.containsKey(KEY_ANIMATED_TURN_KEY)) {
            savedInstanceState.getInt(KEY_ANIMATED_TURN_KEY)
        } else {
            null
        }
        val movementFocused = savedInstanceState.getBoolean(KEY_BOARD_MOVEMENT_FOCUSED, false)
        boardView.restoreTransientViewState(
            introHighlightKey = introKey,
            animatedTurnKey = turnKey,
            movementFocused = movementFocused,
        )
        if (movementFocused) {
            boardView.requestFocus()
        }
    }

    companion object {
        private const val AUTO_ADVANCE_DELAY_MS = 1_000L
        private const val KEY_RENDERED_INTRO_KEY = "knc.board.rendered_intro_key"
        private const val KEY_ANIMATED_TURN_KEY = "knc.board.animated_turn_key"
        private const val KEY_BOARD_MOVEMENT_FOCUSED = "knc.board.movement_focused"
        private const val KEY_LAST_OUTCOME_FEEDBACK_KEY = "knc.session.last_outcome_feedback_key"
    }
}
