package com.sza.knc.android.ui.game.helpers

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.R
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.RunSummary

/**
 * Displays the End-of-run summary dialog when a run ends in defeat on Android,
 * with direct actions to Restart level or Start a new game.
 */
class RunSummaryDialogManager(
    private val context: Context,
) {
    private var activeDialog: AlertDialog? = null

    val isOpen: Boolean
        get() = activeDialog?.isShowing == true

    fun show(
        summary: RunSummary,
        onRestartLevel: () -> Unit,
        onNewGame: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        dismiss()
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(ContentR.string.run_summary_title)
            .setMessage(formatBody(summary))
            .setPositiveButton(ContentR.string.game_restart_level) { _, _ ->
                onRestartLevel()
            }
            .setNeutralButton(ContentR.string.game_new_game) { _, _ ->
                onNewGame()
            }
            .setNegativeButton(R.string.action_close) { _, _ ->
                onDismiss()
            }
            .setOnCancelListener { onDismiss() }
            .setOnDismissListener {
                if (activeDialog === dialogRef) {
                    activeDialog = null
                }
            }
            .show()
        activeDialog = dialogRef
    }

    fun dismiss() {
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun formatBody(summary: RunSummary): String {
        val lines = mutableListOf<String>()
        if (summary.isNewPersonalBest) {
            lines += context.getString(ContentR.string.run_summary_new_best)
            lines += ""
        }
        lines += context.getString(ContentR.string.run_summary_score, summary.score)
        lines += context.getString(ContentR.string.run_summary_level, summary.levelReached)
        lines += context.getString(ContentR.string.run_summary_turns, summary.turns)
        lines += context.getString(ContentR.string.run_summary_walls, summary.wallPushes)
        lines += context.getString(ContentR.string.run_summary_shadows, summary.shadowsCrushed)
        return lines.joinToString("\n")
    }
}
