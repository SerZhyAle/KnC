package com.sza.knc.wear.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition

/** Height of the band at the top of the screen that the clock occupies. */
private val CLOCK_BAND_HEIGHT = 24.dp

/**
 * The clock of a scrolling list, drawn whole while the band under it is free and not drawn at all once
 * a row reaches that band. Sliding it away with the list leaves frames where the digits sit on the
 * title or half past the top edge, which Wear quality rule WO-V16 rejects.
 */
@Composable
fun WearListTimeText(listState: ScalingLazyListState) {
    val bandPx = with(LocalDensity.current) { CLOCK_BAND_HEIGHT.toPx() }
    val bandIsFree by remember(listState, bandPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val centre = info.viewportSize.height / 2f
            // Item offsets are measured from the viewport centre line to the item centre.
            info.visibleItemsInfo.none { centre + it.offset - it.size / 2f < bandPx }
        }
    }
    if (bandIsFree) TimeText()
}

/** Darkens the rows next to the top and bottom edges, where the round glass is narrower than the text. */
@Composable
fun WearListVignette() {
    Vignette(vignettePosition = VignettePosition.TopAndBottom)
}