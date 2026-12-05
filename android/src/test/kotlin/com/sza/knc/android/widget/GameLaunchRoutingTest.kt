package com.sza.knc.android.widget

import android.content.Intent
import com.sza.knc.content.R as ContentR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLaunchRoutingTest {

    @Test
    fun widgetLaunchContract_usesCanonicalResourcesAndSingleTaskFlags() {
        assertEquals(Intent.ACTION_MAIN, GameLaunchRouting.LAUNCH_ACTION)
        assertEquals(Intent.CATEGORY_LAUNCHER, GameLaunchRouting.LAUNCH_CATEGORY)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
            GameLaunchRouting.WIDGET_LAUNCH_FLAGS,
        )
        assertEquals(Intent.FLAG_ACTIVITY_SINGLE_TOP, GameLaunchRouting.SECONDARY_ACTIVITY_FLAGS)
        assertEquals(ContentR.drawable.ic_widget_game_launch_accent, GameLaunchRouting.widgetIconRes())
        assertEquals(ContentR.string.game_widget_label, GameLaunchRouting.widgetLabelRes())
        assertEquals(ContentR.string.game_widget_description, GameLaunchRouting.widgetDescriptionRes())
    }

    @Test
    fun widgetRequestCode_distinguishesWidgetInstancesWithoutCollisions() {
        val first = GameLaunchRouting.widgetRequestCode(1)
        val second = GameLaunchRouting.widgetRequestCode(2)
        assertEquals(GameLaunchRouting.WIDGET_REQUEST_CODE_BASE + 1, first)
        assertEquals(GameLaunchRouting.WIDGET_REQUEST_CODE_BASE + 2, second)
        assertNotEquals(first, second)
    }

    @Test
    fun decideRootBack_exitsBoardFocusOnlyOnSystemOrKeyAndAlwaysLeavesOnTitleBack() {
        assertEquals(
            RootBackDecision.EXIT_BOARD_MOVEMENT_FOCUS,
            GameLaunchRouting.decideRootBack(BackSource.SYSTEM_OR_KEY, boardMovementFocused = true),
        )
        assertEquals(
            RootBackDecision.LEAVE_ROOT_GAME,
            GameLaunchRouting.decideRootBack(BackSource.SYSTEM_OR_KEY, boardMovementFocused = false),
        )
        assertEquals(
            RootBackDecision.LEAVE_ROOT_GAME,
            GameLaunchRouting.decideRootBack(BackSource.TITLE_BUTTON, boardMovementFocused = true),
        )
        assertEquals(
            RootBackDecision.LEAVE_ROOT_GAME,
            GameLaunchRouting.decideRootBack(BackSource.TITLE_BUTTON, boardMovementFocused = false),
        )
    }

    @Test
    fun shouldReloadOnWarmLaunch_neverResetsAnActiveSession() {
        assertFalse(GameLaunchRouting.shouldReloadOnWarmLaunch(hasActiveSession = true))
        assertTrue(GameLaunchRouting.shouldReloadOnWarmLaunch(hasActiveSession = false))
    }
}
