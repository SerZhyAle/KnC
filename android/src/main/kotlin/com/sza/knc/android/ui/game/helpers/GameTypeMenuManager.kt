package com.sza.knc.android.ui.game.helpers

import android.content.Context
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.R
import com.sza.knc.android.util.setHelpTitle
import com.sza.knc.core.game.GameType

class GameTypeMenuManager(
    private val context: Context,
) {
    private var activeDialog: AlertDialog? = null

    fun show(
        current: GameType,
        needsConfirmation: Boolean,
        onHelp: () -> Unit,
        onConfirmed: (GameType) -> Unit,
    ) {
        show(
            current = current,
            shouldConfirm = { needsConfirmation },
            onHelp = onHelp,
            onConfirmed = onConfirmed,
        )
    }

    fun show(
        current: GameType,
        shouldConfirm: (GameType) -> Boolean,
        onHelp: () -> Unit,
        onConfirmed: (GameType) -> Unit,
    ) {
        dismiss()
        val types = GameType.entries.toList()
        val labels = types.map { type -> context.getString(labelRes(type)) }.toTypedArray()
        val checkedIndex = types.indexOf(current).coerceAtLeast(0)

        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setHelpTitle(R.string.game_type_picker_title, openHelp = onHelp)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val selected = types.getOrNull(which)
                dialog.dismiss()
                if (selected == null || selected == current) return@setSingleChoiceItems
                if (shouldConfirm(selected)) {
                    confirmSwitch(selected, onConfirmed)
                } else {
                    onConfirmed(selected)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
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

    private fun confirmSwitch(selected: GameType, onConfirmed: (GameType) -> Unit) {
        dismiss()
        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.game_type_switch_confirm_title)
            .setMessage(R.string.game_type_switch_confirm_message)
            .setPositiveButton(R.string.action_confirm_new_run) { _, _ ->
                onConfirmed(selected)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setOnDismissListener {
                if (activeDialog === dialogRef) {
                    activeDialog = null
                }
            }
            .show()
        activeDialog = dialogRef
    }

    companion object {
        @StringRes
        fun labelRes(gameType: GameType): Int = when (gameType) {
            GameType.SQUARE_GROWING -> R.string.game_type_square_growing
            GameType.ROUND_FIXED -> R.string.game_type_round_fixed
        }
    }
}
