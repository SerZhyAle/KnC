package com.sza.knc.core.game

/** One finished local run recorded on-device for a specific [GameType]. */
data class PersonalRunRecord(
    val completedAtEpochMillis: Long,
    val score: Int,
    val levelReached: Int,
    val turns: Int,
    val wallPushes: Int = 0,
    val shadowsCrushed: Int = 0,
    val maxStreak: Int = 0
)

/** Lifetime highs and ranked local runs for one board type ([GameType]). */
data class BoardTypePersonalRecords(
    val bestScore: Int = 0,
    val deepestLevel: Int = 0,
    val longestStreak: Int = 0,
    val totalGames: Int = 0,
    val totalShadowsCrushed: Int = 0,
    val topRuns: List<PersonalRunRecord> = emptyList()
) {
    val isEmpty: Boolean
        get() = totalGames == 0 && bestScore == 0 && topRuns.isEmpty()

    val hasFinishedRuns: Boolean
        get() = totalGames > 0 || topRuns.isNotEmpty()
}

/** Summary produced when a run ends in defeat, ready for End-of-run UI across all editions. */
data class RunSummary(
    val gameType: GameType,
    val score: Int,
    val bestScore: Int,
    val isNewPersonalBest: Boolean,
    val levelReached: Int,
    val turns: Int,
    val wallPushes: Int,
    val shadowsCrushed: Int,
    val maxStreak: Int
)

/** Result of decoding persisted local personal records. */
sealed interface PersonalRecordsLoadResult {
    data object Missing : PersonalRecordsLoadResult
    data class Valid(val store: PersonalRecordsStore) : PersonalRecordsLoadResult
    data class Corrupted(val reason: String) : PersonalRecordsLoadResult
}

/** Outcome of recording a finished run into [PersonalRecordsStore]. */
data class RecordedRunOutcome(
    val store: PersonalRecordsStore,
    val summary: RunSummary
)

/**
 * Local, offline personal records separated by [GameType] (`SQUARE_GROWING` and `ROUND_FIXED`).
 * Serialized with delimiter-separated fields so it works identically across Android, Wear, Desktop,
 * and Web without external JSON dependencies.
 */
