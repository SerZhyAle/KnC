package com.sza.knc.server

import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LeaderboardLevelMoveLog
import com.sza.knc.core.leaderboard.LeaderboardMoveAction
import com.sza.knc.core.leaderboard.LeaderboardRefusalCode
import com.sza.knc.core.leaderboard.LeaderboardSessionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardWire
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LeaderboardServiceTest {

    private var nowMs = 1_796_385_600_000L
    private val timeSource = TimeSource { nowMs }
    private val tokenIssuer = object : TokenIssuer {
        private var counter = 0
        override fun guestToken(): String = TokenIssuer.GUEST_PREFIX + "t%04d".format(++counter)
        override fun sessionToken(): String = TokenIssuer.SESSION_PREFIX + "t%04d".format(++counter)
    }
    private val generator = GameBoardGenerator()
    private val engine = GameRulesEngine()

    private lateinit var adminStore: ServerAdminStore
    private lateinit var guestStore: GuestIdentityStore
    private lateinit var repository: LeaderboardRepository
    private lateinit var service: LeaderboardService

    @BeforeTest
    fun setUp() {
        adminStore = ServerAdminStore()
        guestStore = GuestIdentityStore(tokenIssuer, timeSource, backupExpiryDays = 30)
        repository = LeaderboardRepository(ServerConfig.DEFAULT, timeSource, adminStore)
        service = LeaderboardService(
            config = ServerConfig.DEFAULT,
            timeSource = timeSource,
            tokenIssuer = tokenIssuer,
            adminStore = adminStore,
            guestStore = guestStore,
            repository = repository,
            logger = RedactedServerLogger.NOOP
        )
    }

    // ---------------------------------------------------------------- helpers

    private fun engineRunEndingInLoss(gameType: GameType, boardConfiguration: String): LeaderboardSubmissionRequest {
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
                state = engine.applySkipTurn(state).state
                if (state.status != GameStatus.PLAYING) break
                actions += LeaderboardMoveAction.SKIP
                assertTrue(actions.size <= 2000, "seed $seed never ends in a loss")
            }
            if (state.status != GameStatus.GAME_OVER) continue
            return submission(gameType, boardConfiguration, seed, actions, state.stats.score, "sub_" + seed)
        }
        throw AssertionError("no seed produced a run ending in a loss for $boardConfiguration")
    }

    private fun submission(
        gameType: GameType,
        boardConfiguration: String,
        seed: Long,
        actions: List<LeaderboardMoveAction>,
        score: Int,
        submissionId: String
    ): LeaderboardSubmissionRequest = LeaderboardSubmissionRequest(
        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
        submissionId = submissionId,
        sessionToken = "gls_unused",
        playerToken = "glg_unused",
        gameType = gameType,
        boardConfiguration = boardConfiguration,
        rulesVersion = 1,
        contentVersion = 1,
        rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
        reportedScore = score,
        reportedMoves = actions.size,
        levels = listOf(LeaderboardLevelMoveLog(1, seed, actions))
    )

    private fun guestAndSession(gameType: GameType, boardConfiguration: String): Pair<String, String> {
        val guest = service.createGuest()
        val session = assertIs<LeaderboardService.Outcome.Ok<*>>(
            service.openSession(
                LeaderboardSessionRequest(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    gameType = gameType,
                    boardConfiguration = boardConfiguration,
                    rulesVersion = 1,
                    contentVersion = 1,
                    rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
                )
            )
        ).value as com.sza.knc.core.leaderboard.LeaderboardSessionResponse
        return guest.guestToken to session.sessionToken
    }

    private fun refusalOf(outcome: LeaderboardService.Outcome<*>): LeaderboardRefusalCode =
        assertIs<LeaderboardService.Outcome.Refused>(outcome).envelope.code

    // ---------------------------------------------------------------- AC-RANK-KEY

    @Test
    fun equivalentRunsFromDistinctGuestsEnterTheSameBoard() {
        val (firstGuest, firstSession) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val (secondGuest, secondSession) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val first = service.submit(run.copy(playerToken = firstGuest, sessionToken = firstSession))
        val second = service.submit(run.copy(playerToken = secondGuest, sessionToken = secondSession))
        assertTrue(first is LeaderboardService.Outcome.Ok)
        assertTrue(second is LeaderboardService.Outcome.Ok)
        val board = service.boardPage(GameType.SQUARE_GROWING, "square_growing", 1)
        assertEquals(2, board.entries.size)
        assertTrue(board.entries.all { it.rankKey == "SQUARE_GROWING|square_growing|1" })
    }

    @Test
    fun distinctKeysKeepSeparateBoards() {
        val (guestA, sessionA) = guestAndSession(GameType.ROUND_FIXED, "round_12x11")
        val (guestB, sessionB) = guestAndSession(GameType.ROUND_FIXED, "round_10x9")
        val run = engineRunEndingInLoss(GameType.ROUND_FIXED, "round_12x11")
        val compactRun = engineRunEndingInLoss(GameType.ROUND_FIXED, "round_10x9")
        assertTrue(service.submit(run.copy(playerToken = guestA, sessionToken = sessionA)) is LeaderboardService.Outcome.Ok)
        assertTrue(
            service.submit(compactRun.copy(playerToken = guestB, sessionToken = sessionB)) is LeaderboardService.Outcome.Ok
        )
        assertEquals(1, service.boardPage(GameType.ROUND_FIXED, "round_12x11", 1).entries.size)
        assertEquals(1, service.boardPage(GameType.ROUND_FIXED, "round_10x9", 1).entries.size)
    }

    // ---------------------------------------------------------------- AC-SERVER-REPLAY

    @Test
    fun acceptedSubmissionStoresTheAuthoritativeScore() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val outcome = service.submit(run.copy(playerToken = guest, sessionToken = session))
        val accepted = assertIs<LeaderboardService.Outcome.Ok<com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse>>(outcome)
        assertEquals(run.reportedScore, accepted.value.entry!!.score)
        assertEquals(run.reportedMoves, accepted.value.entry!!.moves)
        assertTrue(accepted.value.created)
    }

    @Test
    fun scoreMismatchIsRefusedAndCreatesNoEntry() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val tampered = run.copy(reportedScore = run.reportedScore + 7)
        assertEquals(
            LeaderboardRefusalCode.SCORE_MISMATCH,
            refusalOf(service.submit(tampered.copy(playerToken = guest, sessionToken = session)))
        )
        assertEquals(0, repository.entryCount())
    }

    @Test
    fun unapprovedRulesHashAndIllegalLogsAreRefused() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val badHash = run.copy(
            rulesContentHash = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef"
        )
        assertEquals(
            LeaderboardRefusalCode.UNAPPROVED_RULES_HASH,
            refusalOf(service.submit(badHash.copy(playerToken = guest, sessionToken = session)))
        )
        val postTerminal = run.copy(
            levels = run.levels.map { it.copy(actions = it.actions + LeaderboardMoveAction.SKIP) }
        )
        assertEquals(
            LeaderboardRefusalCode.ILLEGAL_MOVE,
            refusalOf(service.submit(postTerminal.copy(playerToken = guest, sessionToken = session)))
        )
        assertEquals(0, repository.entryCount())
    }

    @Test
    fun unrankedBoardConfigurationIsRefused() {
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        assertEquals(
            LeaderboardRefusalCode.INVALID_BOARD_CONFIGURATION,
            refusalOf(service.submit(run.copy(boardConfiguration = "square_custom_11x11")))
        )
    }

    @Test
    fun payloadBoundsAreRefused() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val oversized = run.copy(
            submissionId = "sub_big",
            levels = run.levels + (2..257).map { level ->
                LeaderboardLevelMoveLog(level, level.toLong(), listOf(LeaderboardMoveAction.SKIP))
            }
        )
        assertEquals(
            LeaderboardRefusalCode.PAYLOAD_TOO_LARGE,
            refusalOf(service.submit(oversized.copy(playerToken = guest, sessionToken = session)))
        )
    }

    // ---------------------------------------------------------------- AC-ACTIVE-RULES

    @Test
    fun inactiveVersionIsRefusedWithActiveListAndHintThenRollbackAcceptsAgain() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val first = service.submit(run.copy(playerToken = guest, sessionToken = session))
        assertTrue(first is LeaderboardService.Outcome.Ok)

        // The session is opened while version 1 is active; the operator publishes version 2
        // before the second run is submitted.
        val (guestTwo, sessionTwo) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        adminStore.setActiveRulesVersions(GameType.SQUARE_GROWING, setOf(2))
        val refusedOutcome = service.submit(
            run.copy(playerToken = guestTwo, sessionToken = sessionTwo, submissionId = "sub_after_publish")
        )
        val refusedEnvelope = assertIs<LeaderboardService.Outcome.Refused>(refusedOutcome).envelope
        assertEquals(LeaderboardRefusalCode.INACTIVE_RULES_VERSION, refusedEnvelope.code)
        assertEquals(listOf(2), refusedEnvelope.activeRulesVersions)
        assertEquals(LeaderboardService.UPDATE_HINT, refusedEnvelope.updateHint)

        // Rollback re-activates version 1; the recorded entry keeps its original rank key.
        adminStore.setActiveRulesVersions(GameType.SQUARE_GROWING, setOf(1))
        val (guestThree, sessionThree) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val afterRollback = service.submit(
            run.copy(playerToken = guestThree, sessionToken = sessionThree, submissionId = "sub_after_rollback")
        )
        assertTrue(afterRollback is LeaderboardService.Outcome.Ok)
        val board = service.boardPage(GameType.SQUARE_GROWING, "square_growing", 1)
        assertEquals(2, board.entries.size)
        assertTrue(board.entries.all { it.rankKey == "SQUARE_GROWING|square_growing|1" })
    }

    @Test
    fun activeSetIsPerGameType() {
        adminStore.setActiveRulesVersions(GameType.SQUARE_GROWING, setOf(2))
        assertEquals(setOf(2), adminStore.activeRulesVersions(GameType.SQUARE_GROWING))
        assertEquals(setOf(1), adminStore.activeRulesVersions(GameType.ROUND_FIXED))
        assertTrue(adminStore.isActive(GameType.ROUND_FIXED, 1))
        assertFalse(adminStore.isActive(GameType.SQUARE_GROWING, 1))
    }

    // ---------------------------------------------------------------- AC-RANK-POLICY

    @Test
    fun retryOfAcceptedSubmissionIdReturnsExistingEntryWithoutDuplicate() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val first = assertIs<LeaderboardService.Outcome.Ok<com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse>>(
            service.submit(run.copy(playerToken = guest, sessionToken = session))
        )
        assertTrue(first.value.created)
        val retry = assertIs<LeaderboardService.Outcome.Ok<com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse>>(
            service.submit(run.copy(playerToken = guest, sessionToken = session))
        )
        assertFalse(retry.value.created)
        assertEquals(first.value.entry!!.entryId, retry.value.entry!!.entryId)
        assertEquals(1, repository.entryCount())
    }

    @Test
    fun refusedSubmissionIdIsRecheckedAndNeverYieldsAnUnseenEntry() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        val tampered = run.copy(reportedScore = run.reportedScore + 1)
        assertEquals(
            LeaderboardRefusalCode.SCORE_MISMATCH,
            refusalOf(service.submit(tampered.copy(playerToken = guest, sessionToken = session)))
        )
        assertEquals(
            LeaderboardRefusalCode.SCORE_MISMATCH,
            refusalOf(service.submit(tampered.copy(playerToken = guest, sessionToken = session)))
        )
        assertEquals(0, repository.entryCount())
    }

    @Test
    fun boardPageIsOrderedScoreDescMovesAscAcceptanceAscEntryIdAsc() {
        val guestHash = Sha256.hashOf("glg_order")
        val base = 1_796_385_600_000L
        // Stored in scrambled insertion order so only the comparator can produce the result:
        // gle_000001 = (4830, 214, at base + 3000), gle_000002 = (5000, 214, base + 1000),
        // gle_000003 = (4830, 214, base + 0), gle_000004 = (4830, 200, base + 2000).
        fun store(score: Int, moves: Int, atOffset: Long) {
            nowMs = base + atOffset
            repository.storeEntry(
                guestHash, "sub_$atOffset", score, moves,
                "SQUARE_GROWING|square_growing|1", "AmberPine"
            )
        }
        store(4830, 214, 3000)
        store(5000, 214, 1000)
        store(4830, 214, 0)
        store(4830, 200, 2000)
        nowMs = base
        val board = service.boardPage(GameType.SQUARE_GROWING, "square_growing", 1)
        assertEquals(
            listOf("gle_000002", "gle_000004", "gle_000003", "gle_000001"),
            board.entries.map { it.entryId }
        )
    }

    @Test
    fun guestDeletionRemovesEntriesAndExpiresBackupWithin30Days() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        assertTrue(service.submit(run.copy(playerToken = guest, sessionToken = session)) is LeaderboardService.Outcome.Ok)
        assertEquals(1, repository.entryCount())
        val outcome = service.deleteGuest(guest)
        assertEquals(1, assertIs<LeaderboardService.Outcome.Ok<Int>>(outcome).value)
        assertEquals(0, repository.entryCount())
        val backupExpiry = assertNotNull(guestStore.backupExpiryOf(guest))
        assertTrue(backupExpiry <= nowMs + 30L * 24L * 60L * 60L * 1000L)
        nowMs += 31L * 24L * 60L * 60L * 1000L
        assertEquals(1, guestStore.sweepExpiredBackups())
    }

    @Test
    fun entriesExpireAtSeasonEnd() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        assertTrue(service.submit(run.copy(playerToken = guest, sessionToken = session)) is LeaderboardService.Outcome.Ok)
        assertEquals(1, repository.entryCount())
        val season = adminStore.seasonOf(nowMs, ServerConfig.DEFAULT.seasonLengthDays)
        nowMs = season.endEpochMs + 1
        assertEquals(0, service.boardPage(GameType.SQUARE_GROWING, "square_growing", 1).entries.size)
        assertEquals(0, repository.entryCount())
    }

    @Test
    fun sessionIsSingleUseAndExpiresAfterTtl() {
        val (guest, session) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        assertTrue(service.submit(run.copy(playerToken = guest, sessionToken = session)) is LeaderboardService.Outcome.Ok)
        // A different submissionId under the consumed single-use session is refused.
        assertEquals(
            LeaderboardRefusalCode.INVALID_SESSION,
            refusalOf(
                service.submit(run.copy(playerToken = guest, sessionToken = session, submissionId = "sub_second"))
            )
        )

        val (guestTwo, sessionTwo) = guestAndSession(GameType.SQUARE_GROWING, "square_growing")
        nowMs += 25L * 60L * 60L * 1000L
        assertEquals(
            LeaderboardRefusalCode.INVALID_SESSION,
            refusalOf(
                service.submit(
                    run.copy(playerToken = guestTwo, sessionToken = sessionTwo, submissionId = "sub_late")
                )
            )
        )
    }

    @Test
    fun submissionWithUnknownGuestOrSessionIsRefused() {
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        assertEquals(
            LeaderboardRefusalCode.INVALID_SESSION,
            refusalOf(service.submit(run.copy(playerToken = "glg_unknown")))
        )
        val guest = service.createGuest()
        assertEquals(
            LeaderboardRefusalCode.INVALID_SESSION,
            refusalOf(service.submit(run.copy(playerToken = guest.guestToken)))
        )
    }

    @Test
    fun rateLimitRefusesAboveTheWindowQuota() {
        adminStore = ServerAdminStore()
        guestStore = GuestIdentityStore(tokenIssuer, timeSource, backupExpiryDays = 30)
        val config = ServerConfig.DEFAULT.copy(maxSubmissionsPerToken = 2)
        repository = LeaderboardRepository(config, timeSource, adminStore)
        service = LeaderboardService(config, timeSource, tokenIssuer, adminStore, guestStore, repository)
        val guest = service.createGuest()
        val session = assertIs<LeaderboardService.Outcome.Ok<*>>(
            service.openSession(
                LeaderboardSessionRequest(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    gameType = GameType.SQUARE_GROWING,
                    boardConfiguration = "square_growing",
                    rulesVersion = 1,
                    contentVersion = 1,
                    rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
                )
            )
        ).value as com.sza.knc.core.leaderboard.LeaderboardSessionResponse
        val run = engineRunEndingInLoss(GameType.SQUARE_GROWING, "square_growing")
        // Two live submissions exhaust the quota; each needs its own single-use session.
        repeat(2) { index ->
            val ownSession = assertIs<LeaderboardService.Outcome.Ok<*>>(
                service.openSession(
                    LeaderboardSessionRequest(
                        schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                        gameType = GameType.SQUARE_GROWING,
                        boardConfiguration = "square_growing",
                        rulesVersion = 1,
                        contentVersion = 1,
                        rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
                    )
                )
            ).value as com.sza.knc.core.leaderboard.LeaderboardSessionResponse
            assertTrue(
                service.submit(
                    run.copy(
                        playerToken = guest.guestToken,
                        sessionToken = ownSession.sessionToken,
                        submissionId = "sub_rl_$index"
                    )
                ) is LeaderboardService.Outcome.Ok
            )
        }
        assertEquals(
            LeaderboardRefusalCode.RATE_LIMITED,
            refusalOf(
                service.submit(
                    run.copy(playerToken = guest.guestToken, sessionToken = session.sessionToken, submissionId = "sub_rl_3")
                )
            )
        )
        nowMs += 61L * 1000L
        val freshSession = assertIs<LeaderboardService.Outcome.Ok<*>>(
            service.openSession(
                LeaderboardSessionRequest(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    gameType = GameType.SQUARE_GROWING,
                    boardConfiguration = "square_growing",
                    rulesVersion = 1,
                    contentVersion = 1,
                    rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
                )
            )
        ).value as com.sza.knc.core.leaderboard.LeaderboardSessionResponse
        assertTrue(
            service.submit(
                run.copy(
                    playerToken = guest.guestToken,
                    sessionToken = freshSession.sessionToken,
                    submissionId = "sub_rl_4"
                )
            ) is LeaderboardService.Outcome.Ok
        )
    }

    // ---------------------------------------------------------------- operational defaults

    @Test
    fun publicListenerIsOffByDefaultAndRequiresExplicitOperatorOptIn() {
        assertFalse(ServerConfig.DEFAULT.publicListenerEnabled)
        val server = LeaderboardHttpServer(ServerConfig.DEFAULT, service, RedactedServerLogger.NOOP)
        assertFailsWith<IllegalArgumentException> { server.start() }
        val optIn = ServerConfig.operatorOptIn(host = "127.0.0.1", port = 0)
        assertTrue(optIn.publicListenerEnabled)
        val enabled = LeaderboardHttpServer(optIn, service, RedactedServerLogger.NOOP)
        enabled.start()
        assertTrue(enabled.isRunning())
        enabled.stop()
        assertFalse(enabled.isRunning())
    }

    @Test
    fun logsCarryOnlyHashedPrefixesNeverRawTokens() {
        val seen = mutableListOf<Pair<String, String?>>()
        val recordingLogger = object : RedactedServerLogger {
            override fun logEvent(event: String, tokenPrefix: String?) {
                seen += event to tokenPrefix
            }
        }
        service = LeaderboardService(
            config = ServerConfig.DEFAULT,
            timeSource = timeSource,
            tokenIssuer = tokenIssuer,
            adminStore = adminStore,
            guestStore = guestStore,
            repository = repository,
            logger = recordingLogger
        )
        val guest = service.createGuest()
        val logged = assertNotNull(seen.firstOrNull { it.first == "guest-created" })
        assertFalse(logged.second!!.contains(guest.guestToken))
        assertEquals(8, logged.second!!.length)
    }
}
