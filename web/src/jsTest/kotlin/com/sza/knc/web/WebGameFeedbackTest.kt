package com.sza.knc.web

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.khronos.webgl.ArrayBuffer

class WebGameFeedbackTest {
    private val step = GameFeedback(GameCue.STEP, stomp = false, haptic = null)
    private val messages = mutableListOf<String>()
    private val loaded = mutableListOf<String>()

    private fun player(soundEnabled: Boolean, openContext: () -> dynamic) = WebGameFeedback(
        initialSoundEnabled = soundEnabled,
        log = { messages += it },
        openContext = openContext,
        loadFile = { path ->
            loaded += path
            Promise.resolve(ArrayBuffer(0))
        },
    )

    @Test
    fun aBrowserWithoutAudioStaysSilentAndIsAskedOnce() {
        var opened = 0
        val player = player(soundEnabled = true) {
            opened++
            throw IllegalStateException("no audio hardware")
        }

        player.play(step)
        player.play(step)

        assertEquals(1, opened)
        assertEquals(listOf("Game audio unavailable: no audio hardware"), messages)
    }

    @Test
    fun soundOffLoadsNothingAndNeverOpensAudio() {
        val player = player(soundEnabled = false) { error("audio must stay closed") }

        player.play(step)
        assertEquals(emptyList(), loaded)

        player.enableSound(true)
        assertEquals(GameCue.entries.map { it.assetPath }, loaded)

        player.enableSound(false)
        player.play(step)
        assertFalse(player.soundEnabled)
        assertEquals(emptyList(), messages)
    }
}
