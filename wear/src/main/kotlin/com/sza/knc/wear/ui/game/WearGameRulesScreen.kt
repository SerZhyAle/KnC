package com.sza.knc.wear.ui.game

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HelpTarget
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode
import com.sza.knc.wear.R
import com.sza.knc.wear.ui.common.WearBackAffordance
import com.sza.knc.wear.ui.common.WearListTimeText
import com.sza.knc.wear.ui.common.WearListVignette
import com.sza.knc.wear.ui.common.rotaryActionScroll
import com.sza.knc.wear.ui.common.wearBackAffordanceInset
import com.sza.knc.wear.ui.common.wearRingInset

private val TITLE_BOTTOM_PADDING = 6.dp
private val SECTION_TOP_PADDING = 8.dp
private val ITEM_VERTICAL_PADDING = 4.dp
private val ITEM_HORIZONTAL_PADDING = 10.dp
private val LEGEND_ICON_SIZE = 20.dp
private val LEGEND_ROW_GAP = 8.dp

private val WEAR_GAME_CONTROL_TOPICS = listOf(
    "board-controls" to R.string.wear_rules_control_board,
    "skip" to R.string.wear_rules_control_skip,
    "back" to R.string.wear_rules_control_back,
    "stats" to R.string.wear_rules_control_stats,
    "menu" to R.string.wear_rules_control_menu,
)

private val WEAR_ABOUT_TOPICS = listOf(
    "version" to R.string.wear_rules_about_version,
    "diagnostics" to R.string.wear_rules_about_diagnostics,
    "save" to R.string.wear_rules_about_save,
    "discard" to R.string.wear_rules_about_discard,
)

@Composable
fun WearGameRulesScreen(
    mode: GameMode,
    target: HelpTarget,
    onBack: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val descriptor = ContentMods.byGameMode(mode.name) ?: checkNotNull(ContentMods.byGameMode(GameMode.CLASSIC.name))
    val artwork = HistoricalArtwork.forMode(mode.name)
    val frames = rememberHistoricalPainters(artwork)
    val topic = when {
        target.id == "wear-about" -> R.string.wear_about_title to (
            listOf(
                R.string.wear_about_companion_phone_text,
                R.string.wear_about_privacy_summary,
                R.string.wear_diag_privacy_notice,
            ) + WEAR_ABOUT_TOPICS.map { it.second }
            )
        target.anchor == "mode" -> ContentR.string.game_mode_picker_title to listOf(ContentR.string.game_help_visual_mode)
        target.anchor == "board" -> R.string.wear_game_menu_board_type to listOf(ContentR.string.game_help_board_type)
        else -> ContentR.string.wear_game_rules_title to listOf(
            WearContentResolver.stringForKey(descriptor.helpStringKeys.intro), R.string.wear_game_rules_controls,
        )
    }
    val legendRows = listOf(
        descriptor.assets.legendPlayer to descriptor.helpStringKeys.legendPlayer,
        descriptor.assets.legendKryvavitsa to descriptor.helpStringKeys.legendKryvavitsa,
        descriptor.assets.legendShadow to descriptor.helpStringKeys.legendShadow,
        descriptor.assets.legendExit to descriptor.helpStringKeys.legendExit,
        descriptor.assets.legendWall to descriptor.helpStringKeys.legendWall,
    )
    val historicalRows = artwork?.let {
        listOf(listOf(it.player), listOf(it.kryvavitsa), it.shadows, listOf(it.exit), listOf(it.wall))
    }
    val horizontalInset = wearRingInset() + ITEM_HORIZONTAL_PADDING

    Scaffold(
        timeText = { WearListTimeText(listState) },
        vignette = { WearListVignette() },
        positionIndicator = { PositionIndicator(listState) },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            ScalingLazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = horizontalInset,
                    end = horizontalInset,
                    top = 24.dp,
                    bottom = 24.dp,
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .rotaryActionScroll(listState),
            ) {
                item {
                    Text(
                        text = stringResource(topic.first),
                        style = MaterialTheme.typography.title2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = TITLE_BOTTOM_PADDING),
                    )
                }
                topic.second.forEach { text ->
                    item {
                        Text(
                            text = stringResource(text),
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                }
                if (target.id == "wear-game" && target.anchor == null) {
                    item {
                        Text(
                            text = stringResource(R.string.wear_rules_controls_title),
                            style = MaterialTheme.typography.caption1,
                            color = MaterialTheme.colors.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = SECTION_TOP_PADDING),
                        )
                    }
                    WEAR_GAME_CONTROL_TOPICS.forEach { (_, textRes) ->
                        item {
                            Text(
                                text = stringResource(textRes),
                                style = MaterialTheme.typography.body2,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = ITEM_VERTICAL_PADDING),
                            )
                        }
                    }
                    item {
                        Text(
                            text = stringResource(ContentR.string.wear_game_rules_legend_title),
                            style = MaterialTheme.typography.caption1,
                            color = MaterialTheme.colors.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = SECTION_TOP_PADDING),
                        )
                    }
                    legendRows.forEachIndexed { index, (assetId, stringKey) ->
                        val variants = historicalRows?.get(index).takeIf { frames != null }
                        if (variants == null) {
                            item {
                                LegendRow(
                                    painterResource(WearContentResolver.drawableForAssetId(assetId)),
                                    stringResource(WearContentResolver.stringForKey(stringKey)),
                                )
                            }
                        } else {
                            variants.forEach { path ->
                                item {
                                    LegendRow(checkNotNull(frames).getValue(path), stringResource(WearContentResolver.stringForKey(stringKey)))
                                }
                            }
                        }
                    }
                }
            }

            WearBackAffordance(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = wearBackAffordanceInset()),
            )
        }
    }
}

@Composable
private fun LegendRow(
    painter: Painter,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LEGEND_ROW_GAP),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = ITEM_VERTICAL_PADDING)
            .semantics(mergeDescendants = true) { contentDescription = text },
    ) {
        Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.size(LEGEND_ICON_SIZE),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.caption2,
            modifier = Modifier.weight(1f),
        )
    }
}
