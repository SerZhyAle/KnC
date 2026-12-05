package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameDifficulty
import com.sza.knc.core.game.GameLevelConfig
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * GAME-LEADERBOARD conformance suite. The envelope, rank-key, tie-break and tolerance cases pin
 * the rung-1 catalog vectors (GAME-LEADERBOARD 0.1, vectors/v1); the replay cases are rung-2
 * engine replay transcripts generated here from the game's own core engine, never hand-fabricated.
 */
class LeaderboardReplayAndVectorTest {

    private val generator = GameBoardGenerator()
    private val engine = GameRulesEngine()
    private val replayer = LeaderboardRunReplayer()

    // ------------------------------------------------------------------ rank key (vector 03)

    @Test
    fun rankKey_difficultyAndEditionNeverChangeIt() {
        val easy = GameLevelConfig(
            levelNumber = 5,
            difficulty = GameDifficulty.EASY,
            width = 9,
            height = 9,
            shadowCount = 5,
            seed = 101L,
            gameType = GameType.SQUARE_GROWING
        )
        val hard = GameLevelConfig(
            levelNumber = 5,
            difficulty = GameDifficulty.HARD,
            width = 9,
            height = 9,
            shadowCount = 5,
            seed = 999L,
            gameType = GameType.SQUARE_GROWING
        )
        assertEquals("SQUARE_GROWING|square_growing|1", easy.boardConfigurationId().let { config ->
            LeaderboardRankKeyDto(easy.gameType, config, 1).wireRankKey()
        })
        assertEquals(easy.rankKey(), hard.rankKey())
    }

    @Test
    fun rankKey_eachComponentSeparatesIt() {
        val square = LeaderboardRankKeyDto(GameType.SQUARE_GROWING, "square_growing", 1)
        val round = LeaderboardRankKeyDto(GameType.ROUND_FIXED, "round_12x11", 1)
        val compact = LeaderboardRankKeyDto(GameType.ROUND_FIXED, "round_10x9", 1)
        val versionTwo = LeaderboardRankKeyDto(GameType.SQUARE_GROWING, "square_growing", 2)
        assertTrue(square.wireRankKey() != round.wireRankKey())
        assertTrue(round.wireRankKey() != compact.wireRankKey())
        assertTrue(square.wireRankKey() != versionTwo.wireRankKey())
        assertEquals(square, LeaderboardRankKeyDto.fromWireRankKey("SQUARE_GROWING|square_growing|1"))
        assertEquals(compact, LeaderboardRankKeyDto.fromWireRankKey("ROUND_FIXED|round_10x9|1"))
        assertNull(LeaderboardRankKeyDto.fromWireRankKey("SQUARE_GROWING|square_growing"))
    }

    @Test
    fun rankKey_nonCanonicalBoardsAreUnranked() {
        val customSquare = GameLevelConfig(
            levelNumber = 5,
            width = 11,
            height = 11,
            seed = 1L,
            gameType = GameType.SQUARE_GROWING
        )
        assertEquals("square_custom_11x11", customSquare.boardConfigurationId())
        val customRound = GameLevelConfig(
            levelNumber = 4,
            width = 12,
            height = 10,
            seed = 1L,
            gameType = GameType.ROUND_FIXED
        )
        assertEquals("round_custom_12x10", customRound.boardConfigurationId())
        assertTrue(!LeaderboardWire.isRankedBoardConfiguration("square_custom_11x11"))
        assertTrue(!LeaderboardWire.isRankedBoardConfiguration("round_custom_12x10"))
        assertTrue(LeaderboardWire.isRankedBoardConfiguration("square_growing"))
        assertTrue(LeaderboardWire.isRankedBoardConfiguration("round_12x11"))
        assertTrue(LeaderboardWire.isRankedBoardConfiguration("round_10x9"))
    }

