package com.sza.knc.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.sza.knc.content.ContentHelp
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.MemoryLeaderboardGuestStorage
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import com.sza.knc.desktop.DesktopActivationHandle
import com.sza.knc.desktop.DesktopSingleInstance
import com.sza.knc.desktop.game.DesktopGameSession
import com.sza.knc.desktop.game.DesktopGameState
import com.sza.knc.desktop.game.DesktopNotice
import com.sza.knc.desktop.game.DesktopSavedState
import com.sza.knc.desktop.game.DesktopSettingsPage
import com.sza.knc.desktop.game.DesktopThemeMode
import com.sza.knc.desktop.game.DesktopWindowBounds
import com.sza.knc.desktop.game.DesktopWindowPlacement
import com.sza.knc.desktop.game.DesktopWindowStart
import java.awt.ComponentOrientation
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private val ROW_PADDING = 12.dp
private val ROW_VERTICAL_PADDING = 6.dp
private val BOARD_PADDING = 8.dp
private val HELP_GLYPH = 32.dp
private val TOOLTIP_PADDING = 6.dp
private const val STATUS_SEPARATOR = "   "
private const val SYSTEM_THEME_POLL_MS = 1500L
private const val AUTO_ADVANCE_DELAY_MS = 1_000L

/** The modal dialog that is open over the window, if any. */
private sealed interface DesktopDialogRequest {
    data object Diagnostics : DesktopDialogRequest

    data object PersonalRecords : DesktopDialogRequest

    data object Rankings : DesktopDialogRequest

    data class ConfirmNewRun(val gameType: GameType, val changesBoard: Boolean) : DesktopDialogRequest
}

/** The window's commands; every one is a single call into the session. */
private class GameCommands(
    private val session: DesktopGameSession,
    private val show: (DesktopGameState) -> Unit,
    private val openDialog: (DesktopDialogRequest) -> Unit,
) {
    fun move(direction: GameDirection) = show(session.move(direction))

    fun skip() = show(session.skipTurn())

    fun continueAfterOutcome() = show(session.continueAfterOutcome())

    fun autoAdvanceIfUnchanged(expectedBoardKey: List<Any>) = show(session.autoAdvanceIfUnchanged(expectedBoardKey))

    fun restart() = show(session.restartLevel())

    fun selectMode(mode: GameMode) = show(session.selectMode(mode))

    /** A new run discards progress, so it is confirmed whenever there is progress to lose. */
    fun requestNewRun(gameType: GameType) {
        val current = session.state
        if (current.hasProgress) {
            openDialog(DesktopDialogRequest.ConfirmNewRun(gameType, changesBoard = gameType != current.gameType))
        } else {
            startNewRun(gameType)
        }
    }

    fun startNewRun(gameType: GameType) = show(session.newRun(gameType))

    fun resetPersonalRecords() = show(session.resetPersonalRecords())

    fun dismissRunSummary() = show(session.dismissRunSummary())
}

private data class PlacementSample(
    val placement: WindowPlacement,
    val minimized: Boolean,
    val position: WindowPosition,
    val size: DpSize,
)

