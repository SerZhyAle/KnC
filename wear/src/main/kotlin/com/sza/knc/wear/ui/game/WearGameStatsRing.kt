package com.sza.knc.wear.ui.game

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameStats
import com.sza.knc.wear.ui.common.WearFitText
import com.sza.knc.wear.ui.common.wearBelowSquareBand

private val COUNTER_EDGE_PADDING = 2.dp
private val COUNTER_SPACING = 8.dp
private val COUNTER_FONT_SIZE = 12.sp
private const val COUNTER_LINE_HEIGHT_FACTOR = 1.4f
private const val COUNTER_TEXT_ALPHA = 0.78f

@Composable
fun WearGameStatsRing(
    stats: GameStats,
    levelNumber: Int,
    modifier: Modifier = Modifier,
) {
    val lineHeight = with(LocalDensity.current) { (COUNTER_FONT_SIZE * COUNTER_LINE_HEIGHT_FACTOR).toDp() }
    val placement = wearBelowSquareBand(lineHeight + COUNTER_EDGE_PADDING * 2)
    Box(modifier = modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(COUNTER_SPACING),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = placement.bottomOffset)
                .widthIn(max = placement.maxWidth)
                .padding(COUNTER_EDGE_PADDING),
        ) {
            RingCounter(
                value = stats.score,
                description = stringResource(ContentR.string.wear_game_score_description, stats.score),
            )
            RingCounter(
                value = levelNumber,
                description = stringResource(ContentR.string.wear_game_level_description, levelNumber),
            )
            RingCounter(
                value = stats.turns,
                description = stringResource(ContentR.string.wear_game_turns_description, stats.turns),
            )
        }
    }
}

@Composable
private fun RingCounter(
    value: Int,
    description: String,
    modifier: Modifier = Modifier,
) {
    val text = value.toString()
    WearFitText(
        text = text,
        style = MaterialTheme.typography.caption2.copy(
            fontSize = COUNTER_FONT_SIZE,
            color = LocalContentColor.current.copy(alpha = COUNTER_TEXT_ALPHA),
        ),
        sizeKey = text.length,
        modifier = modifier.semantics { contentDescription = description },
    )
}