data class PersonalRecordsStore(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val squareGrowing: BoardTypePersonalRecords = BoardTypePersonalRecords(),
    val roundFixed: BoardTypePersonalRecords = BoardTypePersonalRecords()
) {
    fun forGameType(gameType: GameType): BoardTypePersonalRecords = when (gameType) {
        GameType.SQUARE_GROWING -> squareGrowing
        GameType.ROUND_FIXED -> roundFixed
    }

    /** Returns the live best score to show in the HUD (beaten live as the current score rises). */
    fun liveBestScore(gameType: GameType, currentScore: Int, snapshotHighScore: Int = 0): Int =
        maxOf(forGameType(gameType).bestScore, currentScore.coerceAtLeast(0), snapshotHighScore.coerceAtLeast(0))

    /**
     * Smoothly migrates an existing saved run's recorded high score as the starting personal best
     * when local personal records do not yet hold a higher score for [gameType].
     */
    fun migrateFromSnapshotHighScore(gameType: GameType, snapshotHighScore: Int): PersonalRecordsStore {
        val safeHigh = snapshotHighScore.coerceAtLeast(0)
        if (safeHigh <= 0) return this
        val current = forGameType(gameType)
        if (current.bestScore >= safeHigh) return this
        return withSection(gameType, current.copy(bestScore = safeHigh))
    }

    /**
     * Records a finished run (defeat) for [gameType], updating lifetime highs and the sorted
     * top-runs list capped to [maxTopRuns] (10 on Android/Desktop/Web, 5 on Wear OS).
     */
    fun recordFinishedRun(
        gameType: GameType,
        levelState: GameLevelState,
        completedAtEpochMillis: Long,
        runMaxStreak: Int = levelState.stats.survivalStreak,
        maxTopRuns: Int = DEFAULT_MAX_TOP_RUNS
    ): RecordedRunOutcome {
        val stats = levelState.stats
        val levelReached = levelState.config.levelNumber.coerceAtLeast(1)
        val safeScore = stats.score.coerceAtLeast(0)
        val safeTurns = stats.turns.coerceAtLeast(0)
        val safeWallPushes = stats.wallPushes.coerceAtLeast(0)
        val safeShadows = stats.shadowsCrushed.coerceAtLeast(0)
        val safeStreak = maxOf(runMaxStreak, stats.survivalStreak, stats.levelsCompleted).coerceAtLeast(0)

        val run = PersonalRunRecord(
            completedAtEpochMillis = completedAtEpochMillis.coerceAtLeast(0L),
            score = safeScore,
            levelReached = levelReached,
            turns = safeTurns,
            wallPushes = safeWallPushes,
            shadowsCrushed = safeShadows,
            maxStreak = safeStreak
        )
        // The score drops with every move, so the best score is the highest one the run reached, not the final one.
        return recordFinishedRun(gameType, run, maxTopRuns, peakScore = maxOf(safeScore, stats.highScore))
    }

    fun recordFinishedRun(
        gameType: GameType,
        run: PersonalRunRecord,
        maxTopRuns: Int = DEFAULT_MAX_TOP_RUNS,
        peakScore: Int = run.score
    ): RecordedRunOutcome {
        val cap = maxTopRuns.coerceAtLeast(1)
        val existing = forGameType(gameType)
        val isNewBest = peakScore > existing.bestScore && peakScore > 0
        val nextBest = maxOf(existing.bestScore, peakScore)
        val nextRuns = (existing.topRuns + run)
            .sortedWith(RUN_COMPARATOR)
            .take(cap)
        val updatedSection = existing.copy(
            bestScore = nextBest,
            deepestLevel = maxOf(existing.deepestLevel, run.levelReached),
            longestStreak = maxOf(existing.longestStreak, run.maxStreak),
            totalGames = existing.totalGames + 1,
            totalShadowsCrushed = existing.totalShadowsCrushed + run.shadowsCrushed.coerceAtLeast(0),
            topRuns = nextRuns
        )
        val summary = RunSummary(
            gameType = gameType,
            score = run.score,
            bestScore = nextBest,
            isNewPersonalBest = isNewBest,
            levelReached = run.levelReached,
            turns = run.turns,
            wallPushes = run.wallPushes,
            shadowsCrushed = run.shadowsCrushed,
            maxStreak = run.maxStreak
        )
        return RecordedRunOutcome(
            store = withSection(gameType, updatedSection),
            summary = summary
        )
    }

    fun toStorage(): String = listOf(
        schemaVersion.toString(),
        encodeSection(squareGrowing),
        encodeSection(roundFixed)
    ).joinToString(SECTION_SEPARATOR)

    private fun withSection(gameType: GameType, section: BoardTypePersonalRecords): PersonalRecordsStore =
        when (gameType) {
            GameType.SQUARE_GROWING -> copy(squareGrowing = section)
            GameType.ROUND_FIXED -> copy(roundFixed = section)
        }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val DEFAULT_MAX_TOP_RUNS = 10
        const val WEAR_MAX_TOP_RUNS = 5

        private val RUN_COMPARATOR: Comparator<PersonalRunRecord> = Comparator { a, b ->
            when {
                a.score != b.score -> b.score.compareTo(a.score)
                a.levelReached != b.levelReached -> b.levelReached.compareTo(a.levelReached)
                a.turns != b.turns -> a.turns.compareTo(b.turns)
                else -> b.completedAtEpochMillis.compareTo(a.completedAtEpochMillis)
            }
        }

        fun fromStorage(raw: String?): PersonalRecordsLoadResult {
            if (raw.isNullOrBlank()) return PersonalRecordsLoadResult.Missing
            val parts = raw.split(SECTION_SEPARATOR)
            if (parts.size != ROOT_FIELD_COUNT) {
                return PersonalRecordsLoadResult.Corrupted("Malformed personal records header.")
            }
            val version = parts[0].toIntOrNull()
                ?: return PersonalRecordsLoadResult.Corrupted("Invalid personal records schema version.")
            if (version != CURRENT_SCHEMA_VERSION) {
                return PersonalRecordsLoadResult.Corrupted("Unsupported personal records schema version: $version.")
            }
            val square = decodeSection(parts[1])
                ?: return PersonalRecordsLoadResult.Corrupted("Malformed square personal records section.")
            val round = decodeSection(parts[2])
                ?: return PersonalRecordsLoadResult.Corrupted("Malformed round personal records section.")
            return PersonalRecordsLoadResult.Valid(
                PersonalRecordsStore(
                    schemaVersion = version,
                    squareGrowing = square,
                    roundFixed = round
                )
            )
        }

        /** Formats epoch milliseconds as a compact UTC `YYYY-MM-DD` date without platform APIs. */
        fun formatEpochDate(epochMillis: Long): String {
            if (epochMillis <= 0L) return "-"
            val daysSinceEpoch = floorDiv(epochMillis, MILLIS_PER_DAY)
            val z = daysSinceEpoch + 719468L
            val era = (if (z >= 0L) z else z - 146096L) / 146097L
            val doe = (z - era * 146097L)
            val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val d = doy - (153L * mp + 2L) / 5L + 1L
            val m = mp + (if (mp < 10L) 3L else -9L)
            val year = y + (if (m <= 2L) 1L else 0L)
            val yearStr = year.toString().padStart(4, '0')
            val monthStr = m.toString().padStart(2, '0')
            val dayStr = d.toString().padStart(2, '0')
            return "$yearStr-$monthStr-$dayStr"
        }

        private fun floorDiv(a: Long, b: Long): Long {
            var q = a / b
            if ((a xor b) < 0L && q * b != a) q -= 1L
            return q
        }
    }
}

