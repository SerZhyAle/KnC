package com.sza.knc.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.sza.knc.content.ContentHelp
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameType
import com.sza.knc.desktop.DesktopBuildInfo
import com.sza.knc.desktop.game.DesktopGameState
import com.sza.knc.desktop.game.DesktopLanguageCatalog
import com.sza.knc.desktop.game.DesktopScalePolicy
import com.sza.knc.desktop.game.DesktopSettingsPage
import com.sza.knc.desktop.game.DesktopThemeMode
import com.sza.knc.desktop.game.DesktopWindowBounds
import java.awt.Dimension
import java.awt.Window as AwtWindow
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val RAIL_WIDTH = 200.dp
private val RAIL_ROW_HEIGHT = 36.dp
private val RAIL_GLYPH_SIZE = 16.dp
private val RAIL_ICON_GAP = 8.dp
private val RAIL_INDICATOR_WIDTH = 3.dp
private val CONTENT_PADDING = 20.dp
private val SECTION_GAP = 16.dp
private val ROW_GAP = 12.dp
private val LINE_GAP = 4.dp
private val ABOUT_ICON_SIZE = 56.dp
private val ABOUT_ICON_RADIUS = 10.dp
private const val INSTALL_TRUST_URL = "${SupportConfig.WEB_ORIGIN}/install-trust/"
private const val REPOSITORY_URL = "https://github.com/SerZhyAle/knc"

/**
 * Owned companion Settings surface (APP-SETTINGS 0.9, SETTINGS-NAVIGATION 2.7, WINDOWS-UI 0.15).
 * Opens as a single window centred on [owner]'s monitor, remembers the active page and rectangle
 * without resizing on page switches, and raises/relocates onto [owner]'s monitor on duplicate opens.
 */
