package com.sza.knc.wear.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import com.sza.knc.content.R as ContentR
import com.sza.knc.wear.ui.common.WearBackAffordance
import com.sza.knc.wear.ui.common.WearBackAffordanceGlyphSize
import com.sza.knc.wear.ui.common.WearBackAffordanceSize
import com.sza.knc.wear.ui.common.nonSwallowingClickable
import com.sza.knc.wear.ui.common.wearBackAffordanceInset

@Composable
private fun WearGameSkipTurnButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.CenterEnd,
        modifier = modifier
            .size(WearBackAffordanceSize)
            .nonSwallowingClickable(onClick = onClick),
    ) {
        Icon(
            imageVector = Icons.Filled.FastForward,
            contentDescription = stringResource(ContentR.string.wear_game_menu_skip_turn),
            tint = MaterialTheme.colors.secondary,
            modifier = Modifier.size(WearBackAffordanceGlyphSize),
        )
    }
}

@Composable
fun BoxScope.WearGameSideAffordances(
    skipVisible: Boolean,
    onBack: () -> Unit,
    onSkipTurn: () -> Unit,
) {
    val rimInset = wearBackAffordanceInset()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        WearBackAffordance(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = rimInset),
        )
        if (skipVisible) {
            WearGameSkipTurnButton(
                onClick = onSkipTurn,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = rimInset),
            )
        }
    }
}
