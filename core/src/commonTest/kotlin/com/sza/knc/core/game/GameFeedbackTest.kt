package com.sza.knc.core.game

import com.sza.knc.content.GameCue
import com.sza.knc.content.GameFeedback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GameFeedbackTest {
    private val here = GamePosition(1, 1)
    private val there = GamePosition(1, 2)
    private val moved = GameEvent.PlayerMoved(here, there)
    private val enemyMoved = GameEvent.EnemyMoved("k", GameEnemyType.KRYVAVITSA, here, there)
    private val enemyStayed = GameEvent.EnemyStayed("k", GameEnemyType.KRYVAVITSA, here)
    private val state = GameBoardGenerator().createInitialState(
        GameLevelProgression.configFor(GameType.SQUARE_GROWING, levelNumber = 1, seed = 1L),
    )

    private fun feedback(vararg events: GameEvent, mode: GameMode = GameMode.CLASSIC): GameFeedback? =
        GameTurnResult(state, accepted = true, events = events.toList()).feedback(mode)

    @Test
    fun theMostSpecificActionReplacesTheStep() {
        val pushed = GameEvent.WallPushed(here, there)
        val crushed = GameEvent.ShadowCrushed("s", there)
        val captured = GameEvent.PlayerCaptured("k", GameEnemyType.KRYVAVITSA)

        assertEquals(GameFeedback(GameCue.STEP, stomp = false, haptic = null), feedback(moved))
        assertEquals(GameFeedback(GameCue.PUSH, stomp = false, GameCue.PUSH), feedback(pushed, moved))
        assertEquals(GameFeedback(GameCue.CRUSH, stomp = false, GameCue.CRUSH), feedback(pushed, moved, crushed))
        assertEquals(
            GameFeedback(GameCue.WALL_BREAK, stomp = false, GameCue.WALL_BREAK),
            feedback(GameEvent.WallDestroyed(there), moved),
        )
        assertEquals(GameFeedback(GameCue.WIN, stomp = false, GameCue.WIN), feedback(moved, GameEvent.ExitReached))
        assertEquals(
            GameFeedback(GameCue.CAPTURE, stomp = false, GameCue.CAPTURE),
            feedback(pushed, moved, crushed, enemyMoved, captured),
        )
    }

    @Test
    fun blockedMovesThudWithoutHapticsAndIgnoredInputStaysSilent() {
        val blocked = GameEvent.PlayerBlocked(GameMoveRejectReason.OUT_OF_BOUNDS, here)
        val ignored = GameRulesEngine().applyMove(state.copy(status = GameStatus.GAME_OVER), GameDirection.UP)

        assertEquals(GameFeedback(GameCue.BLOCKED, stomp = false, haptic = null), feedback(blocked, enemyMoved))
        assertNull(ignored.feedback(GameMode.KRYVAVITSA))
    }

    @Test
    fun enemiesStompOnlyInKryvavitsaModeAndOnlyWhenTheyMove() {
        assertEquals(
            GameFeedback(GameCue.STEP, stomp = true, haptic = null),
            feedback(moved, enemyMoved, mode = GameMode.KRYVAVITSA),
        )
        assertEquals(GameFeedback(action = null, stomp = true, haptic = null), feedback(enemyMoved, mode = GameMode.KRYVAVITSA))
        assertNull(feedback(enemyMoved))
        assertNull(feedback(enemyStayed, mode = GameMode.KRYVAVITSA))
    }
}
