package com.sza.knc.wear.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.wear.BuildConfig
import com.sza.knc.wear.R
import com.sza.knc.wear.diagnostics.PreparedWearDiagnostics
import com.sza.knc.wear.diagnostics.WearDiagnosticsExporter
import com.sza.knc.wear.ui.common.WearBackAffordance
import com.sza.knc.wear.ui.common.WearListTimeText
import com.sza.knc.wear.ui.common.WearListVignette
import com.sza.knc.wear.ui.common.rotaryActionScroll
import com.sza.knc.wear.ui.common.wearBackAffordanceInset
import com.sza.knc.wear.ui.common.wearRingInset
import java.io.File

private val TITLE_BOTTOM_PADDING = 6.dp
private val SECTION_TOP_PADDING = 8.dp
private val ITEM_VERTICAL_PADDING = 4.dp
private val ITEM_HORIZONTAL_PADDING = 10.dp

@Composable
fun WearGameAboutScreen(
    onOpenRules: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val horizontalInset = wearRingInset() + ITEM_HORIZONTAL_PADDING
    val companionPhoneUrl = stringResource(R.string.wear_about_companion_phone_url).trim()
    var preparedDiag by remember { mutableStateOf<PreparedWearDiagnostics?>(null) }
    var diagStatus by remember { mutableStateOf<String?>(null) }

    DisposableEffect(preparedDiag) {
        val current = preparedDiag
        onDispose {
            WearDiagnosticsExporter.discardTemp(current)
        }
    }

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
                        text = stringResource(R.string.wear_about_title),
                        style = MaterialTheme.typography.title2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = TITLE_BOTTOM_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(ContentR.string.game_title),
                        style = MaterialTheme.typography.caption1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_description),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_version_format, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_author_label),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = SECTION_TOP_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_author_name),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_author_site),
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_companion_label),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = SECTION_TOP_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_companion_phone_text),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                if (companionPhoneUrl.isNotEmpty()) {
                    item {
                        Text(
                            text = companionPhoneUrl,
                            style = MaterialTheme.typography.caption2,
                            color = MaterialTheme.colors.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_support_label),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = SECTION_TOP_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_privacy_summary),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_support_contact, SupportConfig.SUPPORT_EMAIL),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.wear_about_support_response),
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = ITEM_VERTICAL_PADDING),
                    )
                }
                if (BuildConfig.PUBLIC_SURFACES_LIVE) {
                    item {
                        Text(
                            text = SupportConfig.PRIVACY_POLICY_URL,
                            style = MaterialTheme.typography.caption2,
                            color = MaterialTheme.colors.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                    item {
                        Text(
                            text = SupportConfig.ISSUE_TRACKER_URL,
                            style = MaterialTheme.typography.caption2,
                            color = MaterialTheme.colors.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                }
                if (preparedDiag == null) {
                    item {
                        val errorText = stringResource(R.string.wear_diag_error)
                        Chip(
                            onClick = {
                                diagStatus = try {
                                    preparedDiag = WearDiagnosticsExporter.prepare(context)
                                    null
                                } catch (_: Exception) {
                                    errorText
                                }
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_about_diagnostics),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = SECTION_TOP_PADDING),
                        )
                    }
                } else {
                    val current = preparedDiag!!
                    item {
                        Text(
                            text = stringResource(R.string.wear_diag_privacy_notice),
                            style = MaterialTheme.typography.caption2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                    item {
                        Text(
                            text = stringResource(R.string.wear_diag_file_info, current.bundle.fileName, current.bundle.totalBytes),
                            style = MaterialTheme.typography.caption2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                    item {
                        Text(
                            text = current.bundle.previewText,
                            style = MaterialTheme.typography.caption2,
                            textAlign = TextAlign.Start,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                    item {
                        val savedText = stringResource(R.string.wear_diag_saved)
                        val errorText = stringResource(R.string.wear_diag_error)
                        Chip(
                            onClick = {
                                diagStatus = try {
                                    WearDiagnosticsExporter.saveLocalCopy(current, File(context.filesDir, "diagnostics"))
                                    WearDiagnosticsExporter.discardTemp(current)
                                    preparedDiag = null
                                    savedText
                                } catch (_: Exception) {
                                    errorText
                                }
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_diag_save),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            colors = ChipDefaults.primaryChipColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                WearDiagnosticsExporter.discardTemp(current)
                                preparedDiag = null
                                diagStatus = null
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_diag_discard),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                }
                if (diagStatus != null) {
                    item {
                        Text(
                            text = diagStatus.orEmpty(),
                            style = MaterialTheme.typography.caption2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = ITEM_VERTICAL_PADDING),
                        )
                    }
                }
                item {
                    Chip(
                        onClick = onOpenRules,
                        label = {
                            Text(
                                text = stringResource(ContentR.string.wear_game_menu_rules),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = SECTION_TOP_PADDING),
                    )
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
