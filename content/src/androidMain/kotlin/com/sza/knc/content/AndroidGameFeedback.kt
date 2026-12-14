package com.sza.knc.content

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import java.io.IOException

/** Activity-owned playback and local preferences shared by the two Android editions. */
class AndroidGameFeedback(context: Context, soundDefault: Boolean) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("game_feedback", Context.MODE_PRIVATE)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<GameCue, Int>()
    private val ready = mutableSetOf<Int>()
    private var actionStream = 0
    private var stompStream = 0
    private var started = false

    var soundEnabled: Boolean = preferences.getBoolean("sound", soundDefault)
        private set
    var hapticsEnabled: Boolean = preferences.getBoolean("haptics", true)
        private set

    fun enableSound(enabled: Boolean) {
        soundEnabled = enabled
        preferences.edit().putBoolean("sound", enabled).apply()
        if (enabled && started) prepareAudio() else releaseAudio()
    }

    fun enableHaptics(enabled: Boolean) {
        hapticsEnabled = enabled
        preferences.edit().putBoolean("haptics", enabled).apply()
    }

    fun start() {
        started = true
        if (soundEnabled) prepareAudio()
    }

    fun stop() {
        started = false
        stopStreams()
    }

    fun close() {
        started = false
        releaseAudio()
    }

    fun play(feedback: GameFeedback, target: View) {
        if (!started) return
        if (hapticsEnabled) feedback.haptic?.let { target.performHapticFeedback(hapticEffect(it)) }
        val player = pool ?: return
        if (audioManager?.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            stopStreams()
            return
        }
        feedback.action?.let {
            if (actionStream != 0) player.stop(actionStream)
            actionStream = playSample(player, it)
        }
        if (feedback.stomp) {
            if (stompStream != 0) player.stop(stompStream)
            stompStream = playSample(player, GameCue.STOMP)
        }
    }

    private fun prepareAudio() {
        if (pool != null) return
        val player = runCatching {
            SoundPool.Builder()
                .setMaxStreams(2)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .build()
        }.getOrNull() ?: return
        pool = player
        player.setOnLoadCompleteListener { source, sample, status ->
            if (source === pool && status == 0) ready.add(sample)
        }
        for (cue in GameCue.entries) {
            val id = try {
                app.assets.openFd(cue.assetPath).use { player.load(it, 1) }
            } catch (_: IOException) {
                0
            }
            if (id != 0) samples[cue] = id
        }
    }

    private fun playSample(player: SoundPool, cue: GameCue): Int {
        val sample = samples[cue] ?: return 0
        return if (sample in ready) player.play(sample, 1f, 1f, 1, 0, 1f) else 0
    }

    private fun stopStreams() {
        if (actionStream != 0) pool?.stop(actionStream)
        if (stompStream != 0) pool?.stop(stompStream)
        actionStream = 0
        stompStream = 0
    }

    private fun releaseAudio() {
        stopStreams()
        pool?.release()
        pool = null
        samples.clear()
        ready.clear()
    }

    private fun hapticEffect(cue: GameCue): Int = when (cue) {
        GameCue.PUSH, GameCue.WALL_BREAK -> HapticFeedbackConstants.CLOCK_TICK
        GameCue.CRUSH -> HapticFeedbackConstants.CONTEXT_CLICK
        GameCue.WIN -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        GameCue.CAPTURE -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        else -> HapticFeedbackConstants.CLOCK_TICK
    }
}