/** The game window (WINDOWS-UI 0.15): native caption and menu bar, status rows and the board. */
@Composable
fun ApplicationScope.DesktopGameWindow(
    session: DesktopGameSession,
    initialSaved: DesktopSavedState,
    stamp: BuildStamp,
    artwork: DesktopArtwork,
    start: DesktopWindowStart,
    activationHandle: DesktopActivationHandle?,
    onPlacementChanged: (DesktopWindowPlacement) -> Unit,
    onPreferencesChanged: (String?, DesktopThemeMode, DesktopSettingsPage, DesktopWindowBounds?) -> Unit,
    onClosing: () -> Unit,
    leaderboardClient: LeaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(enabled = false, baseUrl = "", edition = "desktop"),
        guestStorage = MemoryLeaderboardGuestStorage(),
        transport = NoOpLeaderboardHttpTransport,
        idGenerator = { "disabled" },
    ),
    lastSubmissionFeedback: StateFlow<LeaderboardSubmissionFeedback> =
        MutableStateFlow(LeaderboardSubmissionFeedback.None),
    onSoundChanged: (Boolean) -> Unit = {},
) {
    var game by remember { mutableStateOf(session.state) }
    var dialog by remember { mutableStateOf<DesktopDialogRequest?>(null) }
    var languageCode by remember { mutableStateOf(initialSaved.languageCode) }
    var soundEnabled by remember { mutableStateOf(initialSaved.soundEnabled) }
    var themeMode by remember { mutableStateOf(initialSaved.themeMode) }
    var systemDark by remember { mutableStateOf(false) }
    var highContrast by remember { mutableStateOf(DesktopPalette.isHighContrast()) }
    var settingsOpen by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf(initialSaved.settingsPage) }
    var settingsBounds by remember { mutableStateOf(initialSaved.settingsWindow) }
    var settingsRaiseTick by remember { mutableIntStateOf(0) }

    val strings = remember(languageCode) { DesktopStrings.forPreference(languageCode) }
    val chrome = remember(themeMode, systemDark, highContrast) {
        DesktopPalette.chrome(themeMode, systemDark, highContrast)
    }
    val boardSprites = artwork.sprites(game.mode)
    val historical = HistoricalArtwork.forMode(game.mode.name)
    val boardColors = remember(game.mode, highContrast, boardSprites) {
        val colors = DesktopPalette.board(game.mode, highContrast)
        if (historical != null && boardSprites != null) colors.copy(floor = DesktopPalette.parseHex(historical.floorColor))
        else colors
    }
    var showArtworkNotice by remember(game.mode) { mutableStateOf(historical != null && boardSprites == null) }
    LaunchedEffect(game.mode) {
        if (showArtworkNotice) {
            delay(3_500)
            showArtworkNotice = false
        }
    }
    val lastSubmission by lastSubmissionFeedback.collectAsState()
    val pressedKeys = remember { mutableSetOf<Key>() }
    val boardFocus = remember { FocusRequester() }
    var helpFocused by remember { mutableStateOf(false) }
    var helpAnchor by remember { mutableStateOf<String?>(null) }
    val helpRegistry = remember { DesktopHelpRegistry() }
    val commands = remember(session) {
        GameCommands(session = session, show = { game = it }, openDialog = { dialog = it })
    }
    fun openGameHelp(anchor: String? = null) {
        val target = ContentHelp.resolve("desktop.DesktopGameWindow", anchor) ?: return
        helpAnchor = target.anchor
        helpRegistry.open()
    }
    fun closeGameHelp() {
        helpAnchor = null
        helpRegistry.close(boardFocus)
    }
    val windowState = rememberWindowState(
        placement = if (start.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = WindowPosition(start.bounds.x.dp, start.bounds.y.dp),
        size = DpSize(start.bounds.width.dp, start.bounds.height.dp),
    )
    val closeWindow = {
        onClosing()
        exitApplication()
    }
    val openOrRaiseSettings: (DesktopSettingsPage?) -> Unit = { targetPage ->
        if (targetPage != null) {
            settingsPage = targetPage
            onPreferencesChanged(languageCode, themeMode, targetPage, settingsBounds)
        }
        if (settingsOpen) {
            settingsRaiseTick++
        } else {
            settingsOpen = true
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        val key = event.key
        if (event.type == KeyEventType.KeyUp) {
            pressedKeys.remove(key)
            return false
        }
        if (event.type != KeyEventType.KeyDown) return false
        if (helpRegistry.isOpen) {
            val bareF1 = key == Key.F1 && !event.isCtrlPressed && !event.isAltPressed &&
                !event.isMetaPressed && !event.isShiftPressed
            if (key == Key.Escape || bareF1) {
                if (pressedKeys.add(key)) closeGameHelp()
                return true
            }
            return false
        }
        if (helpFocused && (key == Key.Spacebar || key == Key.Enter || key == Key.NumPadEnter)) return false
        val command = DesktopKeyMap.commandFor(key, event.isCtrlPressed, event.isAltPressed, event.isMetaPressed)
            ?: return false
        if (command == DesktopKeyCommand.HELP && event.isShiftPressed) return false
        // A held key repeats KeyDown; one press is one command.
        if (!pressedKeys.add(key)) return true
        when (command) {
            DesktopKeyCommand.MOVE_UP,
            DesktopKeyCommand.MOVE_DOWN,
            DesktopKeyCommand.MOVE_LEFT,
            DesktopKeyCommand.MOVE_RIGHT,
            -> command.direction?.let { commands.move(it) }
            DesktopKeyCommand.SKIP_TURN -> commands.skip()
            DesktopKeyCommand.CONTINUE -> commands.continueAfterOutcome()
            DesktopKeyCommand.RESTART_LEVEL -> commands.restart()
            DesktopKeyCommand.NEW_GAME -> commands.requestNewRun(game.gameType)
            DesktopKeyCommand.MODE_CLASSIC -> commands.selectMode(GameMode.CLASSIC)
            DesktopKeyCommand.MODE_KRYVAVITSA -> commands.selectMode(GameMode.KRYVAVITSA)
            DesktopKeyCommand.MODE_CONTRAST -> commands.selectMode(GameMode.CONTRAST)
            DesktopKeyCommand.SETTINGS -> openOrRaiseSettings(null)
            DesktopKeyCommand.HELP -> openGameHelp(if (helpFocused) null else helpRegistry.focusedAnchor)
        }
        return true
    }

    Window(
        onCloseRequest = closeWindow,
        state = windowState,
        title = strings.content("game_title"),
        icon = artwork.appIcon,
        undecorated = false,
        onPreviewKeyEvent = { event -> onKey(event) },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(start.minWidth, start.minHeight)
            boardFocus.requestFocus()
        }
        LaunchedEffect(strings.isRightToLeft) {
            window.jMenuBar?.applyComponentOrientation(
                if (strings.isRightToLeft) ComponentOrientation.RIGHT_TO_LEFT else ComponentOrientation.LEFT_TO_RIGHT,
            )
            window.jMenuBar?.revalidate()
        }
        LaunchedEffect(themeMode) {
            while (isActive) {
                systemDark = withContext(Dispatchers.IO) { DesktopSystemTheme.isSystemDark() }
                delay(SYSTEM_THEME_POLL_MS)
            }
        }
        LaunchedEffect(game.status, game.boardKey) {
            if (game.status == GameStatus.LEVEL_WON) {
                val targetBoardKey = game.boardKey
                delay(AUTO_ADVANCE_DELAY_MS)
                commands.autoAdvanceIfUnchanged(targetBoardKey)
            }
        }
        DisposableEffect(window, activationHandle) {
            activationHandle?.setActivationHandler {
                DesktopSingleInstance.restoreForegroundWindow(window)
            }
            onDispose {
                activationHandle?.setActivationHandler { }
            }
        }
        DisposableEffect(window) {
            val focusListener = object : WindowAdapter() {
                override fun windowLostFocus(event: WindowEvent) {
                    pressedKeys.clear()
                }
            }
            window.addWindowFocusListener(focusListener)
            onDispose { window.removeWindowFocusListener(focusListener) }
        }
        DisposableEffect(Unit) {
            val toolkit = Toolkit.getDefaultToolkit()
            val contrastListener = PropertyChangeListener { highContrast = DesktopPalette.isHighContrast() }
            toolkit.addPropertyChangeListener(DesktopPalette.HIGH_CONTRAST_PROPERTY, contrastListener)
            onDispose { toolkit.removePropertyChangeListener(DesktopPalette.HIGH_CONTRAST_PROPERTY, contrastListener) }
        }
        LaunchedEffect(windowState) {
            var normal = start.bounds
            snapshotFlow {
                PlacementSample(windowState.placement, windowState.isMinimized, windowState.position, windowState.size)
            }.collect { sample ->
                val position = sample.position
                val floating = sample.placement == WindowPlacement.Floating && !sample.minimized
                if (floating && position.isSpecified && sample.size.isSpecified) {
                    normal = DesktopWindowBounds(
                        x = position.x.value.roundToInt(),
                        y = position.y.value.roundToInt(),
                        width = sample.size.width.value.roundToInt(),
                        height = sample.size.height.value.roundToInt(),
                    )
                }
                onPlacementChanged(DesktopWindowPlacement(normal, sample.placement == WindowPlacement.Maximized))
            }
        }

        DesktopMenuBar(
            game = game,
            strings = strings,
            commands = commands,
            leaderboardEnabled = leaderboardClient.config.isActive,
            soundEnabled = soundEnabled,
            onSoundChanged = { enabled ->
                soundEnabled = enabled
                onSoundChanged(enabled)
            },
            onHelp = { openGameHelp() },
            onDialog = { dialog = it },
            onOpenSettings = { page -> openOrRaiseSettings(page) },
            onExit = closeWindow,
        )
        DesktopTheme(chrome = chrome, rightToLeft = strings.isRightToLeft) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = helpRegistry.contentFocusModifier().fillMaxSize()) {
                    StatusRow(
                        game = game,
                        strings = strings,
                        chrome = chrome,
                        helpIcon = artwork.helpIcon,
                        helpRegistry = helpRegistry,
                        helpModifier = Modifier
                            .onFocusChanged { helpFocused = it.isFocused }
                            .onGloballyPositioned { helpRegistry.helpButtonBounds = it.boundsInRoot() },
                        onHelp = { openGameHelp() },
                    )
                    MessageRow(
                        game = game,
                        strings = strings,
                        chrome = chrome,
                        helpRegistry = helpRegistry,
                        onContinue = commands::continueAfterOutcome,
                    )
                    if (showArtworkNotice) {
                        Text(strings.content("game_mode_artwork_unavailable"), color = chrome.text)
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(BOARD_PADDING)) {
                        // The board keeps its own geometry in right-to-left locales and is content-coloured (APP-STYLE s5).
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            DesktopBoard(
                                game = game,
                                colors = boardColors,
                                sprites = boardSprites,
                                description = boardDescription(game, strings),
                                focusRequester = boardFocus,
                                onDirection = commands::move,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .desktopHelpAnchor(
                                        registry = helpRegistry,
                                        id = "board",
                                        order = 4,
                                        label = strings.content("game_board_content_description"),
                                        text = strings["help_game_board_desc"],
                                    ),
                            )
                        }
                    }
                }
                if (helpRegistry.isOpen) {
                    DesktopHelpOverlay(
                        title = strings.content("game_help_title"),
                        strings = strings,
                        chrome = chrome,
                        helpMark = artwork.appIcon,
                        helpIcon = artwork.helpIcon,
                        registry = helpRegistry,
                        initialAnchor = helpAnchor,
                        onDismiss = ::closeGameHelp,
                    ) {
                        val mod = ContentMods.byGameMode(game.mode.name) ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
                        if (mod != null) {
                            Text(text = strings.content(mod.helpStringKeys.intro), style = MaterialTheme.typography.body1)
                            SectionTitle(strings.content("game_help_rules_title"))
                            val rules = strings.content(mod.helpStringKeys.rules).lines() +
                                strings.content("game_help_notes").lines() +
                                GameMode.entries.map { modeDescription(it, strings) }
                            rules.filter { it.isNotBlank() }.forEach { Paragraph(it) }
                            SectionTitle(strings.content("game_help_legend_title"))
                            val legend = listOf(
                                Triple(DesktopLegendItem.PLAYER, mod.assets.legendPlayer, mod.helpStringKeys.legendPlayer),
                                Triple(DesktopLegendItem.KRYVAVITSA, mod.assets.legendKryvavitsa, mod.helpStringKeys.legendKryvavitsa),
                                Triple(DesktopLegendItem.SHADOW, mod.assets.legendShadow, mod.helpStringKeys.legendShadow),
                                Triple(DesktopLegendItem.EXIT, mod.assets.legendExit, mod.helpStringKeys.legendExit),
                                Triple(DesktopLegendItem.WALL, mod.assets.legendWall, mod.helpStringKeys.legendWall),
                            )
                            legend.forEach { (item, assetId, textKey) ->
                                val text = strings.content(textKey)
                                if (item == DesktopLegendItem.SHADOW && boardSprites?.historical != null) {
                                    boardSprites.shadowVariants.forEach { LegendRow(item, it, text, boardColors, boardSprites) }
                                } else {
                                    val painter = artwork.legend(assetId).takeIf { historical == null }
                                    LegendRow(item, painter, text, boardColors, boardSprites)
                                }
                            }
                        }
                        SectionTitle(strings["help_keys_title"])
                        HELP_KEY_LINES.forEach { Paragraph(strings[it]) }
                    }
                }
            }
        }

        if (settingsOpen) {
            DesktopSettingsWindow(
                owner = window,
                raiseTick = settingsRaiseTick,
                selectedPage = settingsPage,
                savedBounds = settingsBounds,
                languageCode = languageCode,
                themeMode = themeMode,
                highContrast = highContrast,
                game = game,
                strings = strings,
                stamp = stamp,
                chrome = chrome,
                artwork = artwork,
                onSelectPage = { page ->
                    settingsPage = page
                    onPreferencesChanged(languageCode, themeMode, page, settingsBounds)
                },
                onLanguageChanged = { newCode ->
                    languageCode = newCode
                    onPreferencesChanged(newCode, themeMode, settingsPage, settingsBounds)
                },
                onThemeModeChanged = { newMode ->
                    themeMode = newMode
                    onPreferencesChanged(languageCode, newMode, settingsPage, settingsBounds)
                },
                onSelectGameMode = commands::selectMode,
                onRequestBoardType = commands::requestNewRun,
                onShowHelp = {
                    openGameHelp()
                    DesktopSingleInstance.restoreForegroundWindow(window)
                },
                onOpenDiagnostics = { dialog = DesktopDialogRequest.Diagnostics },
                onBoundsChanged = { updatedBounds ->
                    settingsBounds = updatedBounds
                    onPreferencesChanged(languageCode, themeMode, settingsPage, updatedBounds)
                },
                onClose = { settingsOpen = false },
            )
        }

        when (val open = dialog) {
            null -> {
                val summary = game.runSummary
                if (summary != null && game.status == GameStatus.GAME_OVER) {
                    DesktopRunSummaryDialog(
                        owner = window,
                        strings = strings,
                        summary = summary,
                        chrome = chrome,
                        onRestartLevel = commands::restart,
                        onNewGame = { commands.startNewRun(game.gameType) },
                        onClose = commands::dismissRunSummary,
                    )
                }
            }
            DesktopDialogRequest.Diagnostics -> DesktopDiagnosticsDialog(
                owner = window,
                strings = strings,
                stamp = stamp,
                game = game,
                chrome = chrome,
                artwork = artwork,
                onClose = { dialog = null },
            )
            DesktopDialogRequest.PersonalRecords -> DesktopPersonalRecordsDialog(
                owner = window,
                strings = strings,
                store = game.personalRecords,
                initialGameType = game.gameType,
                chrome = chrome,
                onResetRecords = commands::resetPersonalRecords,
                onClose = { dialog = null },
            )
            DesktopDialogRequest.Rankings -> DesktopRankingsDialog(
                owner = window,
                strings = strings,
                stamp = stamp,
                game = game,
                chrome = chrome,
                client = leaderboardClient,
                lastSubmission = lastSubmission,
                onClose = { dialog = null },
            )
            is DesktopDialogRequest.ConfirmNewRun -> DesktopConfirmDialog(
                owner = window,
                strings = strings,
                title = strings[if (open.changesBoard) "confirm_board_title" else "confirm_new_game_title"],
                message = strings[if (open.changesBoard) "confirm_board_message" else "confirm_new_game_message"],
                confirmLabel = strings["action_start_new_run"],
                chrome = chrome,
                onConfirm = {
                    dialog = null
                    commands.startNewRun(open.gameType)
                },
                onCancel = { dialog = null },
            )
        }
    }
}