private const val SECTION_SEPARATOR = "\u001F"
private const val LIST_SEPARATOR = "\u001E"
private const val RUN_SEPARATOR = "\u001D"
private const val FIELD_SEPARATOR = ","
private const val ROOT_FIELD_COUNT = 3
private const val SECTION_HEADER_FIELDS = 5
private const val RUN_FIELDS = 7
private const val MILLIS_PER_DAY = 86_400_000L

private fun encodeSection(section: BoardTypePersonalRecords): String {
    val header = listOf(
        section.bestScore,
        section.deepestLevel,
        section.longestStreak,
        section.totalGames,
        section.totalShadowsCrushed
    ).joinToString(FIELD_SEPARATOR)
    val runs = section.topRuns.joinToString(RUN_SEPARATOR) { run ->
        listOf(
            run.completedAtEpochMillis,
            run.score,
            run.levelReached,
            run.turns,
            run.wallPushes,
            run.shadowsCrushed,
            run.maxStreak
        ).joinToString(FIELD_SEPARATOR)
    }
    return "$header$LIST_SEPARATOR$runs"
}

private fun decodeSection(raw: String): BoardTypePersonalRecords? {
    val split = raw.split(LIST_SEPARATOR)
    if (split.size != 2) return null
    val header = split[0].split(FIELD_SEPARATOR).mapNotNull { it.toIntOrNull() }
    if (header.size != SECTION_HEADER_FIELDS || header.any { it < 0 }) return null
    val runsRaw = split[1]
    val runs = if (runsRaw.isEmpty()) {
        emptyList()
    } else {
        val entries = runsRaw.split(RUN_SEPARATOR)
        val decoded = entries.mapNotNull(::decodeRun)
        if (decoded.size != entries.size) return null
        decoded
    }
    return BoardTypePersonalRecords(
        bestScore = header[0],
        deepestLevel = header[1],
        longestStreak = header[2],
        totalGames = header[3],
        totalShadowsCrushed = header[4],
        topRuns = runs
    )
}

private fun decodeRun(raw: String): PersonalRunRecord? {
    val parts = raw.split(FIELD_SEPARATOR)
    if (parts.size != RUN_FIELDS) return null
    val timestamp = parts[0].toLongOrNull()?.takeIf { it >= 0L } ?: return null
    val ints = parts.drop(1).mapNotNull { it.toIntOrNull() }
    if (ints.size != RUN_FIELDS - 1 || ints.any { it < 0 }) return null
    if (ints[1] < 1) return null
    return PersonalRunRecord(
        completedAtEpochMillis = timestamp,
        score = ints[0],
        levelReached = ints[1],
        turns = ints[2],
        wallPushes = ints[3],
        shadowsCrushed = ints[4],
        maxStreak = ints[5]
    )
}
