package com.sza.knc.android.ui.game.helpers

import android.content.Context
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.util.setHelpTitle
import com.sza.knc.content.ContentMods
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode

class GameModeMenuManager(
    private val context: Context,
) {
    private var activeDialog: AlertDialog? = null

    fun show(
        current: GameMode,
        onHelp: () -> Unit,
        onFeedbackSettings: () -> Unit,
        onSelected: (GameMode) -> Unit,
    ) {
        dismiss()
        val modes = GameMode.entries.toList()
        val labels = modes.map { mode -> describe(context, mode) }.toTypedArray()
        val checkedIndex = modes.indexOf(current).coerceAtLeast(0)

        var dialogRef: AlertDialog? = null
        dialogRef = MaterialAlertDialogBuilder(context)
            .setHelpTitle(ContentR.string.game_mode_picker_title, openHelp = onHelp)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                modes.getOrNull(which)?.let(onSelected)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(ContentR.string.game_feedback_settings) { _, _ -> onFeedbackSettings() }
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

    companion object {
        @StringRes
        fun labelRes(mode: GameMode): Int {
            val descriptor = ContentMods.byGameMode(mode.name)
            if (descriptor != null) {
                return ContentResourceResolver.stringForKey(descriptor.nameKey)
            }
            return when (mode) {
                GameMode.CLASSIC -> ContentR.string.game_mode_classic
                GameMode.KRYVAVITSA -> ContentR.string.game_mode_kryvavitsa
                GameMode.CONTRAST -> ContentR.string.game_mode_contrast
                GameMode.ORIGINAL_1999 -> ContentR.string.game_mode_original_1999
                GameMode.WINDOWS_2003 -> ContentR.string.game_mode_windows_2003
            }
        }

        /** "Name - what it changes", shared by the picker rows and the How to play screen. */
        fun describe(context: Context, mode: GameMode): String =
            "${context.getString(labelRes(mode))} - ${context.getString(hintRes(mode))}"

        @StringRes
        private fun hintRes(mode: GameMode): Int = when (mode) {
            GameMode.CLASSIC -> ContentR.string.game_mode_classic_hint
            GameMode.KRYVAVITSA -> ContentR.string.game_mode_kryvavitsa_hint
            GameMode.CONTRAST -> ContentR.string.game_mode_contrast_hint
            GameMode.ORIGINAL_1999 -> ContentR.string.game_mode_original_1999_hint
            GameMode.WINDOWS_2003 -> ContentR.string.game_mode_windows_2003_hint
        }
    }
}
