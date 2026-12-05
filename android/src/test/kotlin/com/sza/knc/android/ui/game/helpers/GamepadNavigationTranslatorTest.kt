package com.sza.knc.android.ui.game.helpers

import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamepadNavigationTranslatorTest {

    @Test
    fun leftStickAxes_mapFourDirectionsAndIgnoreDeadzoneOrHatNeutral() {
        val translator = GamepadNavigationTranslator(now = { 1_000L })

        assertNull(translator.translateAxes(x = 0f, y = 0f, z = 0f, rz = 0f))
        assertNull(translator.translateAxes(x = 0.20f, y = -0.25f, z = 0f, rz = 0f))

        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_UP), translator.translateAxes(0f, -0.9f, 0f, 0f))
        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_DOWN), translator.translateAxes(0f, 0.9f, 0f, 0f))
        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_LEFT), translator.translateAxes(-0.9f, 0f, 0f, 0f))
        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_RIGHT), translator.translateAxes(0.9f, 0f, 0f, 0f))
    }

    @Test
    fun heldStick_consumesIntermediateMotionAndAcceleratesRepeat() {
        var nowMs = 1_000L
        val translator = GamepadNavigationTranslator(now = { nowMs })

        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_RIGHT), translator.translateAxes(0.8f, 0f, 0f, 0f))

        // Within BASE_REPEAT_MS, motion stays consumed so synthetic DPAD keys are not emitted.
        nowMs += GamepadNavigationTranslator.BASE_REPEAT_MS - 1L
        assertEquals(GamepadNavIntent.Consumed, translator.translateAxes(0.8f, 0f, 0f, 0f))

        for (step in 0 until GamepadNavigationTranslator.ACCEL_REPEAT_THRESHOLD) {
            nowMs += GamepadNavigationTranslator.BASE_REPEAT_MS
            assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_RIGHT), translator.translateAxes(0.8f, 0f, 0f, 0f))
        }

        // After threshold, repeat interval drops to FAST_REPEAT_MS while still consuming sub-interval events.
        nowMs += GamepadNavigationTranslator.FAST_REPEAT_MS - 1L
        assertEquals(GamepadNavIntent.Consumed, translator.translateAxes(0.8f, 0f, 0f, 0f))
        nowMs += 1L
        assertEquals(GamepadNavIntent.FocusMove(View.FOCUS_RIGHT), translator.translateAxes(0.8f, 0f, 0f, 0f))
    }
}
