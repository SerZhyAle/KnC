package com.sza.knc.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import com.sza.knc.content.ContentHelp
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.game.RunSummary
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientOutcome
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardPanelState
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.desktop.DesktopLog
import com.sza.knc.desktop.diagnostics.DesktopDiagnosticsExporter
import com.sza.knc.desktop.game.DesktopGameState
import java.awt.Desktop
import java.awt.Window
import java.io.File
import java.io.IOException
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private const val HELP_WIDTH = 600
private const val HELP_HEIGHT = 660
private const val DIAG_WIDTH = 640
private const val DIAG_HEIGHT = 640
private const val CONFIRM_WIDTH = 460
private const val CONFIRM_HEIGHT = 240
private val DIALOG_PADDING = 20.dp
private val SECTION_GAP = 16.dp
private val LINE_GAP = 6.dp
private val BUTTON_GAP = 8.dp
private val LEGEND_ICON = 28.dp

/** The author block of ABOUT-PAGE rule 3: the same Latin name and address in every locale. */
const val AUTHOR_NAME = "Serhii Zhyhunenko"
const val AUTHOR_SITE = "https://sza.od.ua"

/** An owned, modal dialog centred on [owner] and kept on screen; Escape closes it (WINDOWS-UI s7). */
@Composable
private fun DesktopDialog(
    owner: Window,
    title: String,
    width: Int,
    height: Int,
    chrome: DesktopChromeColors,
    rightToLeft: Boolean,
    onClose: () -> Unit,
    onHelp: (() -> Unit)? = null,
    content: @Composable (Window) -> Unit,
) {
    val bounds = remember { DesktopScreens.centredOn(owner, width, height) }
    val state = rememberDialogState(
        position = WindowPosition(bounds.x.dp, bounds.y.dp),
        size = DpSize(bounds.width.dp, bounds.height.dp),
    )
    DialogWindow(
        onCloseRequest = onClose,
        state = state,
        title = title,
        undecorated = false,
        resizable = true,
        alwaysOnTop = false,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                onClose()
                true
            } else if (onHelp != null && event.key == Key.F1 && !event.isCtrlPressed &&
                !event.isAltPressed && !event.isMetaPressed && !event.isShiftPressed
            ) {
                if (event.type == KeyEventType.KeyUp) onHelp()
                true
            } else {
                false
            }
        },
    ) {
        DesktopTheme(chrome = chrome, rightToLeft = rightToLeft) { content(window) }
    }
}

/** The text column of a dialog over a right-aligned button row; [focusFirst] gets the focus. */
@Composable
private fun DialogLayout(
    focusFirst: FocusRequester,
    buttons: @Composable () -> Unit,
    header: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
    body: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxSize().padding(DIALOG_PADDING)) {
        header()
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            content = body,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = SECTION_GAP),
            horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP, Alignment.End),
        ) {
            buttons()
        }
    }
    LaunchedEffect(Unit) { focusFirst.requestFocus() }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.subtitle1,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = SECTION_GAP, bottom = LINE_GAP),
    )
}

@Composable
internal fun Paragraph(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = MaterialTheme.typography.body2, modifier = modifier.padding(bottom = LINE_GAP))
}

internal val HELP_KEY_LINES = listOf(
    "help_keys_move",
    "help_keys_skip",
    "help_keys_continue",
    "help_keys_restart",
    "help_keys_new_game",
    "help_keys_modes",
    "help_keys_settings",
    "help_keys_help",
)

@Composable
internal fun LegendRow(
    item: DesktopLegendItem,
    painter: Painter?,
    text: String,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = LINE_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (painter != null) {
            Image(painter = painter, contentDescription = null, modifier = Modifier.size(LEGEND_ICON))
        } else {
            DesktopLegendIcon(item = item, colors = colors, sprites = sprites, modifier = Modifier.size(LEGEND_ICON))
        }
        Spacer(modifier = Modifier.width(BUTTON_GAP * 2))
        Text(text = text, style = MaterialTheme.typography.body2)
    }
}

/**
 * Pre-send diagnostic review (DIAGNOSTIC-REPORT 0.16): shows redacted preview, size, and entry list
 * before user-confirmed save or handoff; cancels discard temporary archives cleanly.
 */