    @Test
    fun rankKey_geometryIsPinnedToTheProgression() {
        // square: side = min(20, 8 + level / 3), shadowCount = level
        assertEquals(8, GameLevelProgression.squareBoardSizeForLevel(1))
        assertEquals(9, GameLevelProgression.squareBoardSizeForLevel(3))
        assertEquals(10, GameLevelProgression.squareBoardSizeForLevel(6))
        assertEquals(20, GameLevelProgression.squareBoardSizeForLevel(40))
        assertEquals(1, GameLevelProgression.squareShadowCountForLevel(1))
        assertEquals(3, GameLevelProgression.squareShadowCountForLevel(3))
        assertEquals(6, GameLevelProgression.squareShadowCountForLevel(6))
        assertEquals(40, GameLevelProgression.squareShadowCountForLevel(40))
        // round: shadowCount = min(5, 2 + (level - 1) / 3)
        assertEquals(2, GameLevelProgression.roundShadowCountForLevel(1))
        assertEquals(3, GameLevelProgression.roundShadowCountForLevel(4))
        assertEquals(4, GameLevelProgression.roundShadowCountForLevel(7))
        assertEquals(5, GameLevelProgression.roundShadowCountForLevel(10))
        assertEquals(5, GameLevelProgression.roundShadowCountForLevel(13))
    }

    // ------------------------------------------------------------------ rung-2 engine transcripts

    /**
     * Generates a real run ending in the terminal loss state with the game's own engine: a static
     * player skipping until captured. The identical engine then replays the recorded log.
     */
    private fun engineRunEndingInLoss(
        gameType: GameType,
        boardConfiguration: String,
        maxActions: Int = 2000
    ): LeaderboardSubmissionRequest {
        for (seed in listOf(101L, 202L, 303L, 111L, 222L, 121L, 242L, 1L, 2L, 3L)) {
            val config = GameLevelProgression.configFor(
                gameType = gameType,
                levelNumber = 1,
                seed = seed,
                roundCompact = boardConfiguration == "round_10x9"
            )
            if (config.boardConfigurationId() != boardConfiguration) continue
            var state = generator.createInitialState(config)
            val actions = mutableListOf(LeaderboardMoveAction.SKIP)
            while (state.status == GameStatus.PLAYING) {
                val result = engine.applySkipTurn(state)
                state = result.state
                if (state.status != GameStatus.PLAYING) break
                actions += LeaderboardMoveAction.SKIP
                assertTrue(actions.size <= maxActions, "seed $seed never ends in a loss")
            }
            if (state.status != GameStatus.GAME_OVER) continue
            return submission(
                gameType = gameType,
                boardConfiguration = boardConfiguration,
                seed = seed,
                actions = actions,
                score = state.stats.score
            )
        }
        throw AssertionError("no seed produced a run ending in a loss for $boardConfiguration")
    }

    private fun submission(
        gameType: GameType,
        boardConfiguration: String,
        seed: Long,
        actions: List<LeaderboardMoveAction>,
        score: Int
    ): LeaderboardSubmissionRequest {
        val moves = actions.size
        return LeaderboardSubmissionRequest(
            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
            submissionId = "sub_test_0001",
            sessionToken = "gls_test",
            playerToken = "glg_test",
            gameType = gameType,
            boardConfiguration = boardConfiguration,
            rulesVersion = 1,
            contentVersion = 1,
            rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
            reportedScore = score,
            reportedMoves = moves,
            levels = listOf(LeaderboardLevelMoveLog(1, seed, actions))
        )
    }

