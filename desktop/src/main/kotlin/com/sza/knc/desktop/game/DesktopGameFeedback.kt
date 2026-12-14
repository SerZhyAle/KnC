package com.sza.knc.desktop.game

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback
import com.sza.knc.desktop.DesktopLog
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Audio device access is kept off the window thread and rapid input cannot queue old cues. */
internal class DesktopGameFeedback(initialEnabled: Boolean) : AutoCloseable {
    @Volatile
    private var enabled = initialEnabled
    private val requests = Channel<GameFeedback?>(Channel.CONFLATED)

    init {
        CoroutineScope(Dispatchers.IO).launch {
            val clips = mutableMapOf<GameCue, Clip?>()
            var action: Clip? = null
            var stomp: Clip? = null
            fun clipFor(cue: GameCue): Clip? {
                if (!clips.containsKey(cue)) clips[cue] = openClip(cue)
                return clips[cue]
            }
            try {
                for (request in requests) {
                    if (request == null || !enabled) {
                        action?.stop()
                        stomp?.stop()
                        continue
                    }
                    request.action?.let {
                        action?.stop()
                        action = clipFor(it)?.also(::startClip)
                    }
                    if (request.stomp) {
                        stomp?.stop()
                        stomp = clipFor(GameCue.STOMP)?.also(::startClip)
                    }
                }
            } finally {
                clips.values.filterNotNull().forEach(Clip::close)
            }
        }
    }

    fun play(feedback: GameFeedback) {
        if (enabled) requests.trySend(feedback)
    }

    fun enableSound(value: Boolean) {
        enabled = value
        if (!value) requests.trySend(null)
    }

    override fun close() {
        enableSound(false)
        requests.close()
    }

    private fun startClip(clip: Clip) {
        if (enabled) {
            clip.framePosition = 0
            clip.start()
        }
    }

    private fun openClip(cue: GameCue): Clip? {
        val source = javaClass.getResourceAsStream("/${cue.assetPath}") ?: return null
        var clip: Clip? = null
        return try {
            source.buffered().use { buffer ->
                AudioSystem.getAudioInputStream(buffer).use { audio ->
                    AudioSystem.getClip().also {
                        clip = it
                        it.open(audio)
                    }
                }
            }
        } catch (error: Exception) {
            clip?.close()
            DesktopLog.record("Game audio unavailable: ${error.javaClass.simpleName}")
            null
        }
    }
}