@Composable
fun DesktopDiagnosticsDialog(
    owner: Window,
    strings: DesktopStrings,
    stamp: BuildStamp,
    game: DesktopGameState,
    chrome: DesktopChromeColors,
    artwork: DesktopArtwork,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val prepared = remember(stamp, game.levelNumber, game.mode, game.gameType) {
        try {
            DesktopDiagnosticsExporter.prepare(stamp = stamp, game = game, locale = strings.locale)
        } catch (exception: Exception) {
            DesktopLog.warn("Diagnostic bundle preparation failed", exception)
            null
        }
    }
    var statusText by remember { mutableStateOf<String?>(null) }
    val helpRegistry = remember { DesktopHelpRegistry() }
    var helpAnchor by remember { mutableStateOf<String?>(null) }
    var helpButtonFocused by remember { mutableStateOf(false) }
    fun openHelp(anchor: String? = null) {
        val target = ContentHelp.resolve("desktop.DesktopDiagnosticsDialog", anchor) ?: return
        helpAnchor = target.anchor
        helpRegistry.open()
    }
    fun closeHelp() {
        helpAnchor = null
        helpRegistry.close(closeFocus)
    }

    DisposableEffect(prepared) {
        onDispose {
            if (prepared != null) {
                DesktopDiagnosticsExporter.discardTemp(prepared)
            }
        }
    }

    DesktopDialog(
        owner = owner,
        title = strings["diag_title"],
        width = DIAG_WIDTH,
        height = DIAG_HEIGHT,
        chrome = chrome,
        rightToLeft = strings.isRightToLeft,
        onClose = { if (helpRegistry.isOpen) closeHelp() else onClose() },
        onHelp = { if (helpRegistry.isOpen) closeHelp() else openHelp(if (helpButtonFocused) null else helpRegistry.focusedAnchor) },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            DialogLayout(
                focusFirst = closeFocus,
                modifier = helpRegistry.contentFocusModifier(),
                header = {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        DesktopHelpButton(
                            strings = strings,
                            chrome = chrome,
                            glyph = artwork.helpIcon,
                            onHelp = { openHelp() },
                            modifier = Modifier
                                .onFocusChanged { helpButtonFocused = it.isFocused }
                                .onGloballyPositioned { helpRegistry.helpButtonBounds = it.boundsInRoot() },
                        )
                    }
                },
                buttons = {
                    if (prepared != null) {
                        OutlinedButton(
                            modifier = Modifier.desktopHelpAnchor(
                                registry = helpRegistry,
                                id = "copy",
                                order = 4,
                                label = strings["diag_copy_json"],
                                text = strings["diag_help_copy"],
                            ),
                            onClick = {
                                if (DesktopDiagnosticsExporter.copyTextToClipboard(prepared.bundle.envelopeJson)) {
                                    statusText = strings["diag_copied_status"]
                                }
                            },
                        ) {
                            Text(strings["diag_copy_json"])
                        }
                        OutlinedButton(
                            modifier = Modifier.desktopHelpAnchor(
                                registry = helpRegistry,
                                id = "save",
                                order = 5,
                                label = strings["diag_save_zip"],
                                text = strings["diag_help_save"],
                            ),
                            onClick = {
                                val chosen = chooseZipDestination(owner, prepared.bundle.fileName)
                                if (chosen != null) {
                                    val saved = DesktopDiagnosticsExporter.saveCopyTo(prepared, chosen.toPath())
                                    statusText = strings.format("diag_saved_status", saved.toAbsolutePath().toString())
                                }
                            },
                        ) {
                            Text(strings["diag_save_zip"])
                        }
                        if (!prepared.bundle.exceedsMailCeiling) {
                            Button(
                                modifier = Modifier.desktopHelpAnchor(
                                    registry = helpRegistry,
                                    id = "email",
                                    order = 6,
                                    label = strings["diag_reveal_email"],
                                    text = strings["diag_help_email"],
                                ),
                                onClick = {
                                    val chosen = chooseZipDestination(owner, prepared.bundle.fileName)
                                    if (chosen != null) {
                                        val saved = DesktopDiagnosticsExporter.saveCopyTo(prepared, chosen.toPath())
                                        val handoff = DesktopDiagnosticsExporter.handoffMailOrReveal(stamp, saved)
                                        statusText = if (handoff.openedMailComposer) {
                                            strings.format("diag_mail_opened_status", saved.toAbsolutePath().toString())
                                        } else {
                                            strings.format("diag_no_mail_status", saved.toAbsolutePath().toString())
                                        }
                                    }
                                },
                            ) {
                                Text(strings["diag_reveal_email"])
                            }
                        }
                    }
                    OutlinedButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                        Text(strings["action_cancel"])
                    }
                },
            ) {
                if (prepared == null) {
                    Paragraph(strings["diag_error_status"])
                } else {
                    Paragraph(strings["diag_privacy_notice"])
                    Paragraph(
                        text = strings.format("diag_file_info", prepared.bundle.fileName, prepared.bundle.totalBytes),
                        modifier = Modifier.desktopHelpAnchor(
                            registry = helpRegistry,
                            id = "archive",
                            order = 1,
                            label = strings["help_diag_archive_label"],
                            text = strings["help_diag_archive_desc"],
                        ),
                    )
                    if (prepared.bundle.exceedsMailCeiling) {
                        Paragraph(strings["diag_ceiling_notice"])
                    }
                    SectionTitle(
                        text = strings["diag_entries_label"],
                        modifier = Modifier.desktopHelpAnchor(
                            registry = helpRegistry,
                            id = "entries",
                            order = 2,
                            label = strings["diag_entries_label"],
                            text = strings["help_diag_entries_desc"],
                        ),
                    )
                    prepared.bundle.entries.forEach { entry ->
                        val noteSuffix = entry.note?.let { " - $it" }.orEmpty()
                        Paragraph("- ${entry.name} (${entry.byteSize} B)$noteSuffix")
                    }
                    SectionTitle(strings["diag_preview_label"])
                    Text(
                        text = prepared.bundle.previewText,
                        style = MaterialTheme.typography.caption.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .fillMaxWidth()
                            .desktopHelpAnchor(
                                registry = helpRegistry,
                                id = "preview",
                                order = 3,
                                label = strings["diag_preview_label"],
                                text = strings["help_diag_preview_desc"],
                            )
                            .border(BorderStroke(1.dp, chrome.outline), RoundedCornerShape(4.dp))
                            .padding(8.dp),
                    )
                    statusText?.let { status ->
                        Spacer(modifier = Modifier.height(LINE_GAP * 2))
                        Text(text = status, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (helpRegistry.isOpen) {
                DesktopHelpOverlay(
                    title = strings["diag_title"],
                    strings = strings,
                    chrome = chrome,
                    helpMark = artwork.appIcon,
                    helpIcon = artwork.helpIcon,
                    registry = helpRegistry,
                    initialAnchor = helpAnchor,
                    onDismiss = ::closeHelp,
                ) {
                    Paragraph(strings["diag_privacy_notice"])
                    listOf(
                        "diag_copy_json" to "diag_help_copy",
                        "diag_save_zip" to "diag_help_save",
                        "diag_reveal_email" to "diag_help_email",
                    ).forEach { (nameKey, descKey) ->
                        SectionTitle(strings[nameKey])
                        Paragraph(strings[descKey])
                    }
                }
            }
        }
    }
}

private fun chooseZipDestination(owner: Window, suggestedName: String): File? {
    val chooser = JFileChooser()
    chooser.selectedFile = File(suggestedName)
    chooser.fileFilter = FileNameExtensionFilter("ZIP archives (*.zip)", "zip")
    return if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

/** Opens [address] in the default browser; called only from a click (ABOUT-PAGE rule 4). */
internal fun openInBrowser(address: String) {
    if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        DesktopLog.warn("No browser is available to open $address")
        return
    }
    try {
        Desktop.getDesktop().browse(URI(address))
    } catch (exception: IOException) {
        DesktopLog.warn("The browser could not open $address", exception)
    } catch (exception: UnsupportedOperationException) {
        DesktopLog.warn("The browser could not open $address", exception)
    } catch (exception: SecurityException) {
        DesktopLog.warn("The browser could not open $address", exception)
    }
}

/**
 * Confirmation before an irreversible command (APP-BEHAVIOUR rule 5, APP-STYLE section 4):
 * destructive button uses [DesktopChromeColors.danger], while Cancel holds the safe default focus.
 */
@Composable
fun DesktopConfirmDialog(
    owner: Window,
    strings: DesktopStrings,
    title: String,
    message: String,
    confirmLabel: String,
    chrome: DesktopChromeColors,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    DesktopDialog(
        owner = owner,
        title = title,
        width = CONFIRM_WIDTH,
        height = CONFIRM_HEIGHT,
        chrome = chrome,
        rightToLeft = strings.isRightToLeft,
        onClose = onCancel,
    ) {
        DialogLayout(
            focusFirst = cancelFocus,
            buttons = {
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = chrome.danger,
                        contentColor = chrome.onDanger,
                    ),
                ) {
                    Text(confirmLabel)
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.focusRequester(cancelFocus)) {
                    Text(strings["action_cancel"])
                }
            },
        ) {
            Text(text = title, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(LINE_GAP * 2))
            Text(text = message, style = MaterialTheme.typography.body1)
        }
    }
}