/** The native menu bar: every command, with mnemonics and the keys the window handles shown beside them. */
@Composable
private fun FrameWindowScope.DesktopMenuBar(
    game: DesktopGameState,
    strings: DesktopStrings,
    commands: GameCommands,
    leaderboardEnabled: Boolean,
    soundEnabled: Boolean,
    onSoundChanged: (Boolean) -> Unit,
    onHelp: () -> Unit,
    onDialog: (DesktopDialogRequest) -> Unit,
    onOpenSettings: (DesktopSettingsPage?) -> Unit,
    onExit: () -> Unit,
) {
    val titles = DesktopMnemonics.assign(
        listOf(strings["menu_game"], strings["menu_board"], strings["menu_view"], strings["menu_help"]),
    )
    val gameItems = DesktopMnemonics.assign(
        buildList {
            add(strings.content("game_new_game"))
            add(strings.content("game_restart_level"))
            add(strings.content("game_skip_turn"))
            add(strings["action_continue"])
            add(strings.content("records_title"))
            if (leaderboardEnabled) {
                add(strings.content("leaderboard_menu_rankings"))
            }
            add(strings["menu_settings"])
            add(strings.content("game_feedback_sound"))
            add(strings["action_exit"])
        },
    )
    val boardItems = DesktopMnemonics.assign(listOf(strings["board_square"], strings["board_round"]))
    val modes = GameMode.entries
    val viewItems = DesktopMnemonics.assign(modes.map { modeDescription(it, strings) })
    val helpItems = DesktopMnemonics.assign(
        listOf(strings.content("game_help_title"), strings["menu_diagnostics"], strings["action_about"]),
    )
    MenuBar {
        Menu(text = titles[0].text, mnemonic = titles[0].mnemonic) {
            Item(
                text = gameItems[0].text,
                mnemonic = gameItems[0].mnemonic,
                shortcut = KeyShortcut(Key.N, ctrl = true),
                onClick = { commands.requestNewRun(game.gameType) },
            )
            Item(
                text = gameItems[1].text,
                enabled = game.status != GameStatus.LEVEL_WON,
                mnemonic = gameItems[1].mnemonic,
                shortcut = KeyShortcut(Key.R, ctrl = true),
                onClick = commands::restart,
            )
            Item(
                text = gameItems[2].text,
                enabled = game.canMove,
                mnemonic = gameItems[2].mnemonic,
                shortcut = KeyShortcut(Key.Spacebar),
                onClick = commands::skip,
            )
            Item(
                text = gameItems[3].text,
                enabled = game.status != GameStatus.PLAYING,
                mnemonic = gameItems[3].mnemonic,
                shortcut = KeyShortcut(Key.Enter),
                onClick = commands::continueAfterOutcome,
            )
            Separator()
            Item(
                text = gameItems[4].text,
                mnemonic = gameItems[4].mnemonic,
                onClick = { onDialog(DesktopDialogRequest.PersonalRecords) },
            )
            if (leaderboardEnabled) {
                Item(
                    text = gameItems[5].text,
                    mnemonic = gameItems[5].mnemonic,
                    onClick = { onDialog(DesktopDialogRequest.Rankings) },
                )
            }
            val settingsIndex = if (leaderboardEnabled) 6 else 5
            val soundIndex = settingsIndex + 1
            val exitIndex = settingsIndex + 2
            Item(
                text = gameItems[settingsIndex].text,
                mnemonic = gameItems[settingsIndex].mnemonic,
                shortcut = KeyShortcut(Key.Comma, ctrl = true),
                onClick = { onOpenSettings(null) },
            )
            CheckboxItem(
                text = gameItems[soundIndex].text,
                checked = soundEnabled,
                mnemonic = gameItems[soundIndex].mnemonic,
                onCheckedChange = onSoundChanged,
            )
            Separator()
            Item(text = gameItems[exitIndex].text, mnemonic = gameItems[exitIndex].mnemonic, onClick = onExit)
        }
        Menu(text = titles[1].text, mnemonic = titles[1].mnemonic) {
            listOf(GameType.SQUARE_GROWING, GameType.ROUND_FIXED).forEachIndexed { index, type ->
                RadioButtonItem(
                    text = boardItems[index].text,
                    selected = game.gameType == type,
                    mnemonic = boardItems[index].mnemonic,
                    onClick = { if (type != game.gameType) commands.requestNewRun(type) },
                )
            }
        }
        Menu(text = titles[2].text, mnemonic = titles[2].mnemonic) {
            modes.forEachIndexed { index, mode ->
                RadioButtonItem(
                    text = viewItems[index].text,
                    selected = game.mode == mode,
                    mnemonic = viewItems[index].mnemonic,
                    shortcut = MODE_KEYS.getOrNull(index)?.let { KeyShortcut(it, ctrl = true) },
                    onClick = { commands.selectMode(mode) },
                )
            }
        }
        Menu(text = titles[3].text, mnemonic = titles[3].mnemonic) {
            Item(
                text = helpItems[0].text,
                mnemonic = helpItems[0].mnemonic,
                shortcut = KeyShortcut(Key.F1),
                onClick = onHelp,
            )
            Separator()
            Item(
                text = helpItems[1].text,
                mnemonic = helpItems[1].mnemonic,
                onClick = { onDialog(DesktopDialogRequest.Diagnostics) },
            )
            Item(
                text = helpItems[2].text,
                mnemonic = helpItems[2].mnemonic,
                onClick = { onOpenSettings(DesktopSettingsPage.ABOUT) },
            )
        }
    }
}

