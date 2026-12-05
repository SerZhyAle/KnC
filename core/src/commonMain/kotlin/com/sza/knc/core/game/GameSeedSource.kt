package com.sza.knc.core.game

class GameSeedSource(
    private val clock: () -> Long
) {
    private var nonce: Long = 0L

    fun nextSeed(levelNumber: Int): Long {
        nonce += 1L
        return clock() + (nonce * SEED_NONCE_STEP) + levelNumber
    }

    private companion object {
        const val SEED_NONCE_STEP = 104729L
    }
}
