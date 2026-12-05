package com.sza.knc.wear.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import kotlinx.coroutines.launch

class WearRotaryFocusStack {
    private val stack = mutableStateListOf<Any>()

    val topToken: Any? get() = stack.lastOrNull()

    fun push(token: Any) {
        stack.remove(token)
        stack.add(token)
    }

    fun remove(token: Any) {
        stack.remove(token)
    }
}

val LocalWearRotaryFocusStack = compositionLocalOf<WearRotaryFocusStack?> { null }

@Composable
fun rememberRotaryFocus(): FocusRequester {
    val focusRequester = remember { FocusRequester() }
    val stack = LocalWearRotaryFocusStack.current
    val token = remember { Any() }

    DisposableEffect(stack, token) {
        stack?.push(token)
        onDispose { stack?.remove(token) }
    }

    val isTop = stack == null || stack.topToken === token
    LaunchedEffect(isTop) {
        if (isTop) {
            try {
                focusRequester.requestFocus()
            } catch (_: IllegalStateException) {
                // Node not yet attached; Compose requests focus on next layout pass.
            }
        }
    }
    return focusRequester
}

/**
 * Claims rotary crown events on the non-scrolling game board so crown rotation never moves an
 * actor or leaks to a container behind the game screen (W02).
 */
@Composable
fun Modifier.rotaryActionSwallow(): Modifier {
    val focusRequester = rememberRotaryFocus()
    return this
        .onRotaryScrollEvent { true }
        .focusRequester(focusRequester)
        .focusable()
}

@Composable
fun Modifier.rotaryActionScroll(scrollState: ScrollState): Modifier {
    val focusRequester = rememberRotaryFocus()
    val coroutineScope = rememberCoroutineScope()
    return this
        .onRotaryScrollEvent { event ->
            coroutineScope.launch { scrollState.scrollBy(event.verticalScrollPixels) }
            true
        }
        .focusRequester(focusRequester)
        .focusable()
}

@Composable
fun Modifier.rotaryActionScroll(listState: ScalingLazyListState): Modifier {
    val focusRequester = rememberRotaryFocus()
    val coroutineScope = rememberCoroutineScope()
    return this
        .onRotaryScrollEvent { event ->
            coroutineScope.launch { listState.scrollBy(event.verticalScrollPixels) }
            true
        }
        .focusRequester(focusRequester)
        .focusable()
}
