package com.sza.knc.core.leaderboard

/**
 * The deterministic ranking order of contract rule 2.6.2: score DESC, then moves ASC, then the
 * server acceptance instant ASC, then entryId ASC. Ties never depend on arrival order; the final
 * entryId component keeps the order total and stable.
 */
object LeaderboardRankComparator : Comparator<LeaderboardEntryDto> {

    override fun compare(left: LeaderboardEntryDto, right: LeaderboardEntryDto): Int {
        if (left === right) return 0
        left.score.compareTo(right.score).let { if (it != 0) return -it }
        left.moves.compareTo(right.moves).let { if (it != 0) return it }
        left.acceptedAtEpochMs.compareTo(right.acceptedAtEpochMs).let { if (it != 0) return it }
        return left.entryId.compareTo(right.entryId)
    }

    /** Sorts a board page in place into the published rank order. */
    fun order(entries: List<LeaderboardEntryDto>): List<LeaderboardEntryDto> =
        entries.sortedWith(this)
}
