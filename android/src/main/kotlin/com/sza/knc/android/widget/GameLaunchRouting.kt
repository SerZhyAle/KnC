package com.sza.knc.android.widget

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.sza.knc.android.MainActivity
import com.sza.knc.android.ui.game.GameAboutActivity
import com.sza.knc.android.ui.game.GameHelpActivity
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode

enum class BackSource {
    SYSTEM_OR_KEY,
    TITLE_BUTTON,
}

enum class RootBackDecision {
    EXIT_BOARD_MOVEMENT_FOCUS,
    LEAVE_ROOT_GAME,
}

/**
 * Pure launch and root-navigation routing rules shared by the Android launcher,
 * home-screen widget, and secondary Help/About screens.
 */
object GameLaunchRouting {

    const val WIDGET_REQUEST_CODE_BASE: Int = 31_600
    const val LAUNCH_ACTION: String = Intent.ACTION_MAIN
    const val LAUNCH_CATEGORY: String = Intent.CATEGORY_LAUNCHER
    const val WIDGET_LAUNCH_FLAGS: Int =
        Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
    const val SECONDARY_ACTIVITY_FLAGS: Int = Intent.FLAG_ACTIVITY_SINGLE_TOP

    fun widgetRequestCode(appWidgetId: Int): Int = WIDGET_REQUEST_CODE_BASE + appWidgetId

    @DrawableRes
    fun widgetIconRes(): Int = ContentR.drawable.ic_widget_game_launch_accent

    @StringRes
    fun widgetLabelRes(): Int = ContentR.string.game_widget_label

    @StringRes
    fun widgetDescriptionRes(): Int = ContentR.string.game_widget_description

    fun decideRootBack(source: BackSource, boardMovementFocused: Boolean): RootBackDecision = when (source) {
        BackSource.TITLE_BUTTON -> RootBackDecision.LEAVE_ROOT_GAME
        BackSource.SYSTEM_OR_KEY -> if (boardMovementFocused) {
            RootBackDecision.EXIT_BOARD_MOVEMENT_FOCUS
        } else {
            RootBackDecision.LEAVE_ROOT_GAME
        }
    }

    fun shouldReloadOnWarmLaunch(hasActiveSession: Boolean): Boolean = !hasActiveSession

    fun createWidgetLaunchIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = LAUNCH_ACTION
            addCategory(LAUNCH_CATEGORY)
            flags = WIDGET_LAUNCH_FLAGS
        }

    fun createHelpIntent(context: Context, mode: GameMode, surface: String, anchor: String? = null): Intent =
        Intent(context, GameHelpActivity::class.java).apply {
            putExtra(GameHelpActivity.EXTRA_MODE, mode.name)
            putExtra(GameHelpActivity.EXTRA_SURFACE, surface)
            putExtra(GameHelpActivity.EXTRA_ANCHOR, anchor)
            addFlags(SECONDARY_ACTIVITY_FLAGS)
        }

    fun createAboutIntent(context: Context, mode: GameMode): Intent =
        Intent(context, GameAboutActivity::class.java).apply {
            putExtra(GameAboutActivity.EXTRA_MODE, mode.name)
            addFlags(SECONDARY_ACTIVITY_FLAGS)
        }
}