private val MODE_KEYS = listOf(Key.One, Key.Two, Key.Three)

/** Level, score, turns, board type and mode; the help glyph stands at the trailing end (CONTEXT-HELP). */
@Composable
private fun StatusRow(
    game: DesktopGameState,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpIcon: Painter?,
    helpRegistry: DesktopHelpRegistry,
    helpModifier: Modifier,
    onHelp: () -> Unit,
) {
    val stats = game.levelState.stats
    val board = strings[if (game.gameType == GameType.SQUARE_GROWING) "board_square_short" else "board_round_short"]
    val parts = listOf(
        strings.contentFormat("game_level", game.levelNumber),
        strings.contentFormat("game_score", stats.score),
        strings.contentFormat("game_best_score", game.bestScore),
        strings.contentFormat("game_turns", stats.turns),
        board,
        strings.content(modeNameKey(game.mode)),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ROW_PADDING, vertical = ROW_VERTICAL_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = parts.joinToString(STATUS_SEPARATOR),
            style = MaterialTheme.typography.body1,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .weight(1f)
                .desktopHelpAnchor(
                    registry = helpRegistry,
                    id = "status",
                    order = 1,
                    label = strings["help_game_status_label"],
                    text = strings["help_game_status_desc"],
                ),
        )
        Spacer(modifier = Modifier.width(ROW_PADDING))
        DesktopHelpButton(strings, chrome, helpIcon, onHelp, helpModifier)
    }
}

