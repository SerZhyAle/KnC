package com.sza.knc.web

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback
import kotlin.js.Promise
import kotlinx.browser.window
import org.khronos.webgl.ArrayBuffer

/**
 * Short game sounds over Web Audio. The audio context opens on the first turn, which is always a tap,
 * a click or a key press, so autoplay rules are met. A browser that still refuses, has no audio
 * hardware or cannot load a file leaves the game silent: the reason goes to the session log, once.
 */
class WebGameFeedback(
    initialSoundEnabled: Boolean,
    private val log: (String) -> Unit,
    private val openContext: () -> dynamic = { js("new (window.AudioContext || window.webkitAudioContext)()") },
    private val loadFile: (String) -> Promise<ArrayBuffer> = { path ->
        window.fetch(path).then { response -> response.arrayBuffer() }.unsafeCast<Promise<ArrayBuffer>>()
    },
) {
    var soundEnabled: Boolean = initialSoundEnabled
        private set

    private var context: dynamic = null
    private var unavailable = false
    private var silenceReported = false
    private var turn = 0
    private val files = mutableMapOf<GameCue, Promise<ArrayBuffer>>()
    private val samples = mutableMapOf<GameCue, Promise<Any?>>()
    private val action = Voice()
    private val stomp = Voice()

    init {
        if (soundEnabled) loadFiles()
    }

    fun enableSound(enabled: Boolean) {
        soundEnabled = enabled
        if (enabled) {
            loadFiles()
        } else {
            turn++
            action.stop()
            stomp.stop()
        }
    }

    /** Call from the input handler itself: browsers unlock audio only during a user gesture. */
    fun play(feedback: GameFeedback) {
        if (!soundEnabled || unavailable) return
        val unlocked = try {
            unlock()
        } catch (error: Throwable) {
            unavailable = true
            reportSilence(error)
            return
        }
        turn++
        feedback.action?.let { action.play(it, unlocked) }
        if (feedback.stomp) stomp.play(GameCue.STOMP, unlocked)
    }

    private fun loadFiles() {
        GameCue.entries.forEach { cue ->
            files.getOrPut(cue) { loadFile(cue.assetPath).also { it.catch(::reportSilence) } }
        }
    }

    private fun unlock(): Promise<Any?> {
        if (context == null) {
            context = openContext()
            GameCue.entries.forEach { cue -> samples[cue] = decode(cue).also { it.catch(::reportSilence) } }
        }
        if (context.state == "running") return Promise.resolve(null)
        return context.resume().unsafeCast<Promise<Any?>>()
    }

    /** The callback form is the one every supported Safari has; newer browsers also return a promise. */
    private fun decode(cue: GameCue): Promise<Any?> = files.getValue(cue).then { bytes ->
        Promise<Any?> { resolve, reject -> context.decodeAudioData(bytes, resolve, reject)?.catch(reject) }
    }.unsafeCast<Promise<Any?>>()

    private fun reportSilence(error: Throwable) {
        if (silenceReported) return
        silenceReported = true
        log("Game audio unavailable: ${error.message ?: "refused by the browser"}")
    }

    /** One sound at a time: a newer cue replaces the one still playing. */
    private inner class Voice {
        private var source: dynamic = null

        fun play(cue: GameCue, unlocked: Promise<Any?>) {
            stop()
            val requestedTurn = turn
            Promise.all(arrayOf(unlocked, samples.getValue(cue)))
                // Audio that became ready after the next turn started is stale: drop it.
                .then { ready -> if (requestedTurn == turn) start(ready[1]) }
                .catch(::reportSilence)
        }

        fun stop() {
            source?.stop()
            source = null
        }

        private fun start(buffer: Any?) {
            val next = context.createBufferSource()
            next.buffer = buffer
            next.connect(context.destination)
            next.start()
            source = next
        }
    }
}
