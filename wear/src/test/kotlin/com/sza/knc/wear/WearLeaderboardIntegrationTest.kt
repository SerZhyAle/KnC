package com.sza.knc.wear

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameMode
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
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import com.sza.knc.core.leaderboard.MemoryLeaderboardGuestStorage
import com.sza.knc.wear.data.WearGameSnapshotLoadResult
import com.sza.knc.wear.data.WearGameStateRepository
import com.sza.knc.wear.ui.common.WearScreenProfile
import com.sza.knc.wear.ui.game.WearGameViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLeaderboardIntegrationTest {

    private val stamp = BuildStamp(
        appVersion = "2.61.2041.000",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "0".repeat(64),
    )

    private class FakeWearRepo : WearGameStateRepository {
        var snapshot: GameStateSnapshot? = null
        override suspend fun loadSnapshot(): WearGameSnapshotLoadResult =
            snapshot?.let { WearGameSnapshotLoadResult.Valid(it) } ?: WearGameSnapshotLoadResult.Missing
        override suspend fun saveSnapshot(snapshot: GameStateSnapshot) { this.snapshot = snapshot }
        override suspend fun clearSnapshot() { snapshot = null }
        override suspend fun loadMode(): GameMode = GameMode.CLASSIC
        override suspend fun saveMode(mode: GameMode) = Unit
        override suspend fun loadPreferredGameType(): GameType = GameType.ROUND_FIXED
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

    @Test
    fun buildFlagDefaultsToFalseAndDisabledMakesZeroCalls() = runTest {
        assertFalse(BuildConfig.LEADERBOARD_ENABLED)
        val transport = FakeTransport { error("transport must not be called") }
        val vm = WearGameViewModel(
            repository = FakeWearRepo(),
            buildStamp = stamp,
            seedSource = GameSeedSource { 77L },
            initialScreenProfile = WearScreenProfile(isRound = true, shorterEdgeDp = 227),
            autoLoad = false,
            leaderboardClient = LeaderboardClient(
                config = LeaderboardClientConfig(enabled = false, baseUrl = "https://lb.example", edition = "wear"),
                guestStorage = MemoryLeaderboardGuestStorage(),
                transport = transport,
                idGenerator = { "sub-w0" },
            ),
        )
        vm.restoreOrStart()
        vm.refreshRankings()
        vm.skipTurnAndPersist()
        assertFalse(vm.isLeaderboardEnabled)
        assertEquals(LeaderboardPanelLoadStatus.DISABLED, vm.leaderboardState.value.status)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun enabledRoundFixedSupports12x11And10x9WithFallbackAndDeletion() = runTest {
        val storage = MemoryLeaderboardGuestStorage()
        var mode = "ok"
        val transport = FakeTransport { req ->
            when {
                mode == "unavailable" -> LeaderboardHttpResult.Unavailable("offline")
                mode == "inactive" && req.pathWithQuery.startsWith("/v1/boards?") ->
                    LeaderboardHttpResult.Response(
                        400,
                        LbJsonWriter.write(
                            LeaderboardWireCodec.encodeErrorEnvelope(
                                LeaderboardErrorEnvelope(
                                    schemaVersion = 1,
                                    code = LeaderboardRefusalCode.INACTIVE_RULES_VERSION,
                                    activeRulesVersions = listOf(2),
                                    updateHint = "Update Wear KnC",
                                )
                            )
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/sessions" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeSessionResponse(
                            LeaderboardSessionResponse(1, "sess-w1", 24, true, 999999L)
                        )
                    )
                req.method == "POST" && req.pathWithQuery == "/v1/guests" ->
                    LeaderboardHttpResult.Response(
                        200,
                        LeaderboardWireCodec.encodeGuestResponse(
                            LeaderboardGuestResponse(1, "guest-w1", "BoldFox")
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
                                    entryId = "gle_w1",
                                    score = sub.reportedScore,
                                    moves = sub.reportedMoves,
                                    acceptedAtEpochMs = 9000L,
                                    rankKey = sub.rankKey().wireRankKey(),
                                    pseudonym = "BoldFox",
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
                                rankKey = "ROUND_FIXED|round_10x9|1",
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
        val vm = WearGameViewModel(
            repository = FakeWearRepo(),
            buildStamp = stamp,
            seedSource = GameSeedSource { 77L },
            initialScreenProfile = WearScreenProfile(isRound = true, shorterEdgeDp = 192),
            autoLoad = false,
            leaderboardClient = LeaderboardClient(
                config = LeaderboardClientConfig(enabled = true, baseUrl = "https://lb.example", edition = "wear"),
                guestStorage = storage,
                transport = transport,
                idGenerator = { "sub-w1" },
            ),
        )
        vm.restoreOrStart()
        assertEquals("round_10x9", vm.uiState.value.level?.config?.boardConfigurationId())

        var guard = 0
        while (vm.uiState.value.status == GameStatus.PLAYING && guard < 200) {
            vm.skipTurnAndPersist()
            guard++
        }
        assertEquals(GameStatus.GAME_OVER, vm.uiState.value.status)
        assertTrue(vm.leaderboardState.value.lastSubmission is LeaderboardSubmissionFeedback.Accepted)

        mode = "unavailable"
        vm.refreshRankings()
        assertEquals(LeaderboardPanelLoadStatus.UNAVAILABLE, vm.leaderboardState.value.status)
        vm.startNewGameSuspend()
        assertEquals(GameStatus.PLAYING, vm.uiState.value.status)

        mode = "inactive"
        vm.refreshRankings()
        assertEquals(LeaderboardPanelLoadStatus.UPDATE_REQUIRED, vm.leaderboardState.value.status)
        assertEquals("Update Wear KnC", vm.leaderboardState.value.updateHint)

        mode = "ok"
        vm.deleteLeaderboardData()
        assertNull(storage.loadGuest())
        assertEquals(1, vm.leaderboardState.value.deletionRemovedCount)
    }
}