// TooltipArea exposes the experimental TooltipPlacement in its signature (Compose Multiplatform 1.13.0).
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DesktopHelpButton(
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    glyph: Painter?,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = "${strings.content("game_context_help")} (F1)"
    var focused by remember { mutableStateOf(false) }
    TooltipArea(
        tooltip = {
            Surface(
                shape = RoundedCornerShape(TOOLTIP_PADDING),
                color = chrome.surface,
                contentColor = chrome.text,
                border = BorderStroke(1.dp, chrome.outline),
                elevation = TOOLTIP_PADDING,
            ) {
                Text(text = label, style = MaterialTheme.typography.caption, modifier = Modifier.padding(TOOLTIP_PADDING))
            }
        },
    ) {
        Box(
            modifier = modifier
                .onFocusChanged { focused = it.isFocused }
                .size(HELP_GLYPH)
                .clip(CircleShape)
                .border(BorderStroke(if (focused) 2.dp else 1.dp, if (focused) chrome.accent else chrome.outline), CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClickLabel = label, role = Role.Button, onClick = onHelp)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (glyph != null) {
                Image(glyph, contentDescription = null, modifier = Modifier.size(20.dp), colorFilter = ColorFilter.tint(chrome.text))
            } else {
                Text(text = "?", fontWeight = FontWeight.Bold, color = chrome.text)
            }
        }
    }
}

