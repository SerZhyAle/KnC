package com.sza.knc.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal data class DesktopHelpAnchor(
    val id: String,
    val label: String,
    val text: String,
    val disabledReason: String? = null,
    val enabled: Boolean = true,
    val order: Int,
    val bounds: Rect,
)

internal class DesktopHelpRegistry {
    private val anchors = mutableStateMapOf<String, DesktopHelpAnchor>()
    private val contentFocus = FocusRequester()
    private var savedContentFocus = false

    var isOpen by mutableStateOf(false)
        private set
    var helpButtonBounds: Rect? by mutableStateOf(null)
    var focusedAnchor: String? by mutableStateOf(null)

    fun contentFocusModifier(): Modifier = Modifier.focusRequester(contentFocus).focusGroup()

    fun open() {
        if (isOpen) return
        savedContentFocus = contentFocus.saveFocusedChild()
        isOpen = true
    }

    fun close(fallback: FocusRequester) {
        isOpen = false
        if (!savedContentFocus || !contentFocus.restoreFocusedChild()) {
            fallback.requestFocus()
        }
        savedContentFocus = false
    }

    fun register(
        id: String,
        label: String,
        text: String,
        disabledReason: String?,
        enabled: Boolean,
        order: Int,
        bounds: Rect,
    ) {
        val next = DesktopHelpAnchor(id, label, text, disabledReason, enabled, order, bounds)
        if (anchors[id] != next) {
            anchors[id] = next
        }
    }

    fun updateMeta(
        id: String,
        label: String,
        text: String,
        disabledReason: String?,
        enabled: Boolean,
        order: Int,
    ) {
        val existing = anchors[id] ?: return
        val next = existing.copy(
            label = label,
            text = text,
            disabledReason = disabledReason,
            enabled = enabled,
            order = order,
        )
        if (existing != next) {
            anchors[id] = next
        }
    }

    fun unregister(id: String) {
        anchors.remove(id)
        if (focusedAnchor == id) focusedAnchor = null
    }

    fun visibleEntries(): List<DesktopHelpAnchor> =
        anchors.values.filter { it.bounds.width > 0f && it.bounds.height > 0f }.sortedBy { it.order }
}

@Composable
internal fun Modifier.desktopHelpAnchor(
    registry: DesktopHelpRegistry,
    id: String,
    order: Int,
    label: String,
    text: String,
    disabledReason: String? = null,
    enabled: Boolean = true,
): Modifier {
    val currentLabel by rememberUpdatedState(label)
    val currentText by rememberUpdatedState(text)
    val currentDisabledReason by rememberUpdatedState(disabledReason)
    val currentEnabled by rememberUpdatedState(enabled)

    DisposableEffect(registry, id) {
        onDispose { registry.unregister(id) }
    }
    LaunchedEffect(registry, id, label, text, disabledReason, enabled, order) {
        registry.updateMeta(id, label, text, disabledReason, enabled, order)
    }

    return this
        .onFocusChanged { focusState ->
            if (focusState.hasFocus) {
                registry.focusedAnchor = id
            } else if (registry.focusedAnchor == id) {
                registry.focusedAnchor = null
            }
        }
        .onGloballyPositioned { coords ->
            registry.register(
                id = id,
                label = currentLabel,
                text = currentText,
                disabledReason = currentDisabledReason,
                enabled = currentEnabled,
                order = order,
                bounds = coords.boundsInRoot(),
            )
        }
}

private val MARKER_SIZE = 28.dp
private val HELP_PANEL_MAX_WIDTH = 480.dp
private val HELP_PANEL_PADDING = 12.dp

