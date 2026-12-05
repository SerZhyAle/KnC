package com.sza.knc.core.game

object GameGuideArrow {
    fun targetFor(state: GameLevelState): GamePosition? {
        val player = state.player.position
        return state.board.exitPositions().minByOrNull { exit -> exit.manhattanDistanceTo(player) }
    }
}