/** The one-line message: a notice, the outcome with its key, or the play hint. */
@Composable
private fun MessageRow(
    game: DesktopGameState,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpRegistry: DesktopHelpRegistry,
    onContinue: () -> Unit,
) {
    val outcome = game.status != GameStatus.PLAYING
    val emphasized = outcome || game.notice != DesktopNotice.None
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = messageFor(game, strings),
            style = MaterialTheme.typography.body2,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
            color = if (emphasized) chrome.text else chrome.mutedText,
            modifier = Modifier
                .weight(1f)
                .desktopHelpAnchor(
                    registry = helpRegistry,
                    id = "message",
                    order = 2,
                    label = strings["help_game_message_label"],
                    text = strings["help_game_message_desc"],
                )
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (outcome) {
            Spacer(modifier = Modifier.width(ROW_PADDING))
            val continueLabel = strings.content(
                if (game.status == GameStatus.LEVEL_WON) "game_next_level" else "game_restart_level",
            )
            // Not focusable: the keys stay with the board, and Enter does the same.
            Button(
                onClick = onContinue,
                modifier = Modifier
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = "continue",
                        order = 3,
                        label = continueLabel,
                        text = strings["help_game_continue_desc"],
                    )
                    .focusProperties { canFocus = false },
            ) {
                Text(continueLabel)
            }
        }
    }
}

