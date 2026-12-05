package com.sza.knc.android.ui.game.helpers

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

sealed interface GamepadNavIntent {
    data class FocusMove(val direction: Int) : GamepadNavIntent
    data class Scroll(val dx: Int, val dy: Int) : GamepadNavIntent
    data object Consumed : GamepadNavIntent
}

/**
 * Translates raw gamepad joystick motion into discrete navigation intents.
 * Hat axes are intentionally ignored because Android delivers hat-switch presses as KEYCODE_DPAD_*.
 */
class GamepadNavigationTranslator(
    private val now: () -> Long = { SystemClock.uptimeMillis() },
) {
    private var lastFocusDirection = 0
    private var focusRepeatCount = 0
    private var lastFocusEmitMs = Long.MIN_VALUE / 2
    private var lastScrollMs = Long.MIN_VALUE / 2

    fun translate(event: MotionEvent): GamepadNavIntent? {
        if (!event.isFromGamepad()) return null
        if (event.action != MotionEvent.ACTION_MOVE) return null

        return translateAxes(
            x = event.getAxisValue(MotionEvent.AXIS_X),
            y = event.getAxisValue(MotionEvent.AXIS_Y),
            z = event.getAxisValue(MotionEvent.AXIS_Z),
            rz = event.getAxisValue(MotionEvent.AXIS_RZ),
        )
    }

    fun translateAxes(x: Float, y: Float, z: Float, rz: Float): GamepadNavIntent? {
        val focus = resolveFocusMove(x, -y)
        if (focus != null) return focus
        return resolveScroll(z, rz)
    }

    private fun resolveFocusMove(x: Float, y: Float): GamepadNavIntent? {
        val direction = when {
            abs(x) <= DEADZONE && abs(y) <= DEADZONE -> 0
            abs(x) >= abs(y) -> if (x > 0f) View.FOCUS_RIGHT else View.FOCUS_LEFT
            else -> if (y > 0f) View.FOCUS_UP else View.FOCUS_DOWN
        }

        if (direction == 0) {
            lastFocusDirection = 0
            focusRepeatCount = 0
            return null
        }

        val timeNow = now()
        if (direction != lastFocusDirection) {
            lastFocusDirection = direction
            focusRepeatCount = 0
            lastFocusEmitMs = timeNow
            return GamepadNavIntent.FocusMove(direction)
        }

        val interval = if (focusRepeatCount >= ACCEL_REPEAT_THRESHOLD) FAST_REPEAT_MS else BASE_REPEAT_MS
        if (timeNow - lastFocusEmitMs < interval) return GamepadNavIntent.Consumed
        focusRepeatCount++
        lastFocusEmitMs = timeNow
        return GamepadNavIntent.FocusMove(direction)
    }

    private fun resolveScroll(z: Float, rz: Float): GamepadNavIntent.Scroll? {
        if (abs(z) <= DEADZONE && abs(rz) <= DEADZONE) return null

        val timeNow = now()
        if (timeNow - lastScrollMs < SCROLL_INTERVAL_MS) return null
        lastScrollMs = timeNow

        val dx = scrollStep(z)
        val dy = scrollStep(rz)
        if (dx == 0 && dy == 0) return null
        return GamepadNavIntent.Scroll(dx, dy)
    }

    private fun scrollStep(axisValue: Float): Int {
        val magnitude = abs(axisValue)
        if (magnitude <= DEADZONE) return 0
        val normalised = (magnitude - DEADZONE) / (1f - DEADZONE)
        val px = (MAX_SCROLL_STEP_PX * normalised).toInt()
        return if (axisValue > 0f) px else -px
    }

    private fun MotionEvent.isFromGamepad(): Boolean =
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD

    companion object {
        const val DEADZONE = 0.25f
        const val ACCEL_REPEAT_THRESHOLD = 6
        const val BASE_REPEAT_MS = 140L
        const val FAST_REPEAT_MS = 60L
        const val SCROLL_INTERVAL_MS = 16L
        const val MAX_SCROLL_STEP_PX = 48
    }
}