@Composable
internal fun DesktopHelpOverlay(
    title: String,
    strings: DesktopStrings,
    chrome: DesktopChromeColors,
    helpMark: Painter?,
    helpIcon: Painter?,
    registry: DesktopHelpRegistry,
    initialAnchor: String?,
    onDismiss: () -> Unit,
    overviewContent: @Composable ColumnScope.() -> Unit,
) {
    val entries = registry.visibleEntries()
    val closeFocus = remember { FocusRequester() }
    val markerFocusRequesters = remember(entries.map { it.id }) {
        entries.associate { it.id to FocusRequester() }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .focusProperties {
                onExit = {
                    if (registry.isOpen) {
                        val redirected = when (requestedFocusDirection) {
                            FocusDirection.Next -> (markerFocusRequesters.values.firstOrNull() ?: closeFocus).requestFocus()
                            FocusDirection.Previous -> closeFocus.requestFocus()
                            else -> false
                        }
                        if (!redirected) cancelFocusChange()
                    }
                }
            }
            .focusGroup(),
    ) {
        val density = LocalDensity.current
        val rootWidthPx = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val rootHeightPx = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        val markerPx = with(density) { MARKER_SIZE.toPx() }.roundToInt()
        val halfPx = markerPx / 2
        var selectedAnchor by remember(initialAnchor) { mutableStateOf(initialAnchor) }
        val selectedEntry = entries.firstOrNull { it.id == selectedAnchor }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .focusProperties { canFocus = false }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        entries.forEachIndexed { index, entry ->
            val number = (index + 1).toString()
            val selected = entry.id == selectedAnchor
            val interactionSource = remember(entry.id) { MutableInteractionSource() }
            val hovered by interactionSource.collectIsHoveredAsState()
            var focused by remember(entry.id) { mutableStateOf(false) }

            LaunchedEffect(hovered) {
                if (hovered) selectedAnchor = entry.id
            }

            val rawX = (if (rtl) entry.bounds.left else entry.bounds.right).roundToInt() - halfPx
            val rawY = entry.bounds.top.roundToInt() - halfPx
            val x = rawX.coerceIn(0, (rootWidthPx - markerPx).coerceAtLeast(0))
            val y = rawY.coerceIn(0, (rootHeightPx - markerPx).coerceAtLeast(0))
            val markerDescription = "$number. ${entry.label}"

            Surface(
                modifier = Modifier
                    .absoluteOffset { IntOffset(x, y) }
                    .size(MARKER_SIZE)
                    .focusRequester(markerFocusRequesters.getValue(entry.id))
                    .onFocusChanged { state ->
                        focused = state.isFocused
                        if (state.isFocused) selectedAnchor = entry.id
                    }
                    .hoverable(interactionSource)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button, onClickLabel = markerDescription) {
                        selectedAnchor = entry.id
                    }
                    .semantics { contentDescription = markerDescription },
                shape = CircleShape,
                color = if (selected || focused) chrome.accent else chrome.surface,
                contentColor = if (selected || focused) chrome.onAccent else chrome.text,
                border = BorderStroke(
                    width = if (selected || focused) 2.dp else 1.dp,
                    color = if (selected || focused) chrome.accent else chrome.text,
                ),
                elevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = number,
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        registry.helpButtonBounds?.let { btnBounds ->
            val btnX = btnBounds.left.roundToInt().coerceIn(0, (rootWidthPx - 1).coerceAtLeast(0))
            val btnY = btnBounds.top.roundToInt().coerceIn(0, (rootHeightPx - 1).coerceAtLeast(0))
            val btnW = with(density) { btnBounds.width.toDp() }
            val btnH = with(density) { btnBounds.height.toDp() }
            Surface(
                modifier = Modifier
                    .absoluteOffset { IntOffset(btnX, btnY) }
                    .size(btnW, btnH)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button, onClickLabel = strings["action_close"], onClick = onDismiss)
                    .semantics { contentDescription = strings["action_close"] },
                shape = CircleShape,
                color = chrome.surface,
                border = BorderStroke(1.dp, chrome.accent),
                elevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (helpIcon != null) {
                        Image(
                            painter = helpIcon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            colorFilter = ColorFilter.tint(chrome.text),
                        )
                    } else {
                        Text(text = "?", fontWeight = FontWeight.Bold, color = chrome.text)
                    }
                }
            }
        }

        val panelAlignment = if (selectedEntry != null && selectedEntry.bounds.top > rootHeightPx / 2f) {
            Alignment.TopStart
        } else {
            Alignment.BottomStart
        }
        val panelMaxHeight = (maxHeight * 0.55f).coerceAtLeast(180.dp)

        Surface(
            modifier = Modifier
                .align(panelAlignment)
                .padding(HELP_PANEL_PADDING)
                .widthIn(max = HELP_PANEL_MAX_WIDTH)
                .heightIn(max = panelMaxHeight),
            shape = RoundedCornerShape(8.dp),
            color = chrome.surface,
            contentColor = chrome.text,
            border = BorderStroke(1.dp, chrome.outline),
            elevation = 8.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (helpMark != null) {
                        Image(
                            painter = helpMark,
                            contentDescription = strings.content("game_title"),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.Bold,
                        color = chrome.text,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedEntry != null) {
                        OutlinedButton(onClick = { selectedAnchor = null }) {
                            Text(strings["help_overview"])
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Button(onClick = onDismiss, modifier = Modifier.focusRequester(closeFocus)) {
                        Text(strings["action_close"])
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (selectedEntry != null) {
                        Text(
                            text = selectedEntry.label,
                            style = MaterialTheme.typography.subtitle2,
                            fontWeight = FontWeight.Bold,
                            color = chrome.text,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val explanation = if (!selectedEntry.enabled && !selectedEntry.disabledReason.isNullOrBlank()) {
                            "${selectedEntry.text} ${selectedEntry.disabledReason}"
                        } else {
                            selectedEntry.text
                        }
                        Text(
                            text = explanation,
                            style = MaterialTheme.typography.body2,
                            color = chrome.text,
                        )
                    } else {
                        overviewContent()
                    }
                }
            }
        }

        LaunchedEffect(initialAnchor) {
            val targetRequester = initialAnchor?.let { markerFocusRequesters[it] }
            (targetRequester ?: closeFocus).requestFocus()
        }
    }
}
