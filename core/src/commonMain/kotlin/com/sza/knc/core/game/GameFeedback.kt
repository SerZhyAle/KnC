package com.sza.knc.core.game

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback

/**
 * Sound and haptics for this turn, or null when nothing audible happened. Cues rank by their order
 * in [GameCue]: the most specific action replaces the plain step, and one haptic tap is kept.
 */
fun GameTurnResult.feedback(mode: GameMode): GameFeedback? {
    val cues = events.mapNotNull { event ->
        when (event) {
            is GameEvent.PlayerMoved -> GameCue.STEP
            is GameEvent.WallPushed -> GameCue.PUSH
            is GameEvent.WallDestroyed -> GameCue.WALL_BREAK
            is GameEvent.ShadowCrushed -> GameCue.CRUSH
            is GameEvent.PlayerBlocked -> GameCue.BLOCKED
            GameEvent.ExitReached -> GameCue.WIN
            is GameEvent.PlayerCaptured -> GameCue.CAPTURE
            is GameEvent.EnemyMoved, is GameEvent.EnemyStayed -> null
        }
    }
    val stomp = mode == GameMode.KRYVAVITSA && events.any { it is GameEvent.EnemyMoved }
    val action = cues.maxOrNull()
    if (action == null && !stomp) return null
    return GameFeedback(action, stomp, haptic = cues.filter { it in hapticCues }.maxOrNull())
}

private val hapticCues = setOf(GameCue.PUSH, GameCue.WALL_BREAK, GameCue.CRUSH, GameCue.WIN, GameCue.CAPTURE)