    @Test
    fun replay_acceptsEngineGeneratedSquareGrowingRun() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val outcome = replayer.replayAndVerify(request)
        val accepted = assertIs<LeaderboardRunReplayer.ReplayOutcome.Accepted>(outcome)
        assertEquals(request.reportedScore, accepted.score)
        assertEquals(request.reportedMoves, accepted.moves)
        assertEquals("SQUARE_GROWING|square_growing|1", request.rankKey().wireRankKey())
    }

    @Test
    fun replay_acceptsEngineGeneratedRound12x11Run() {
        val request = engineRunEndingInLoss(GameType.ROUND_FIXED, "round_12x11")
        val accepted = assertIs<LeaderboardRunReplayer.ReplayOutcome.Accepted>(replayer.replayAndVerify(request))
        assertEquals(request.reportedScore, accepted.score)
        assertEquals("ROUND_FIXED|round_12x11|1", request.rankKey().wireRankKey())
    }

    @Test
    fun replay_acceptsEngineGeneratedRound10x9Run() {
        val request = engineRunEndingInLoss(GameType.ROUND_FIXED, "round_10x9")
        val accepted = assertIs<LeaderboardRunReplayer.ReplayOutcome.Accepted>(replayer.replayAndVerify(request))
        assertEquals(request.reportedScore, accepted.score)
        assertEquals("ROUND_FIXED|round_10x9|1", request.rankKey().wireRankKey())
    }

    @Test
    fun replay_isDeterministicAcrossRepeatedRuns() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val first = replayer.replayAndVerify(request)
        val second = replayer.replayAndVerify(request)
        assertEquals(first, second)
    }

    @Test
    fun replay_refusesScoreMismatch() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val tampered = request.copy(reportedScore = request.reportedScore + 1)
        val refused = assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(replayer.replayAndVerify(tampered))
        assertEquals(LeaderboardRefusalCode.SCORE_MISMATCH, refused.code)
    }

    @Test
    fun replay_refusesMoveAfterTerminalState() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val extended = request.copy(
            levels = request.levels.map { level ->
                level.copy(actions = level.actions + LeaderboardMoveAction.SKIP)
            }
        )
        val refused = assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(replayer.replay(extended.gameType, extended.boardConfiguration, extended.levels))
        assertEquals(LeaderboardRefusalCode.ILLEGAL_MOVE, refused.code)
    }

    @Test
    fun replay_refusesRunNotEndedInLoss() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val truncated = request.copy(
            levels = request.levels.map { level ->
                level.copy(actions = level.actions.dropLast(1))
            }
        )
        val refused = assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(
            replayer.replay(truncated.gameType, truncated.boardConfiguration, truncated.levels)
        )
        assertEquals(LeaderboardRefusalCode.RUN_NOT_ENDED_IN_LOSS, refused.code)
    }

    @Test
    fun replay_refusesNonSequentialLevelNumbers() {
        val request = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val broken = request.levels + LeaderboardLevelMoveLog(3, 303L, listOf(LeaderboardMoveAction.SKIP))
        assertEquals(
            LeaderboardRefusalCode.ILLEGAL_MOVE,
            LeaderboardRunMoveLog.validateShape(GameType.SQUARE_GROWING, "square_growing", broken)
        )
        val outcome = replayer.replay(GameType.SQUARE_GROWING, "square_growing", broken)
        assertEquals(LeaderboardRefusalCode.ILLEGAL_MOVE, assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(outcome).code)
    }

    @Test
    fun replay_refusesEmptyLevelList() {
        val outcome = replayer.replay(GameType.SQUARE_GROWING, "square_growing", emptyList())
        assertEquals(LeaderboardRefusalCode.ILLEGAL_MOVE, assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(outcome).code)
    }

    @Test
    fun replay_refusesUnrankedBoardConfiguration() {
        val outcome = replayer.replay(GameType.SQUARE_GROWING, "square_custom_11x11", listOf(LeaderboardLevelMoveLog(1, 101L, listOf(LeaderboardMoveAction.SKIP))))
        assertEquals(LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION, assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(outcome).code)
    }

    @Test
    fun replay_refusesPayloadBounds() {
        val manyLevels = (1..257).map { levelNumber ->
            LeaderboardLevelMoveLog(levelNumber, levelNumber.toLong(), listOf(LeaderboardMoveAction.SKIP))
        }
        val outcome = replayer.replay(GameType.SQUARE_GROWING, "square_growing", manyLevels)
        assertEquals(LeaderboardRefusalCode.PAYLOAD_TOO_LARGE, assertIs<LeaderboardRunReplayer.ReplayOutcome.Refused>(outcome).code)
    }

    // ------------------------------------------------------------------ recorder

    @Test
    fun recorder_buildsTheSequentialMoveLog() {
        val recorder = LeaderboardMoveLogRecorder(GameType.ROUND_FIXED, "round_12x11")
        recorder.startLevel(1, 111L)
        recorder.record(LeaderboardMoveAction.UP)
        recorder.record(LeaderboardMoveAction.SKIP)
        recorder.startLevel(2, 222L)
        recorder.record(LeaderboardMoveAction.LEFT)
        val log = recorder.build()
        assertEquals(2, log.levels.size)
        assertEquals(1, log.levels[0].levelNumber)
        assertEquals(2, log.levels[1].levelNumber)
        assertEquals(3, log.totalActions())
        assertNull(LeaderboardRunMoveLog.validateShape(log.gameType, log.boardConfiguration, log.levels))
    }

    // ------------------------------------------------------------------ ordering (vector 04)

    @Test
    fun ordering_scoreDescThenMovesAscThenAcceptanceThenEntryId() {
        fun entry(id: String, score: Int, moves: Int, at: Long) =
            LeaderboardEntryDto(id, score, moves, at, "SQUARE_GROWING|square_growing|1", "AmberPine")
        val entries = listOf(
            entry("gle_000004", 4830, 214, 1796385603000),
            entry("gle_000001", 4830, 214, 1796385600000),
            entry("gle_000002", 5000, 214, 1796385601000),
            entry("gle_000003", 4830, 200, 1796385602000)
        )
        val ordered = LeaderboardRankComparator.order(entries)
        assertEquals(
            listOf("gle_000002", "gle_000003", "gle_000001", "gle_000004"),
            ordered.map { it.entryId }
        )
    }

    // ------------------------------------------------------------------ codec (vectors 01, 05, 09)

    @Test
    fun codec_decodesVectorSubmissionShape() {
        val body = """
            {
              "schemaVersion": 1,
              "submissionId": "sub_sq_0001",
              "sessionToken": "gls_5d81e0a2",
              "playerToken": "glg_7f31c9e4",
              "gameType": "SQUARE_GROWING",
              "boardConfiguration": "square_growing",
              "rulesVersion": 1,
              "contentVersion": 1,
              "rulesContentHash": "f06e6819d711de3310e9c0f851dd5178ee35d2796b1c91b837057eb244615d35",
              "reportedScore": 4830,
              "reportedMoves": 214,
              "futureNote": "ignored",
              "levels": [
                {"levelNumber": 1, "seed": 101, "actions": ["UP", "LEFT", "SKIP", "RIGHT", "DOWN"]},
                {"levelNumber": 2, "seed": 202, "actions": ["LEFT", "UP", "UP", "SKIP", "DOWN"]},
                {"levelNumber": 3, "seed": 303, "actions": ["RIGHT", "DOWN", "SKIP", "LEFT", "UP"]}
              ]
            }
        """.trimIndent()
        val decoded = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>>(
            LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(body))
        )
        val request = decoded.value
        assertEquals("sub_sq_0001", request.submissionId)
        assertEquals(GameType.SQUARE_GROWING, request.gameType)
        assertEquals(3, request.levels.size)
        assertEquals(15, request.totalActions())
        assertEquals(listOf(LeaderboardMoveAction.UP, LeaderboardMoveAction.LEFT, LeaderboardMoveAction.SKIP, LeaderboardMoveAction.RIGHT, LeaderboardMoveAction.DOWN), request.levels[0].actions)
    }

    @Test
    fun codec_submissionRequestRoundTrips() {
        val request = engineRunEndingInLoss(GameType.ROUND_FIXED, "round_10x9")
        val encoded = LeaderboardWireCodec.encodeSubmissionRequest(request)
        val decoded = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>>(
            LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(encoded))
        )
        assertEquals(request, decoded.value)
    }

    @Test
    fun codec_refusesHigherCarrier() {
        val body = """{"schemaVersion": 2, "submissionId": "sub_sq_0010"}"""
        val refused = assertIs<LeaderboardWireCodec.DecodeOutcome.Refused>(
            LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(body))
        )
        assertEquals(LeaderboardRefusalCode.SCHEMA_UNSUPPORTED, refused.envelope.code)
    }

    @Test
    fun codec_refusesMissingCarrier() {
        val body = """{"submissionId": "sub_sq_0011"}"""
        val refused = assertIs<LeaderboardWireCodec.DecodeOutcome.Refused>(
            LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(body))
        )
        assertEquals(LeaderboardRefusalCode.SCHEMA_UNSUPPORTED, refused.envelope.code)
    }

    @Test
    fun codec_decodesGuestSessionAndBoardResponses() {
        val guest = LeaderboardWireCodec.decodeGuestResponse(
            LbJsonParser.parse("""{"schemaVersion": 1, "guestToken": "glg_7f31c9e4", "pseudonym": "AmberPine"}""")
        )
        assertEquals("AmberPine", assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardGuestResponse>>(guest).value.pseudonym)

        val session = LeaderboardWireCodec.decodeSessionResponse(
            LbJsonParser.parse("""{"schemaVersion": 1, "sessionToken": "gls_5d81e0a2", "ttlHours": 24, "singleUse": true, "expiresAtEpochMs": 1796472000000}""")
        )
        val sessionValue = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSessionResponse>>(session).value
        assertEquals(24, sessionValue.ttlHours)
        assertTrue(sessionValue.singleUse)

        val board = LeaderboardWireCodec.decodeBoardResponse(
            LbJsonParser.parse(
                """
                {
                  "schemaVersion": 1,
                  "rankKey": "SQUARE_GROWING|square_growing|1",
                  "seasonId": "season-2026-12-04",
                  "entries": [
                    {"entryId": "gle_000001", "score": 4830, "moves": 214, "acceptedAtEpochMs": 1796385600000, "rankKey": "SQUARE_GROWING|square_growing|1", "pseudonym": "AmberPine"}
                  ]
                }
                """.trimIndent()
            )
        )
        assertEquals(1, assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardBoardResponse>>(board).value.entries.size)
    }

    @Test
    fun codec_decodesRefusedSubmissionResponseWithUpdateHint() {
        val body = """
            {
              "schemaVersion": 1,
              "accepted": false,
              "errorEnvelope": {
                "schemaVersion": 1,
                "code": "inactive_rules_version",
                "detail": "the submitted rules version is inactive for this game type",
                "activeRulesVersions": ["1", "2"],
                "updateHint": "update the client to an active rules version"
              }
            }
        """.trimIndent()
        val decoded = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionResponse>>(
            LeaderboardWireCodec.decodeSubmissionResponse(LbJsonParser.parse(body))
        )
        val envelope = assertNotNull(decoded.value.errorEnvelope)
        assertEquals(LeaderboardRefusalCode.INACTIVE_RULES_VERSION, envelope.code)
        assertEquals(listOf(1, 2), envelope.activeRulesVersions)
        assertEquals("update the client to an active rules version", envelope.updateHint)
    }

    @Test
    fun codec_errorEnvelopeRoundTripsAllTenRefusalCodes() {
        for (code in LeaderboardRefusalCode.entries) {
            val envelope = LeaderboardErrorEnvelope(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                code = code,
                detail = "detail of ${code.wireName}"
            )
            val encoded = LbJsonWriter.write(LeaderboardWireCodec.encodeErrorEnvelope(envelope))
            val decoded = assertNotNull(LeaderboardWireCodec.decodeErrorEnvelope(LbJsonParser.parse(encoded)))
            assertEquals(code, decoded.code)
            assertEquals(envelope.detail, decoded.detail)
        }
        assertEquals(10, LeaderboardRefusalCode.entries.size)
    }

    @Test
    fun codec_encodesRefusedSubmissionResponse() {
        val response = LeaderboardSubmissionResponse(
            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
            accepted = false,
            errorEnvelope = LeaderboardErrorEnvelope(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                code = LeaderboardRefusalCode.SCORE_MISMATCH,
                detail = "reported score does not match the authoritative replay"
            )
        )
        val encoded = LeaderboardWireCodec.encodeSubmissionResponse(response)
        val decoded = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionResponse>>(
            LeaderboardWireCodec.decodeSubmissionResponse(LbJsonParser.parse(encoded))
        )
        assertEquals(LeaderboardRefusalCode.SCORE_MISMATCH, assertNotNull(decoded.value.errorEnvelope).code)
    }

    @Test
    fun codec_encodesAcceptedSubmissionResponseWithIdempotencyFlag() {
        val entry = LeaderboardEntryDto(
            entryId = "gle_000001",
            score = 4830,
            moves = 214,
            acceptedAtEpochMs = 1796385600000,
            rankKey = "SQUARE_GROWING|square_growing|1",
            pseudonym = "AmberPine"
        )
        val first = LeaderboardWireCodec.encodeSubmissionResponse(
            LeaderboardSubmissionResponse(1, accepted = true, entry = entry, created = true)
        )
        val retry = LeaderboardWireCodec.encodeSubmissionResponse(
            LeaderboardSubmissionResponse(1, accepted = true, entry = entry, created = false)
        )
        assertTrue(first.contains(""""created":true"""))
        assertTrue(retry.contains(""""created":false"""))
    }

    @Test
    fun codec_jsonParserRejectsMalformedBodies() {
        val badBodies = listOf("{", """{"a":}""", """[1,]""", "not json")
        for (bad in badBodies) {
            var threw = false
            try {
                LbJsonParser.parse(bad)
            } catch (expected: LbJsonParser.LbJsonParseException) {
                threw = true
            }
            assertTrue(threw, "expected a parse failure for: $bad")
        }
    }
}
