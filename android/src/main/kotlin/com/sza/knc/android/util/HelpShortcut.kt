package com.sza.knc.android.util

import android.app.Dialog
import android.content.res.Configuration
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.R
import com.sza.knc.android.databinding.DialogHelpTitleBinding
import com.sza.knc.content.R as ContentR

internal fun View.handleHelpShortcut(event: KeyEvent, openHelp: () -> Unit = { performClick() }): Boolean {
    if (event.keyCode != KeyEvent.KEYCODE_F1 || !event.hasNoModifiers()) return false
    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openHelp()
    return true
}

internal fun View.setHelpTooltip() {
    val config = resources.configuration
    val label = context.getString(ContentR.string.game_context_help)
    val tooltip = if (config.keyboard == Configuration.KEYBOARD_QWERTY &&
        config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
    ) {
        context.getString(R.string.action_help_shortcut, label)
    } else {
        label
    }
    TooltipCompat.setTooltipText(this, tooltip)
}

internal fun MaterialAlertDialogBuilder.setHelpTitle(
    @StringRes title: Int,
    openFocusedHelp: ((View?) -> Unit)? = null,
    onKeyIntercept: ((Dialog, KeyEvent) -> Boolean)? = null,
    openHelp: () -> Unit,
): MaterialAlertDialogBuilder {
    val header = DialogHelpTitleBinding.inflate(LayoutInflater.from(context))
    header.dialogTitle.setText(title)
    ViewCompat.setAccessibilityHeading(header.dialogTitle, true)
    header.dialogHelp.setHelpTooltip()
    header.dialogHelp.setOnClickListener { openHelp() }
    return setCustomTitle(header.root)
        .setOnKeyListener { dialog, _, event ->
            if (dialog is Dialog && onKeyIntercept?.invoke(dialog, event) == true) {
                return@setOnKeyListener true
            }
            header.dialogHelp.handleHelpShortcut(event) {
                if (openFocusedHelp == null) openHelp() else openFocusedHelp((dialog as? Dialog)?.currentFocus)
            }
        }
}
