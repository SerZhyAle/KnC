package com.sza.knc.android.ui.game.helpers

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.R
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.BoardTypePersonalRecords
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsStore

/**
 * Displays local offline Personal Records on Android separated by board type
 * (Square Growing and Round Fixed), with a confirmation prompt before clearing records.
 */
class PersonalRecordsDialogManager(
    private val context: Context,
) {
    private var activeDialog: AlertDialog? = null
    private var confirmDialog: AlertDialog? = null
    private var selectedType: GameType = GameType.SQUARE_GROWING
    private var latestStore: PersonalRecordsStore = PersonalRecordsStore()
    private var onResetAction: (() -> Unit)? = null

    val isOpen: Boolean
        get() = activeDialog?.isShowing == true

    fun show(
        store: PersonalRecordsStore,
        initialGameType: GameType,
        onResetRecords: () -> Unit,
    ) {
        selectedType = initialGameType
        latestStore = store
        onResetAction = onResetRecords
        openDialog()
    }

    fun update(store: PersonalRecordsStore) {
        latestStore = store
        val dialog = activeDialog
        if (dialog != null && dialog.isShowing) {
            dialog.setMessage(formatBody(latestStore, selectedType))
        }
    }

    fun dismiss() {
        confirmDialog?.dismiss()
        confirmDialog = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun openDialog() {
        dismiss()
        val otherType = otherBoardType(selectedType)
        val otherLabel = context.getString(GameTypeMenuManager.labelRes(otherType))
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(ContentR.string.records_title)
            .setMessage(formatBody(latestStore, selectedType))
            .setPositiveButton(otherLabel) { _, _ ->
                selectedType = otherType
                openDialog()
            }
            .setNeutralButton(ContentR.string.records_reset) { _, _ ->
                confirmReset()
            }
            .setNegativeButton(R.string.action_close, null)
            .setOnDismissListener {
                if (activeDialog === dialogRef) {
                    activeDialog = null
                }
            }
            .show()
        activeDialog = dialogRef
    }

    private fun confirmReset() {
        confirmDialog?.dismiss()
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(ContentR.string.records_reset)
            .setMessage(ContentR.string.records_reset_confirm)
            .setPositiveButton(ContentR.string.records_reset) { _, _ ->
                onResetAction?.invoke()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setOnDismissListener {
                if (confirmDialog === dialogRef) {
                    confirmDialog = null
                }
            }
            .show()
        confirmDialog = dialogRef
    }

    private fun otherBoardType(type: GameType): GameType = when (type) {
        GameType.SQUARE_GROWING -> GameType.ROUND_FIXED
        GameType.ROUND_FIXED -> GameType.SQUARE_GROWING
    }

    private fun formatBody(store: PersonalRecordsStore, gameType: GameType): String {
        val boardLabel = context.getString(GameTypeMenuManager.labelRes(gameType))
        val section: BoardTypePersonalRecords = store.forGameType(gameType)
        val lines = mutableListOf(boardLabel, "")
        if (section.isEmpty) {
            lines += context.getString(ContentR.string.records_empty)
            return lines.joinToString("\n")
        }
        lines += context.getString(ContentR.string.records_lifetime_heading)
        lines += context.getString(ContentR.string.records_best_score, section.bestScore)
        if (section.hasFinishedRuns) {
            lines += context.getString(ContentR.string.records_deepest_level, section.deepestLevel)
            lines += context.getString(ContentR.string.records_longest_streak, section.longestStreak)
            lines += context.getString(ContentR.string.records_total_games, section.totalGames)
            lines += context.getString(ContentR.string.records_total_shadows, section.totalShadowsCrushed)
        }
        if (section.topRuns.isNotEmpty()) {
            lines += ""
            lines += context.getString(ContentR.string.records_top_runs_heading)
            section.topRuns.forEachIndexed { index, run ->
                lines += context.getString(
                    ContentR.string.records_run_row,
                    index + 1,
                    PersonalRecordsStore.formatEpochDate(run.completedAtEpochMillis),
                    run.score,
                    run.levelReached,
                    run.turns,
                )
            }
        }
        return lines.joinToString("\n")
    }
}