private fun messageFor(game: DesktopGameState, strings: DesktopStrings): String {
    val notice = game.notice
    if (notice is DesktopNotice.StorageReset) {
        return notice.backupFileName?.let { strings.format("status_storage_reset", it) }
            ?: strings["status_storage_reset_plain"]
    }
    if (notice is DesktopNotice.RecordsReset) {
        return strings.content("records_corrupted_reset")
    }
    return when (game.status) {
        GameStatus.LEVEL_WON -> strings.contentFormat("game_level_complete_toast", game.levelNumber)
        GameStatus.GAME_OVER -> strings.content("game_defeat_toast") + " " + strings["status_lost_hint"]
        GameStatus.PLAYING -> strings["status_play_hint"]
    }
}

internal fun modeNameKey(mode: GameMode): String = "game_mode_${mode.name.lowercase()}"

/** "Name - what it changes", shared by the mode choices and the help. */
internal fun modeDescription(mode: GameMode, strings: DesktopStrings): String {
    val nameKey = modeNameKey(mode)
    return strings.content(nameKey) + " - " + strings.content("${nameKey}_hint")
}

private fun boardDescription(game: DesktopGameState, strings: DesktopStrings): String {
    val level = game.levelState
    val player = level.player.position
    return strings.contentFormat(
        "game_board_accessibility_summary",
        strings.content("game_cell_player"),
        player.row + 1,
        player.col + 1,
        level.board.width,
        level.board.height,
    )
}
