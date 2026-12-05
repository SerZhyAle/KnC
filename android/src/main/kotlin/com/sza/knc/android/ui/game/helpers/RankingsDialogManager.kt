package com.sza.knc.android.ui.game.helpers

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.R
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardPanelState
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback

/**
 * Displays the scoped native Rankings dialog on Android, including offline fallback,
 * `inactive_rules_version` update hint, guest pseudonym, and data deletion confirmation.
 */
class RankingsDialogManager(
    private val context: Context,
) {
    private var activeDialog: AlertDialog? = null
    private var confirmDialog: AlertDialog? = null
    private var onRetryAction: (() -> Unit)? = null
    private var onDeleteAction: (() -> Unit)? = null

    val isOpen: Boolean
        get() = activeDialog?.isShowing == true

    fun show(
        state: LeaderboardPanelState,
        onRetry: () -> Unit,
        onDeleteData: () -> Unit,
    ) {
        onRetryAction = onRetry
        onDeleteAction = onDeleteData
        val existing = activeDialog
        if (existing != null && existing.isShowing) {
            existing.setMessage(formatBody(state))
            return
        }
        dismiss()
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(ContentR.string.leaderboard_title)
            .setMessage(formatBody(state))
            .setPositiveButton(ContentR.string.leaderboard_retry) { _, _ ->
                onRetryAction?.invoke()
            }
            .setNeutralButton(ContentR.string.leaderboard_delete_data) { _, _ ->
                confirmDeleteData()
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

    fun update(state: LeaderboardPanelState) {
        val dialog = activeDialog
        if (dialog != null && dialog.isShowing) {
            dialog.setMessage(formatBody(state))
        }
    }

    fun dismiss() {
        confirmDialog?.dismiss()
        confirmDialog = null
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun confirmDeleteData() {
        confirmDialog?.dismiss()
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(ContentR.string.leaderboard_delete_data)
            .setMessage(ContentR.string.leaderboard_delete_confirm)
            .setPositiveButton(ContentR.string.leaderboard_delete_data) { _, _ ->
                onDeleteAction?.invoke()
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

    private fun formatBody(state: LeaderboardPanelState): String {
        val boardName = context.getString(GameTypeMenuManager.labelRes(state.gameType))
        val lines = mutableListOf(
            context.getString(ContentR.string.leaderboard_board_scope, "$boardName (${state.boardConfiguration}, r${state.rulesVersion})"),
        )
        if (state.seasonId.isNotBlank()) {
            lines += context.getString(ContentR.string.leaderboard_season_label, state.seasonId)
        }
        state.guestPseudonym?.let { pseudonym ->
            lines += context.getString(ContentR.string.leaderboard_guest_label, pseudonym)
        }
        state.deletionRemovedCount?.let { removed ->
            lines += context.getString(ContentR.string.leaderboard_delete_done, removed)
        }
        when (val sub = state.lastSubmission) {
            is LeaderboardSubmissionFeedback.Accepted ->
                lines += context.getString(ContentR.string.leaderboard_submission_accepted, sub.entry.pseudonym, sub.entry.score)
            is LeaderboardSubmissionFeedback.UpdateRequired ->
                lines += (sub.updateHint.ifBlank { context.getString(ContentR.string.leaderboard_update_required) })
            else -> Unit
        }
        lines += ""
        when (state.status) {
            LeaderboardPanelLoadStatus.LOADING,
            LeaderboardPanelLoadStatus.IDLE -> lines += context.getString(ContentR.string.leaderboard_loading)
            LeaderboardPanelLoadStatus.UNAVAILABLE -> lines += context.getString(ContentR.string.leaderboard_unavailable)
            LeaderboardPanelLoadStatus.UPDATE_REQUIRED -> {
                val hint = state.updateHint?.takeIf { it.isNotBlank() }
                    ?: context.getString(ContentR.string.leaderboard_update_required)
                lines += hint
            }
            LeaderboardPanelLoadStatus.UNRANKED_BOARD -> lines += context.getString(ContentR.string.leaderboard_unranked_board)
            LeaderboardPanelLoadStatus.DISABLED -> lines += context.getString(ContentR.string.leaderboard_unavailable)
            LeaderboardPanelLoadStatus.READY -> {
                if (state.entries.isEmpty()) {
                    lines += context.getString(ContentR.string.leaderboard_empty)
                } else {
                    state.entries.forEachIndexed { index, entry ->
                        lines += context.getString(
                            ContentR.string.leaderboard_entry_row,
                            index + 1,
                            entry.pseudonym,
                            entry.score,
                            entry.moves,
                        )
                    }
                }
            }
        }
        return lines.joinToString("\n")
    }
}