@Composable
fun DesktopSettingsWindow(
    owner: AwtWindow,
    raiseTick: Int,
    selectedPage: DesktopSettingsPage,
    savedBounds: DesktopWindowBounds?,
    languageCode: String?,
    themeMode: DesktopThemeMode,
    highContrast: Boolean,
    game: DesktopGameState,
    strings: DesktopStrings,
    stamp: BuildStamp,
    chrome: DesktopChromeColors,
    artwork: DesktopArtwork,
    onSelectPage: (DesktopSettingsPage) -> Unit,
    onLanguageChanged: (String?) -> Unit,
    onThemeModeChanged: (DesktopThemeMode) -> Unit,
    onSelectGameMode: (GameMode) -> Unit,
    onRequestBoardType: (GameType) -> Unit,
    onShowHelp: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onBoundsChanged: (DesktopWindowBounds) -> Unit,
    onClose: () -> Unit,
) {
    val ownerBounds = remember(owner, raiseTick) {
        DesktopWindowBounds(owner.x, owner.y, owner.width, owner.height)
    }
    val initialStart = remember {
        DesktopScalePolicy.settingsStartBounds(
            savedSize = savedBounds,
            ownerBounds = ownerBounds,
            workAreas = DesktopScreens.workAreas(),
        )
    }
    val windowState = rememberWindowState(
        placement = WindowPlacement.Floating,
        position = WindowPosition(initialStart.bounds.x.dp, initialStart.bounds.y.dp),
        size = DpSize(initialStart.bounds.width.dp, initialStart.bounds.height.dp),
    )
    val helpRegistry = remember { DesktopHelpRegistry() }
    var helpAnchor by remember { mutableStateOf<String?>(null) }
    var helpButtonFocused by remember { mutableStateOf(false) }
    val shellCloseFocus = remember { FocusRequester() }
    fun openSettingsHelp(focused: String? = null) {
        ContentHelp.resolve("desktop.settings.${selectedPage.id}") ?: return
        helpAnchor = if (focused != null) {
            ContentHelp.resolve("desktop.DesktopSettingsWindow", focused)?.anchor
        } else {
            null
        }
        helpRegistry.open()
    }
    fun closeSettingsHelp() {
        helpAnchor = null
        helpRegistry.close(shellCloseFocus)
    }

    Window(
        onCloseRequest = onClose,
        state = windowState,
        title = strings["settings_title"],
        icon = artwork.appIcon,
        undecorated = false,
        resizable = true,
        onPreviewKeyEvent = { event ->
            if (event.key == Key.F1 && !event.isCtrlPressed && !event.isAltPressed &&
                !event.isMetaPressed && !event.isShiftPressed
            ) {
                if (event.type == KeyEventType.KeyUp) {
                    if (helpRegistry.isOpen) {
                        closeSettingsHelp()
                    } else {
                        openSettingsHelp(if (helpButtonFocused) null else helpRegistry.focusedAnchor)
                    }
                }
                true
            } else if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                if (helpRegistry.isOpen) closeSettingsHelp() else onClose()
                true
            } else {
                false
            }
        },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(initialStart.minWidth, initialStart.minHeight)
        }
        LaunchedEffect(raiseTick) {
            if (raiseTick > 0) {
                val target = DesktopScalePolicy.settingsStartBounds(
                    savedSize = savedBounds ?: DesktopWindowBounds(window.x, window.y, window.width, window.height),
                    ownerBounds = DesktopWindowBounds(owner.x, owner.y, owner.width, owner.height),
                    workAreas = DesktopScreens.workAreas(),
                )
                val currentBounds = DesktopWindowBounds(window.x, window.y, window.width, window.height)
                if (currentBounds.intersectionArea(DesktopWindowBounds(owner.x, owner.y, owner.width, owner.height)) == 0L) {
                    windowState.position = WindowPosition(target.bounds.x.dp, target.bounds.y.dp)
                }
                if (window is java.awt.Frame) {
                    val frame = window as java.awt.Frame
                    if ((frame.extendedState and java.awt.Frame.ICONIFIED) != 0) {
                        frame.extendedState = frame.extendedState and java.awt.Frame.ICONIFIED.inv()
                    }
                }
                window.toFront()
                window.requestFocus()
            }
        }
        DisposableEffect(window, owner) {
            val closeListener = object : WindowAdapter() {
                override fun windowClosed(event: WindowEvent) {
                    owner.toFront()
                }
            }
            window.addWindowListener(closeListener)
            onDispose { window.removeWindowListener(closeListener) }
        }
        LaunchedEffect(windowState) {
            snapshotFlow {
                windowState.placement to Pair(windowState.position, windowState.size)
            }.collect { (placement, geom) ->
                val pos = geom.first
                val size = geom.second
                if (placement == WindowPlacement.Floating && pos.isSpecified && size.isSpecified) {
                    onBoundsChanged(
                        DesktopWindowBounds(
                            x = pos.x.value.roundToInt(),
                            y = pos.y.value.roundToInt(),
                            width = size.width.value.roundToInt(),
                            height = size.height.value.roundToInt(),
                        ),
                    )
                }
            }
        }

        DesktopTheme(chrome = chrome, rightToLeft = strings.isRightToLeft) {
            Box(modifier = Modifier.fillMaxSize()) {
                SettingsShell(
                    selectedPage = selectedPage,
                    languageCode = languageCode,
                    themeMode = themeMode,
                    highContrast = highContrast,
                    game = game,
                    strings = strings,
                    stamp = stamp,
                    chrome = chrome,
                    artwork = artwork,
                    helpRegistry = helpRegistry,
                    closeFocus = shellCloseFocus,
                    helpButtonModifier = Modifier
                        .onFocusChanged { helpButtonFocused = it.isFocused }
                        .onGloballyPositioned { helpRegistry.helpButtonBounds = it.boundsInRoot() },
                    onSelectPage = onSelectPage,
                    onLanguageChanged = onLanguageChanged,
                    onThemeModeChanged = onThemeModeChanged,
                    onSelectGameMode = onSelectGameMode,
                    onRequestBoardType = onRequestBoardType,
                    onShowHelp = onShowHelp,
                    onShowPageHelp = { openSettingsHelp() },
                    onOpenDiagnostics = onOpenDiagnostics,
                    onClose = onClose,
                )
                if (helpRegistry.isOpen) {
                    val (purposeKey, entries) = settingsOverviewTopic(selectedPage)
                    DesktopHelpOverlay(
                        title = pageTitle(selectedPage, strings),
                        strings = strings,
                        chrome = chrome,
                        helpMark = artwork.appIcon,
                        helpIcon = artwork.helpIcon,
                        registry = helpRegistry,
                        initialAnchor = helpAnchor,
                        onDismiss = ::closeSettingsHelp,
                    ) {
                        Paragraph(strings[purposeKey])
                        entries.forEach { (nameKey, descKey) ->
                            SectionTitle(strings[nameKey])
                            Paragraph(strings[descKey])
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsShell(
    selectedPage: DesktopSettingsPage,
    languageCode: String?,
    themeMode: DesktopThemeMode,
    highContrast: Boolean,
    game: DesktopGameState,
    strings: DesktopStrings,
    stamp: BuildStamp,
    chrome: DesktopChromeColors,
    artwork: DesktopArtwork,
    helpRegistry: DesktopHelpRegistry,
    closeFocus: FocusRequester,
    helpButtonModifier: Modifier,
    onSelectPage: (DesktopSettingsPage) -> Unit,
    onLanguageChanged: (String?) -> Unit,
    onThemeModeChanged: (DesktopThemeMode) -> Unit,
    onSelectGameMode: (GameMode) -> Unit,
    onRequestBoardType: (GameType) -> Unit,
    onShowHelp: () -> Unit,
    onShowPageHelp: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onClose: () -> Unit,
) {
    Column(modifier = helpRegistry.contentFocusModifier().fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = CONTENT_PADDING, vertical = LINE_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings["settings_title"],
                style = MaterialTheme.typography.subtitle1,
                modifier = Modifier.weight(1f),
            )
            DesktopHelpButton(strings, chrome, artwork.helpIcon, onShowPageHelp, helpButtonModifier)
        }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val compact = DesktopScalePolicy.useCompactNavigation(maxWidth.value.roundToInt())
            if (compact) {
                Column(modifier = Modifier.fillMaxSize()) {
                    CompactNavBar(
                        selectedPage = selectedPage,
                        strings = strings,
                        chrome = chrome,
                        helpRegistry = helpRegistry,
                        onSelectPage = onSelectPage,
                    )
                    Divider(color = chrome.outline)
                    SettingsPagePane(
                        selectedPage = selectedPage,
                        languageCode = languageCode,
                        themeMode = themeMode,
                        highContrast = highContrast,
                        game = game,
                        strings = strings,
                        stamp = stamp,
                        chrome = chrome,
                        artwork = artwork,
                        helpRegistry = helpRegistry,
                        onLanguageChanged = onLanguageChanged,
                        onThemeModeChanged = onThemeModeChanged,
                        onSelectGameMode = onSelectGameMode,
                        onRequestBoardType = onRequestBoardType,
                        onShowHelp = onShowHelp,
                        onOpenDiagnostics = onOpenDiagnostics,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            } else {
                Row(modifier = Modifier.fillMaxSize()) {
                    SettingsRail(
                        selectedPage = selectedPage,
                        strings = strings,
                        chrome = chrome,
                        helpRegistry = helpRegistry,
                        onSelectPage = onSelectPage,
                    )
                    Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(chrome.outline))
                    SettingsPagePane(
                        selectedPage = selectedPage,
                        languageCode = languageCode,
                        themeMode = themeMode,
                        highContrast = highContrast,
                        game = game,
                        strings = strings,
                        stamp = stamp,
                        chrome = chrome,
                        artwork = artwork,
                        helpRegistry = helpRegistry,
                        onLanguageChanged = onLanguageChanged,
                        onThemeModeChanged = onThemeModeChanged,
                        onSelectGameMode = onSelectGameMode,
                        onRequestBoardType = onRequestBoardType,
                        onShowHelp = onShowHelp,
                        onOpenDiagnostics = onOpenDiagnostics,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
        Divider(color = chrome.outline)
        Row(
            modifier = Modifier.fillMaxWidth().background(chrome.surface).padding(horizontal = CONTENT_PADDING, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                Text(strings["action_close"])
            }
        }
    }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
}

@Composable
private fun SettingsRail(
    selectedPage: DesktopSettingsPage,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpRegistry: DesktopHelpRegistry,
    onSelectPage: (DesktopSettingsPage) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(RAIL_WIDTH)
            .fillMaxHeight()
            .background(chrome.surfaceSunken)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
    ) {
        DesktopSettingsPage.entries.forEach { page ->
            val selected = page == selectedPage
            val label = pageTitle(page, strings)
            val navMeta = navAnchorMeta(page)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RAIL_ROW_HEIGHT)
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = navMeta.first,
                        order = navMeta.second,
                        label = label,
                        text = strings[navMeta.third],
                    )
                    .background(if (selected) chrome.surfaceSelected else Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Tab) { onSelectPage(page) }
                    .semantics { this.selected = selected; this.role = Role.Tab },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(RAIL_INDICATOR_WIDTH)
                        .height(22.dp)
                        .background(if (selected) chrome.accent else Color.Transparent),
                )
                Spacer(modifier = Modifier.width(10.dp))
                SettingsPageGlyph(page = page, tint = if (selected) chrome.accent else chrome.text)
                Spacer(modifier = Modifier.width(RAIL_ICON_GAP))
                Text(
                    text = label,
                    style = MaterialTheme.typography.body2,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = chrome.text,
                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun CompactNavBar(
    selectedPage: DesktopSettingsPage,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpRegistry: DesktopHelpRegistry,
    onSelectPage: (DesktopSettingsPage) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(chrome.surfaceSunken).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DesktopSettingsPage.entries.forEach { page ->
            val selected = page == selectedPage
            val label = pageTitle(page, strings)
            val navMeta = navAnchorMeta(page)
            Surface(
                color = if (selected) chrome.surfaceSelected else chrome.control,
                border = BorderStroke(1.dp, if (selected) chrome.accent else chrome.outline),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = RAIL_ROW_HEIGHT)
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = navMeta.first,
                        order = navMeta.second,
                        label = label,
                        text = strings[navMeta.third],
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Tab) { onSelectPage(page) }
                    .semantics { this.selected = selected; this.role = Role.Tab },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    SettingsPageGlyph(page = page, tint = if (selected) chrome.accent else chrome.text)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.body2,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = chrome.text,
                    )
                }
            }
        }
    }
}

/** Monochrome 16 dp destination glyphs (SETTINGS-NAVIGATION section 2 rules 2-3). */
@Composable
private fun SettingsPageGlyph(page: DesktopSettingsPage, tint: Color) {
    Canvas(modifier = Modifier.size(RAIL_GLYPH_SIZE)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        when (page) {
            DesktopSettingsPage.GENERAL -> {
                val y1 = size.height * 0.30f
                val y2 = size.height * 0.70f
                drawLine(tint, Offset(1.dp.toPx(), y1), Offset(size.width - 1.dp.toPx(), y1), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(1.dp.toPx(), y2), Offset(size.width - 1.dp.toPx(), y2), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = 2.4.dp.toPx(), center = Offset(size.width * 0.34f, y1))
                drawCircle(tint, radius = 2.4.dp.toPx(), center = Offset(size.width * 0.68f, y2))
            }
            DesktopSettingsPage.GAMEPLAY -> {
                val pad = 1.5.dp.toPx()
                val cell = (size.width - pad * 3) / 2f
                val r = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                drawRoundRect(tint, Offset(pad, pad), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(pad * 2 + cell, pad), Size(cell, cell), r)
                drawRoundRect(tint, Offset(pad, pad * 2 + cell), Size(cell, cell), r)
                drawRoundRect(tint, Offset(pad * 2 + cell, pad * 2 + cell), Size(cell, cell), r, style = stroke)
            }
            DesktopSettingsPage.ABOUT -> {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension / 2f - 1.dp.toPx()
                drawCircle(tint, radius = radius, center = center, style = stroke)
                drawCircle(tint, radius = 1.1.dp.toPx(), center = Offset(center.x, size.height * 0.30f))
                drawLine(tint, Offset(center.x, size.height * 0.45f), Offset(center.x, size.height * 0.72f), stroke.width, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun SettingsPagePane(
    selectedPage: DesktopSettingsPage,
    languageCode: String?,
    themeMode: DesktopThemeMode,
    highContrast: Boolean,
    game: DesktopGameState,
    strings: DesktopStrings,
    stamp: BuildStamp,
    chrome: DesktopChromeColors,
    artwork: DesktopArtwork,
    helpRegistry: DesktopHelpRegistry,
    onLanguageChanged: (String?) -> Unit,
    onThemeModeChanged: (DesktopThemeMode) -> Unit,
    onSelectGameMode: (GameMode) -> Unit,
    onRequestBoardType: (GameType) -> Unit,
    onShowHelp: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(CONTENT_PADDING),
    ) {
        when (selectedPage) {
            DesktopSettingsPage.GENERAL -> GeneralPage(
                languageCode = languageCode,
                themeMode = themeMode,
                highContrast = highContrast,
                strings = strings,
                chrome = chrome,
                helpRegistry = helpRegistry,
                onLanguageChanged = onLanguageChanged,
                onThemeModeChanged = onThemeModeChanged,
            )
            DesktopSettingsPage.GAMEPLAY -> GameplayPage(
                game = game,
                strings = strings,
                chrome = chrome,
                helpRegistry = helpRegistry,
                onSelectGameMode = onSelectGameMode,
                onRequestBoardType = onRequestBoardType,
            )
            DesktopSettingsPage.ABOUT -> AboutPage(
                strings = strings,
                stamp = stamp,
                chrome = chrome,
                artwork = artwork,
                helpRegistry = helpRegistry,
                onShowHelp = onShowHelp,
                onOpenDiagnostics = onOpenDiagnostics,
            )
        }
    }
}

@Composable
private fun PageHeader(title: String, purpose: String, chrome: DesktopChromeColors) {
    Text(text = title, style = MaterialTheme.typography.h6, fontWeight = FontWeight.Bold, color = chrome.text)
    Spacer(modifier = Modifier.height(LINE_GAP))
    Text(text = purpose, style = MaterialTheme.typography.body2, color = chrome.mutedText)
    Spacer(modifier = Modifier.height(SECTION_GAP))
    Divider(color = chrome.outline)
    Spacer(modifier = Modifier.height(SECTION_GAP))
}

@Composable
private fun SettingRow(
    caption: String,
    description: String,
    chrome: DesktopChromeColors,
    editor: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = SECTION_GAP),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = caption, style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.SemiBold, color = chrome.text)
            Spacer(modifier = Modifier.height(LINE_GAP))
            Text(text = description, style = MaterialTheme.typography.body2, color = chrome.mutedText)
        }
        Box(modifier = Modifier.width(210.dp), contentAlignment = Alignment.TopEnd) {
            editor()
        }
    }
}

@Composable
private fun GeneralPage(
    languageCode: String?,
    themeMode: DesktopThemeMode,
    highContrast: Boolean,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpRegistry: DesktopHelpRegistry,
    onLanguageChanged: (String?) -> Unit,
    onThemeModeChanged: (DesktopThemeMode) -> Unit,
) {
    PageHeader(
        title = strings["settings_nav_general"],
        purpose = strings["settings_general_purpose"],
        chrome = chrome,
    )

    var langExpanded by remember { mutableStateOf(false) }
    val currentLanguageLabel = DesktopLanguageCatalog.endonymFor(languageCode) ?: strings["settings_language_system"]
    SettingRow(
        caption = strings["settings_language_label"],
        description = strings["settings_language_desc"],
        chrome = chrome,
    ) {
        Box {
            OutlinedButton(
                onClick = { langExpanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = "language",
                        order = 4,
                        label = strings["settings_language_label"],
                        text = strings["settings_language_desc"],
                    ),
            ) {
                Text(text = currentLanguageLabel, color = chrome.text)
            }
            DropdownMenu(expanded = langExpanded, onDismissRequest = { langExpanded = false }) {
                DropdownMenuItem(onClick = {
                    langExpanded = false
                    onLanguageChanged(null)
                }) {
                    Text(strings["settings_language_system"])
                }
                DesktopLanguageCatalog.supportedOptions.forEach { option ->
                    DropdownMenuItem(onClick = {
                        langExpanded = false
                        onLanguageChanged(option.code)
                    }) {
                        Text(option.endonym)
                    }
                }
            }
        }
    }

    var themeExpanded by remember { mutableStateOf(false) }
    val themeDescription = if (highContrast) {
        strings["settings_theme_desc"] + " " + strings["settings_high_contrast_active"]
    } else {
        strings["settings_theme_desc"]
    }
    SettingRow(
        caption = strings["settings_theme_label"],
        description = themeDescription,
        chrome = chrome,
    ) {
        Box {
            OutlinedButton(
                onClick = { themeExpanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = "theme",
                        order = 5,
                        label = strings["settings_theme_label"],
                        text = themeDescription,
                    ),
            ) {
                Text(text = themeLabel(themeMode, strings), color = chrome.text)
            }
            DropdownMenu(expanded = themeExpanded, onDismissRequest = { themeExpanded = false }) {
                DesktopThemeMode.entries.forEach { mode ->
                    DropdownMenuItem(onClick = {
                        themeExpanded = false
                        onThemeModeChanged(mode)
                    }) {
                        Text(themeLabel(mode, strings))
                    }
                }
            }
        }
    }
}

@Composable
private fun GameplayPage(
    game: DesktopGameState,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpRegistry: DesktopHelpRegistry,
    onSelectGameMode: (GameMode) -> Unit,
    onRequestBoardType: (GameType) -> Unit,
) {
    PageHeader(
        title = strings["settings_nav_gameplay"],
        purpose = strings["settings_gameplay_purpose"],
        chrome = chrome,
    )

    var modeExpanded by remember { mutableStateOf(false) }
    SettingRow(
        caption = strings["settings_visual_mode_label"],
        description = strings["settings_visual_mode_desc"],
        chrome = chrome,
    ) {
        Box {
            OutlinedButton(
                onClick = { modeExpanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = "mode",
                        order = 6,
                        label = strings["settings_visual_mode_label"],
                        text = strings["settings_visual_mode_desc"],
                    ),
            ) {
                Text(text = visualModeLabel(game.mode, strings), color = chrome.text)
            }
            DropdownMenu(expanded = modeExpanded, onDismissRequest = { modeExpanded = false }) {
                GameMode.entries.forEach { mode ->
                    DropdownMenuItem(onClick = {
                        modeExpanded = false
                        onSelectGameMode(mode)
                    }) {
                        Text(visualModeLabel(mode, strings))
                    }
                }
            }
        }
    }

    var boardExpanded by remember { mutableStateOf(false) }
    SettingRow(
        caption = strings["settings_board_type_label"],
        description = strings["settings_board_type_desc"],
        chrome = chrome,
    ) {
        Box {
            OutlinedButton(
                onClick = { boardExpanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .desktopHelpAnchor(
                        registry = helpRegistry,
                        id = "board",
                        order = 7,
                        label = strings["settings_board_type_label"],
                        text = strings["settings_board_type_desc"],
                    ),
            ) {
                Text(text = boardTypeLabel(game.gameType, strings), color = chrome.text)
            }
            DropdownMenu(expanded = boardExpanded, onDismissRequest = { boardExpanded = false }) {
                GameType.entries.forEach { type ->
                    DropdownMenuItem(onClick = {
                        boardExpanded = false
                        if (type != game.gameType) {
                            onRequestBoardType(type)
                        }
                    }) {
                        Text(boardTypeLabel(type, strings))
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutPage(
    strings: DesktopStrings,
    stamp: BuildStamp,
    chrome: DesktopChromeColors,
    artwork: DesktopArtwork,
    helpRegistry: DesktopHelpRegistry,
    onShowHelp: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val icon = artwork.appIcon
    PageHeader(
        title = strings["about_title"],
        purpose = strings["about_purpose"],
        chrome = chrome,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .desktopHelpAnchor(
                registry = helpRegistry,
                id = "version",
                order = 8,
                label = strings["help_about_version_label"],
                text = strings["help_about_version_desc"],
            ),
    ) {
        if (icon != null) {
            Image(
                painter = icon,
                contentDescription = null,
                modifier = Modifier.size(ABOUT_ICON_SIZE).clip(RoundedCornerShape(ABOUT_ICON_RADIUS)),
            )
            Spacer(modifier = Modifier.width(SECTION_GAP))
        }
        Column {
            Text(text = strings.content("game_title"), style = MaterialTheme.typography.h6, color = chrome.text)
            Text(
                text = strings.format("about_version", stamp.appVersion, stamp.rulesVersion, stamp.contentVersion),
                style = MaterialTheme.typography.body2,
                color = chrome.mutedText,
            )
        }
    }
    Spacer(modifier = Modifier.height(SECTION_GAP))
    Text(text = strings["about_description"], style = MaterialTheme.typography.body1, color = chrome.text)

    AboutSectionHeading(strings["about_author_label"], chrome)
    Text(text = AUTHOR_NAME, style = MaterialTheme.typography.body2, color = chrome.text)
    Text(
        text = AUTHOR_SITE,
        style = MaterialTheme.typography.body2,
        color = chrome.link,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier
            .desktopHelpAnchor(
                registry = helpRegistry,
                id = "author",
                order = 9,
                label = strings["about_author_label"],
                text = strings["help_about_author_desc"],
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { scope.launch(Dispatchers.IO) { openInBrowser(AUTHOR_SITE) } },
    )

    AboutSectionHeading(strings["about_license_label"], chrome)
    AboutParagraph(strings["about_license_text"], chrome)

    AboutSectionHeading(strings["about_companions_label"], chrome)
    AboutParagraph(strings["about_companions_text"], chrome)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .desktopHelpAnchor(
                registry = helpRegistry,
                id = "support",
                order = 10,
                label = strings["about_support_label"],
                text = strings["about_privacy_summary"],
            ),
    ) {
        AboutSectionHeading(strings["about_support_label"], chrome)
        AboutParagraph(strings["about_privacy_summary"], chrome)
        AboutParagraph(strings.format("about_support_contact", SupportConfig.SUPPORT_EMAIL), chrome)
        AboutParagraph(strings["about_support_response"], chrome)
        AboutParagraph(strings["about_support_retention"], chrome)
    }

    val resourceLinks = listOf(
        strings["about_site_link"] to "${SupportConfig.WEB_ORIGIN}/",
        strings["about_install_trust_link"] to INSTALL_TRUST_URL,
        strings["about_privacy_link"] to SupportConfig.PRIVACY_POLICY_URL,
        strings["about_issues_link"] to SupportConfig.ISSUE_TRACKER_URL,
        strings["about_repo_link"] to REPOSITORY_URL,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .desktopHelpAnchor(
                registry = helpRegistry,
                id = "resources",
                order = 11,
                label = strings["about_resources_label"],
                text = strings["help_about_resources_desc"],
            ),
    ) {
        AboutSectionHeading(strings["about_resources_label"], chrome)
        resourceLinks.forEach { (label, url) ->
            if (DesktopBuildInfo.PUBLIC_SURFACES_LIVE) {
                Text(
                    text = "$label: $url",
                    style = MaterialTheme.typography.body2,
                    color = chrome.link,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .padding(bottom = LINE_GAP)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { scope.launch(Dispatchers.IO) { openInBrowser(url) } },
                )
            } else {
                AboutParagraph("$label: $url", chrome)
            }
        }
    }

    Spacer(modifier = Modifier.height(SECTION_GAP))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onOpenDiagnostics,
            modifier = Modifier.desktopHelpAnchor(
                registry = helpRegistry,
                id = "diagnostics",
                order = 12,
                label = strings["action_export_diagnostics"],
                text = strings["diag_privacy_notice"],
            ),
        ) {
            Text(strings["action_export_diagnostics"])
        }
        OutlinedButton(
            onClick = onShowHelp,
            modifier = Modifier.desktopHelpAnchor(
                registry = helpRegistry,
                id = "rules",
                order = 13,
                label = strings.content("game_how_to_play"),
                text = strings["help_about_rules_desc"],
            ),
        ) {
            Text(strings.content("game_how_to_play"))
        }
    }
}

@Composable
private fun AboutSectionHeading(text: String, chrome: DesktopChromeColors) {
    Text(
        text = text,
        style = MaterialTheme.typography.subtitle2,
        fontWeight = FontWeight.Bold,
        color = chrome.text,
        modifier = Modifier.padding(top = SECTION_GAP, bottom = LINE_GAP),
    )
}

@Composable
private fun AboutParagraph(text: String, chrome: DesktopChromeColors) {
    Text(
        text = text,
        style = MaterialTheme.typography.body2,
        color = chrome.text,
        modifier = Modifier.padding(bottom = LINE_GAP),
    )
}

private fun navAnchorMeta(page: DesktopSettingsPage): Triple<String, Int, String> = when (page) {
    DesktopSettingsPage.GENERAL -> Triple("nav-general", 1, "help_settings_nav_general_desc")
    DesktopSettingsPage.GAMEPLAY -> Triple("nav-gameplay", 2, "help_settings_nav_gameplay_desc")
    DesktopSettingsPage.ABOUT -> Triple("nav-about", 3, "help_settings_nav_about_desc")
}

private fun settingsOverviewTopic(page: DesktopSettingsPage): Pair<String, List<Pair<String, String>>> = when (page) {
    DesktopSettingsPage.GENERAL -> "settings_general_purpose" to listOf(
        "settings_language_label" to "settings_language_desc",
        "settings_theme_label" to "settings_theme_desc",
    )
    DesktopSettingsPage.GAMEPLAY -> "settings_gameplay_purpose" to listOf(
        "settings_visual_mode_label" to "settings_visual_mode_desc",
        "settings_board_type_label" to "settings_board_type_desc",
    )
    DesktopSettingsPage.ABOUT -> "about_purpose" to listOf(
        "about_license_label" to "about_license_text",
        "about_companions_label" to "about_companions_text",
        "about_support_label" to "about_privacy_summary",
        "action_export_diagnostics" to "diag_privacy_notice",
    )
}

private fun pageTitle(page: DesktopSettingsPage, strings: DesktopStrings): String = when (page) {
    DesktopSettingsPage.GENERAL -> strings["settings_nav_general"]
    DesktopSettingsPage.GAMEPLAY -> strings["settings_nav_gameplay"]
    DesktopSettingsPage.ABOUT -> strings["settings_nav_about"]
}

private fun themeLabel(mode: DesktopThemeMode, strings: DesktopStrings): String = when (mode) {
    DesktopThemeMode.SYSTEM -> strings["settings_theme_system"]
    DesktopThemeMode.LIGHT -> strings["settings_theme_light"]
    DesktopThemeMode.DARK -> strings["settings_theme_dark"]
}

private fun visualModeLabel(mode: GameMode, strings: DesktopStrings): String = when (mode) {
    GameMode.CLASSIC -> strings.content("game_mode_classic")
    GameMode.KRYVAVITSA -> strings.content("game_mode_kryvavitsa")
    GameMode.CONTRAST -> strings.content("game_mode_contrast")
}

private fun boardTypeLabel(type: GameType, strings: DesktopStrings): String = when (type) {
    GameType.SQUARE_GROWING -> strings["board_square_short"]
    GameType.ROUND_FIXED -> strings["board_round_short"]
}
