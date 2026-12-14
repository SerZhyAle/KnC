package com.sza.knc.wear.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.sza.knc.wear.R

private const val AFFORDANCE_GLYPH_DP = 24
private const val SHRINK_FACTOR = 0.9f
private const val MIN_SCALE = 0.5f
private val BUTTON_GAP = 6.dp

val WearBackAffordanceSize = WearBoardGeometry.AFFORDANCE_TOUCH_TARGET_DP.dp
val WearBackAffordanceGlyphSize = AFFORDANCE_GLYPH_DP.dp

/**
 * S4960 fix: detects taps without consuming pointer down or horizontal drag events so left-edge
 * swipe-to-dismiss passes through while overlapping board long-press cannot swallow Back taps.
 */
internal fun Modifier.nonSwallowingClickable(
    onClick: () -> Unit,
    role: Role = Role.Button,
): Modifier = this
    .pointerInput(onClick) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Final)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed ||
                    change.isOutOfBounds(size, extendedTouchPadding) ||
                    (change.position - down.position).getDistance() >= viewConfiguration.touchSlop
                ) break
                if (!change.pressed) {
                    change.consume()
                    onClick()
                    break
                }
            }
        }
    }
    .semantics(mergeDescendants = true) {
        this.role = role
        onClick {
            onClick()
            true
        }
    }

@Composable
fun WearBackAffordance(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .size(WearBackAffordanceSize)
            .nonSwallowingClickable(onClick = onClick),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.wear_navigate_back),
            tint = MaterialTheme.colors.secondary,
            modifier = Modifier.size(WearBackAffordanceGlyphSize),
        )
    }
}

@Composable
fun WearFitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    sizeKey: Int? = null,
) {
    var scale by remember(sizeKey ?: text, style.fontSize) { mutableStateOf(1f) }
    Text(
        text = text,
        style = style,
        fontSize = style.fontSize * scale,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier,
        onTextLayout = { result ->
            if (result.hasVisualOverflow && scale > MIN_SCALE) {
                scale = (scale * SHRINK_FACTOR).coerceAtLeast(MIN_SCALE)
            }
        },
    )
}

data class WearAction(
    val label: String,
    val secondaryLabel: String? = null,
    val icon: (@Composable () -> Unit)? = null,
    val primary: Boolean = false,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val checked: Boolean? = null,
    val onClick: () -> Unit,
)

@Composable
fun WearActionButton(
    action: WearAction,
    modifier: Modifier = Modifier,
) {
    val textAlign = if (action.icon == null) TextAlign.Center else TextAlign.Start
    val textModifier = if (action.icon == null) Modifier.fillMaxWidth() else Modifier
    Chip(
        onClick = action.onClick,
        enabled = action.enabled,
        label = {
            Text(
                text = action.label,
                textAlign = textAlign,
                modifier = textModifier,
            )
        },
        secondaryLabel = action.secondaryLabel?.let { sub ->
            {
                Text(
                    text = sub,
                    textAlign = textAlign,
                    modifier = textModifier,
                )
            }
        },
        icon = action.icon?.let { iconLambda -> { iconLambda() } },
        modifier = modifier.semantics {
            contentDescription = action.label
            action.checked?.let {
                role = Role.Checkbox
                toggleableState = ToggleableState(it)
            }
        },
        colors = when {
            action.destructive -> ChipDefaults.chipColors(
                backgroundColor = MaterialTheme.colors.error,
                contentColor = MaterialTheme.colors.onError,
            )
            action.primary -> ChipDefaults.primaryChipColors()
            else -> ChipDefaults.secondaryChipColors()
        },
    )
}

@Composable
fun WearActionSquare(
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    val squareSide = wearMaxSquareSide()
    val cancelLabel = stringResource(R.string.wear_action_cancel)
    if (onDismiss != null) {
        BackHandler { onDismiss() }
    }
    Box(
        modifier = if (onDismiss == null) {
            modifier.fillMaxSize()
        } else {
            modifier.fillMaxSize().cancelOnBackdrop(onDismiss, cancelLabel)
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(squareSide)
                .rotaryActionScroll(scrollState)
                .verticalScroll(scrollState),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = squareSide),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (header != null) {
                    header()
                    Spacer(modifier = Modifier.height(BUTTON_GAP))
                }
                content()
            }
        }
    }
}

private fun Modifier.cancelOnBackdrop(onDismiss: () -> Unit, cancelLabel: String): Modifier =
    pointerInput(onDismiss) {
        detectTapGestures { onDismiss() }
    }
        .pointerInput(onDismiss) {
            detectHorizontalDragGestures(
                onDragEnd = { onDismiss() },
            ) { change, _ -> change.consume() }
        }
        .semantics {
            onClick(label = cancelLabel) {
                onDismiss()
                true
            }
        }

@Composable
fun WearActionColumn(
    actions: List<WearAction>,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    WearActionSquare(
        modifier = modifier,
        header = header,
        onDismiss = onDismiss,
        scrollState = scrollState,
    ) {
        Column(
            modifier = Modifier.width(IntrinsicSize.Max),
            verticalArrangement = Arrangement.spacedBy(BUTTON_GAP),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            actions.forEach { action ->
                WearActionButton(
                    action = action,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
