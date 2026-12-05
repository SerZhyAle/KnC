package com.sza.knc.android.ui.game

import com.sza.knc.android.BuildConfig
import com.sza.knc.android.data.GameSnapshotLoadResult
import com.sza.knc.android.data.GameStateRepository
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LbJsonParser
import com.sza.knc.core.leaderboard.LbJsonWriter
import com.sza.knc.core.leaderboard.LeaderboardBoardResponse
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardDeleteGuestResponse
import com.sza.knc.core.leaderboard.LeaderboardEntryDto
import com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope
import com.sza.knc.core.leaderboard.LeaderboardGuestResponse
import com.sza.knc.core.leaderboard.LeaderboardHttpRequest
import com.sza.knc.core.leaderboard.LeaderboardHttpResult
import com.sza.knc.core.leaderboard.LeaderboardHttpTransport
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardRefusalCode
import com.sza.knc.core.leaderboard.LeaderboardSessionResponse
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import com.sza.knc.core.leaderboard.MemoryLeaderboardGuestStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidLeaderboardIntegrationTest {

    private val testDispatcher = StandardTestDispatcher()
    private val buildStamp = BuildStamp(
        appVersion = "2.61.2041.000",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    private class FakeRepository : GameStateRepository {
        var snapshot: GameStateSnapshot? = null
        override suspend fun loadSnapshot(): GameSnapshotLoadResult =
            snapshot?.let { GameSnapshotLoadResult.Valid(it) } ?: GameSnapshotLoadResult.Missing
        override suspend fun saveSnapshot(snapshot: GameStateSnapshot) { this.snapshot = snapshot }
        override suspend fun clearSnapshot() { snapshot = null }
        override suspend fun loadMode(): GameMode = GameMode.CLASSIC
        override suspend fun saveMode(mode: GameMode) = Unit
        override suspend fun loadPreferredGameType(): GameType = GameType.SQUARE_GROWING
        override suspend fun savePreferredGameType(gameType: GameType) = Unit
    }

    private class FakeTransport(
        var handler: (LeaderboardHttpRequest) -> LeaderboardHttpResult
    ) : LeaderboardHttpTransport {
        val requests = mutableListOf<LeaderboardHttpRequest>()
        override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
            requests += request
            onResult(handler(request))
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun buildFlagDefaultsToFalseAndDisabledMakesZeroCalls() = runTest(testDispatcher) {
        assertFalse(BuildConfig.LEADERBOARD_ENABLED)
        val transport = FakeTransport { error("transport must not be called") }
        val vm = GameViewModel(
            repository = FakeRepository(),
            boardGenerator = GameBoardGenerator(),
            rulesEngine = GameRulesEngine(),
            seedSource = GameSeedSource { 101L },
            buildStamp = buildStamp,
            persistenceScope = TestScope(testDispatcher),
            leaderboardClient = LeaderboardClient(
                config = LeaderboardClientConfig(enabled = false, baseUrl = "https://lb.example", edition = "android"),
                guestStorage = MemoryLeaderboardGuestStorage(),
                transport = transport,
                idGenerator = { "sub-1" },
            ),
        )
        advanceUntilIdle()
        assertFalse(vm.isLeaderboardEnabled)
        vm.refreshRankings()
        vm.skipTurn()
        advanceUntilIdle()
        assertEquals(LeaderboardPanelLoadStatus.DISABLED, vm.leaderboardState.value.status)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun enabledFlowSubmitsLossHandlesUnavailableInactiveHintAndDelete() = runTest(testDispatcher) {
        val storage = MemoryLeaderboardGuestStorage()
        var mode = "ok"
        val transport = FakeTransport { req ->
            when {
                mode == "unavailable" -> LeaderboardHttpResult.Unavailable("offline")
                mode == "inactive" && req.pathWithQuery == "/v1/boards?gameType=SQUARE_GROWING&boardConfiguration=square_growing&rulesVersion=1&offset=0" ->
                    LeaderboardHttpResult.Response(
                        400,
                        LbJsonWriter.write(
                            LeaderboardWireCodec.encodeErrorEnvelope(
                                LeaderboardErrorEnvelope(
                                    schemaVersion = 1,
                                    code = LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                                    activeRulesVersions = listOf(2),
                                    updateHint = "Please update Android KnC",
                                )
                            )
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/sessions" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSessionResponse(
                            LeaderboardSessionResponse(1, "sess-a1", 24, true, 999999L)
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/guests" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestResponse(
                            LeaderboardGuestResponse(1, "guest-a1", "CalmOtter")
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/submissions" -> {
                    val decoded = LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(req.body!!))
                    val sub = (decoded as LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>).value
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSubmissionResponse(
                            LeaderboardSubmissionResponse(
                                schemaVersion = 1,
                                accepted = true,
                                entry = LeaderboardEntryDto(
                                    entryId = "gle_1",
                                    score = sub.reportedScore,
                                    moves = sub.reportedMoves,
                                    acceptedAtEpochMs = 5000L,
                                    rankKey = sub.rankKey().wireRankKey(),
                                    pseudonym = "CalmOtter",
                                ),
                                created = true,
                            )
                        )
                    )
                }
                req.method == "GET" && req.pathWithQuery.startsWith("/v1/boards?") ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeBoardResponse(
                            LeaderboardBoardResponse(
                                schemaVersion = 1,
                                rankKey = "SQUARE_GROWING|square_growing|1",
                                seasonId = "2026-Q4",
                                entries = emptyList(),
                            )
                        )
                    )
                req.method == "DELETE" && req.pathWithQuery == "/v1/guests/me" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestDeletionResponse(
                            LeaderboardDeleteGuestResponse(1, deleted = true, entriesRemoved = 1)
                        )
                    )
                else -> error("unexpected ${req.method} ${req.pathWithQuery}")
            }
        }
        val vm = GameViewModel(
            repository = FakeRepository(),
            boardGenerator = GameBoardGenerator(),
            rulesEngine = GameRulesEngine(),
            seedSource = GameSeedSource { 101L },
            buildStamp = buildStamp,
            persistenceScope = TestScope(testDispatcher),
            leaderboardClient = LeaderboardClient(
                config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "android"),
                guestStorage = storage,
                transport = transport,
                idGenerator = { "sub-a1" },
            ),
        )
        advanceUntilIdle()
        assertTrue(vm.isLeaderboardEnabled)

        var guard = 0
        while ((vm.state.value as GameUiState.Ready).levelState.status == GameStatus.PLAYING && guard < 200) {
            vm.skipTurn()
            advanceUntilIdle()
            guard++
        }
        assertEquals(GameStatus.GAME_OVER, (vm.state.value as GameUiState.Ready).levelState.status)
        assertTrue(vm.leaderboardState.value.lastSubmission is LeaderboardSubmissionFeedback.Accepted)
        assertEquals("CalmOtter", vm.leaderboardState.value.guestPseudonym)

        mode = "unavailable"
        vm.refreshRankings()
        assertEquals(LeaderboardPanelLoadStatus.UNAVAILABLE, vm.leaderboardState.value.status)
        vm.startNewGame(GameType.SQUARE_GROWING)
        advanceUntilIdle()
        assertEquals(GameStatus.PLAYING, (vm.state.value as GameUiState.Ready).levelState.status)

        mode = "inactive"
        vm.refreshRankings()
        assertEquals(LeaderboardPanelLoadStatus.UPDATE_REQUIRED, vm.leaderboardState.value.status)
        assertEquals("Please update Android KnC", vm.leaderboardState.value.updateHint)

        mode = "ok"
        vm.deleteLeaderboardData()
        assertNull(storage.loadGuest())
        assertEquals(1, vm.leaderboardState.value.deletionRemovedCount)
    }
}