/** Scoped leaderboard dialog for Windows desktop with fallback, update hint, and guest deletion. */
@Composable
fun DesktopRankingsDialog(
    owner: Window,
    strings: DesktopStrings,
    stamp: BuildStamp,
    game: DesktopGameState,
    chrome: DesktopChromeColors,
    client: LeaderboardClient,
    lastSubmission: LeaderboardSubmissionFeedback,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val boardConfiguration = game.levelState.config.boardConfigurationId()
    val boardLabel = strings[if (game.gameType == GameType.SQUARE_GROWING) "board_square_short" else "board_round_short"]
    var confirmingDelete by remember { mutableStateOf(false) }
    var panel by remember(game.gameType, boardConfiguration, stamp.rulesVersion) {
        mutableStateOf(
            LeaderboardPanelState(
                enabled = client.config.isActive,
                gameType = game.gameType,
                boardConfiguration = boardConfiguration,
                rulesVersion = stamp.rulesVersion,
                status = if (!client.config.isActive) {
                    LeaderboardPanelLoadStatus.DISABLED
                } else if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
                    LeaderboardPanelLoadStatus.UNRANKED_BOARD
                } else {
                    LeaderboardPanelLoadStatus.LOADING
                },
                guestPseudonym = client.cachedGuest()?.pseudonym,
                lastSubmission = lastSubmission,
            ),
        )
    }

    fun loadBoard() {
        if (!client.config.isActive) {
            panel = panel.copy(status = LeaderboardPanelLoadStatus.DISABLED)
            return
        }
        if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
            panel = panel.copy(status = LeaderboardPanelLoadStatus.UNRANKED_BOARD, entries = emptyList())
            return
        }
        panel = panel.copy(
            status = LeaderboardPanelLoadStatus.LOADING,
            guestPseudonym = client.cachedGuest()?.pseudonym,
            updateHint = null,
        )
        client.fetchBoard(game.gameType, boardConfiguration, stamp.rulesVersion) { outcome ->
            panel = when (outcome) {
                is LeaderboardClientOutcome.Ok -> panel.copy(
                    status = LeaderboardPanelLoadStatus.READY,
                    seasonId = outcome.value.seasonId,
                    entries = outcome.value.entries,
                    guestPseudonym = client.cachedGuest()?.pseudonym,
                )
                is LeaderboardClientOutcome.InactiveRulesVersion -> panel.copy(
                    status = LeaderboardPanelLoadStatus.UPDATE_REQUIRED,
                    activeRulesVersions = outcome.activeRulesVersions,
                    updateHint = outcome.updateHint,
                )
                is LeaderboardClientOutcome.Refused,
                is LeaderboardClientOutcome.Unavailable -> panel.copy(status = LeaderboardPanelLoadStatus.UNAVAILABLE)
                LeaderboardClientOutcome.Disabled -> panel.copy(status = LeaderboardPanelLoadStatus.DISABLED)
            }
        }
    }

    LaunchedEffect(game.gameType, boardConfiguration, stamp.rulesVersion) {
        loadBoard()
    }

    DesktopDialog(
        owner = owner,
        title = strings.content("leaderboard_title"),
        width = DIAG_WIDTH,
        height = DIAG_HEIGHT,
        chrome = chrome,
        rightToLeft = strings.isRightToLeft,
        onClose = onClose,
    ) {
        DialogLayout(
            focusFirst = closeFocus,
            buttons = {
                if (confirmingDelete) {
                    Button(
                        onClick = {
                            confirmingDelete = false
                            client.deleteMyData { outcome ->
                                if (outcome is LeaderboardClientOutcome.Ok) {
                                    panel = panel.copy(
                                        guestPseudonym = null,
                                        deletionRemovedCount = outcome.value.entriesRemoved,
                                    )
                                    loadBoard()
                                } else {
                                    panel = panel.copy(status = LeaderboardPanelLoadStatus.UNAVAILABLE)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = chrome.danger,
                            contentColor = chrome.onDanger,
                        ),
                    ) {
                        Text(strings.content("leaderboard_delete_data"))
                    }
                    OutlinedButton(onClick = { confirmingDelete = false }) {
                        Text(strings["action_cancel"])
                    }
                } else {
                    OutlinedButton(onClick = { confirmingDelete = true }) {
                        Text(strings.content("leaderboard_delete_data"))
                    }
                    OutlinedButton(onClick = { loadBoard() }) {
                        Text(strings.content("leaderboard_retry"))
                    }
                }
                OutlinedButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                    Text(strings["action_close"])
                }
            },
        ) {
            Paragraph(strings.contentFormat("leaderboard_board_scope", "$boardLabel ($boardConfiguration, r${stamp.rulesVersion})"))
            if (panel.seasonId.isNotBlank()) {
                Paragraph(strings.contentFormat("leaderboard_season_label", panel.seasonId))
            }
            panel.guestPseudonym?.let { pseudonym ->
                Paragraph(strings.contentFormat("leaderboard_guest_label", pseudonym))
            }
            panel.deletionRemovedCount?.let { removed ->
                Paragraph(strings.contentFormat("leaderboard_delete_done", removed))
            }
            when (lastSubmission) {
                is LeaderboardSubmissionFeedback.Accepted ->
                    Paragraph(strings.contentFormat("leaderboard_submission_accepted", lastSubmission.entry.pseudonym, lastSubmission.entry.score))
                is LeaderboardSubmissionFeedback.UpdateRequired ->
                    Paragraph(lastSubmission.updateHint.ifBlank { strings.content("leaderboard_update_required") })
                else -> Unit
            }
            if (confirmingDelete) {
                SectionTitle(strings.content("leaderboard_delete_data"))
                Paragraph(strings.content("leaderboard_delete_confirm"))
            }
            SectionTitle(strings.content("leaderboard_title"))
            when (panel.status) {
                LeaderboardPanelLoadStatus.LOADING,
                LeaderboardPanelLoadStatus.IDLE -> Paragraph(strings.content("leaderboard_loading"))
                LeaderboardPanelLoadStatus.UNAVAILABLE -> Paragraph(strings.content("leaderboard_unavailable"))
                LeaderboardPanelLoadStatus.UPDATE_REQUIRED ->
                    Paragraph(panel.updateHint?.takeIf { it.isNotBlank() } ?: strings.content("leaderboard_update_required"))
                LeaderboardPanelLoadStatus.UNRANKED_BOARD -> Paragraph(strings.content("leaderboard_unranked_board"))
                LeaderboardPanelLoadStatus.DISABLED -> Paragraph(strings.content("leaderboard_unavailable"))
                LeaderboardPanelLoadStatus.READY -> {
                    if (panel.entries.isEmpty()) {
                        Paragraph(strings.content("leaderboard_empty"))
                    } else {
                        panel.entries.forEachIndexed { index, entry ->
                            Paragraph(
                                strings.contentFormat(
                                    "leaderboard_entry_row",
                                    index + 1,
                                    entry.pseudonym,
                                    entry.score,
                                    entry.moves,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Local offline personal records separated by board type (Square Growing and Round Fixed). */
@Composable
fun DesktopPersonalRecordsDialog(
    owner: Window,
    strings: DesktopStrings,
    store: PersonalRecordsStore,
    initialGameType: GameType,
    chrome: DesktopChromeColors,
    onResetRecords: () -> Unit,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    var selectedType by remember { mutableStateOf(initialGameType) }
    var confirmingReset by remember { mutableStateOf(false) }

    DesktopDialog(
        owner = owner,
        title = strings.content("records_title"),
        width = DIAG_WIDTH,
        height = DIAG_HEIGHT,
        chrome = chrome,
        rightToLeft = strings.isRightToLeft,
        onClose = onClose,
    ) {
        val section = store.forGameType(selectedType)
        DialogLayout(
            focusFirst = closeFocus,
            buttons = {
                if (confirmingReset) {
                    Button(
                        onClick = {
                            confirmingReset = false
                            onResetRecords()
                        },
                    ) {
                        Text(strings.content("records_reset"))
                    }
                    OutlinedButton(onClick = { confirmingReset = false }) {
                        Text(strings["action_cancel"])
                    }
                } else {
                    OutlinedButton(onClick = { confirmingReset = true }) {
                        Text(strings.content("records_reset"))
                    }
                }
                OutlinedButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                    Text(strings["action_close"])
                }
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = SECTION_GAP),
                horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP),
            ) {
                val squareLabel = strings["board_square_short"]
                val roundLabel = strings["board_round_short"]
                if (selectedType == GameType.SQUARE_GROWING) {
                    Button(onClick = { selectedType = GameType.SQUARE_GROWING }) { Text(squareLabel) }
                    OutlinedButton(onClick = { selectedType = GameType.ROUND_FIXED }) { Text(roundLabel) }
                } else {
                    OutlinedButton(onClick = { selectedType = GameType.SQUARE_GROWING }) { Text(squareLabel) }
                    Button(onClick = { selectedType = GameType.ROUND_FIXED }) { Text(roundLabel) }
                }
            }
            if (confirmingReset) {
                SectionTitle(strings.content("records_reset"))
                Paragraph(strings.content("records_reset_confirm"))
            }
            if (section.isEmpty) {
                Paragraph(strings.content("records_empty"))
            } else {
                SectionTitle(strings.content("records_lifetime_heading"))
                Paragraph(strings.contentFormat("records_best_score", section.bestScore))
                if (section.hasFinishedRuns) {
                    Paragraph(strings.contentFormat("records_deepest_level", section.deepestLevel))
                    Paragraph(strings.contentFormat("records_longest_streak", section.longestStreak))
                    Paragraph(strings.contentFormat("records_total_games", section.totalGames))
                    Paragraph(strings.contentFormat("records_total_shadows", section.totalShadowsCrushed))
                }
                if (section.topRuns.isNotEmpty()) {
                    SectionTitle(strings.content("records_top_runs_heading"))
                    section.topRuns.forEachIndexed { index, run ->
                        Paragraph(
                            strings.contentFormat(
                                "records_run_row",
                                index + 1,
                                PersonalRecordsStore.formatEpochDate(run.completedAtEpochMillis),
                                run.score,
                                run.levelReached,
                                run.turns,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** End-of-run summary shown when a run ends in defeat on desktop. */
@Composable
fun DesktopRunSummaryDialog(
    owner: Window,
    strings: DesktopStrings,
    summary: RunSummary,
    chrome: DesktopChromeColors,
    onRestartLevel: () -> Unit,
    onNewGame: () -> Unit,
    onClose: () -> Unit,
) {
    val restartFocus = remember { FocusRequester() }
    DesktopDialog(
        owner = owner,
        title = strings.content("run_summary_title"),
        width = CONFIRM_WIDTH,
        height = 340,
        chrome = chrome,
        rightToLeft = strings.isRightToLeft,
        onClose = onClose,
    ) {
        DialogLayout(
            focusFirst = restartFocus,
            buttons = {
                Button(onClick = onRestartLevel, modifier = Modifier.focusRequester(restartFocus)) {
                    Text(strings.content("game_restart_level"))
                }
                OutlinedButton(onClick = onNewGame) {
                    Text(strings.content("game_new_game"))
                }
                OutlinedButton(onClick = onClose) {
                    Text(strings["action_close"])
                }
            },
        ) {
            if (summary.isNewPersonalBest) {
                Text(
                    text = strings.content("run_summary_new_best"),
                    style = MaterialTheme.typography.subtitle1,
                    fontWeight = FontWeight.Bold,
                    color = chrome.accent,
                    modifier = Modifier.padding(bottom = LINE_GAP),
                )
            }
            Paragraph(strings.contentFormat("run_summary_score", summary.score))
            Paragraph(strings.contentFormat("run_summary_level", summary.levelReached))
            Paragraph(strings.contentFormat("run_summary_turns", summary.turns))
            Paragraph(strings.contentFormat("run_summary_walls", summary.wallPushes))
            Paragraph(strings.contentFormat("run_summary_shadows", summary.shadowsCrushed))
        }
    }
}
