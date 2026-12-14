package com.sza.knc.content

/** The short sounds one turn can make; the content build renders one mono WAV file per cue. */
enum class GameCue(private val fileName: String) {
    STEP("step"),
    PUSH("push"),
    WALL_BREAK("wall-break"),
    CRUSH("crush"),
    BLOCKED("blocked"),
    WIN("win"),
    CAPTURE("capture"),
    STOMP("stomp");

    val assetPath: String get() = "knc-content/audio/$fileName.wav"
}

/** What one turn plays: at most one action cue, the enemies' [stomp], and one haptic tap. */
data class GameFeedback(val action: GameCue?, val stomp: Boolean, val haptic: GameCue?)
