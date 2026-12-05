package com.sza.knc.server

import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LbJson
import com.sza.knc.core.leaderboard.LbJsonParser
import com.sza.knc.core.leaderboard.LbJsonWriter
import com.sza.knc.core.leaderboard.LeaderboardLevelMoveLog
import com.sza.knc.core.leaderboard.LeaderboardMoveAction
import com.sza.knc.core.leaderboard.LeaderboardRunReplayer
import com.sza.knc.core.leaderboard.LeaderboardSessionRequest
import com.sza.knc.core.leaderboard.LeaderboardSessionResponse
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Deterministic JVM exporter for GAME-LEADERBOARD 0.1 rung-2 engine replay transcripts
 * (contract section 4). Generates real move-by-move runs ending in `GAME_OVER` from `:core`
 * (PRNG included, never hand-fabricated) for `square_growing`, `round_12x11`, and `round_10x9`,
 * verifies each through both [LeaderboardRunReplayer] and [LeaderboardService], and writes
 * UTF-8 LF (no BOM) transcript JSON files, `manifest.json`, and `PROVENANCE.txt`.
 */
class Rung2TranscriptExporter(
    private val generator: GameBoardGenerator = GameBoardGenerator(),
    private val engine: GameRulesEngine = GameRulesEngine(),
    private val replayer: LeaderboardRunReplayer = LeaderboardRunReplayer(generator, engine)
) {

    data class CaseSpec(
        val id: String,
        val fileName: String,
        val gameType: GameType,
        val boardConfiguration: String,
        val submissionId: String,
        val summary: String
    )

    data class EmittedCase(
        val spec: CaseSpec,
        val seed: Long,
        val score: Int,
        val moves: Int,
        val levelsCompleted: Int,
        val rankKey: String,
        val entryId: String,
        val bytes: Int,
        val sha256: String
    )

    data class ExportResult(
        val outputDir: Path,
        val cases: List<EmittedCase>,
        val manifestBytes: Int,
        val manifestSha256: String,
        val provenanceBytes: Int,
        val provenanceSha256: String
    )

    fun exportTo(
        outputDir: Path,
        exportCommand: String = DEFAULT_EXPORT_COMMAND
    ): ExportResult {
        Files.createDirectories(outputDir)

        var nowMs = PINNED_BASE_EPOCH_MS
        val timeSource = TimeSource { nowMs }
        val tokenIssuer = object : TokenIssuer {
            private var guestSeq = 0
            private var sessionSeq = 0
            override fun guestToken(): String = TokenIssuer.GUEST_PREFIX + "rung2_%04d".format(++guestSeq)
            override fun sessionToken(): String = TokenIssuer.SESSION_PREFIX + "rung2_%04d".format(++sessionSeq)
        }
        val adminStore = ServerAdminStore()
        val guestStore = GuestIdentityStore(tokenIssuer, timeSource, ServerConfig.DEFAULT.backupExpiryDays)
        val repository = LeaderboardRepository(ServerConfig.DEFAULT, timeSource, adminStore)
        val service = LeaderboardService(
            config = ServerConfig.DEFAULT,
            timeSource = timeSource,
            tokenIssuer = tokenIssuer,
            adminStore = adminStore,
            guestStore = guestStore,
            repository = repository,
            replayer = replayer,
            logger = RedactedServerLogger.NOOP
        )

        val emittedCases = mutableListOf<EmittedCase>()
        for ((index, spec) in CASE_SPECS.withIndex()) {
            nowMs = PINNED_BASE_EPOCH_MS + index * 1000L
            val guest = service.createGuest()
            val sessionOutcome = service.openSession(
                LeaderboardSessionRequest(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    gameType = spec.gameType,
                    boardConfiguration = spec.boardConfiguration,
                    rulesVersion = RULES_VERSION,
                    contentVersion = CONTENT_VERSION,
                    rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1
                )
            )
            val session = (sessionOutcome as? LeaderboardService.Outcome.Ok<LeaderboardSessionResponse>)?.value
                ?: error("Failed to open ranked session for ${spec.boardConfiguration}: $sessionOutcome")

            val generated = generateEngineRunEndingInLoss(
                spec = spec,
                guestToken = guest.guestToken,
                sessionToken = session.sessionToken
            )

            val coreVerdict = replayer.replayAndVerify(generated.request)
            val acceptedCore = coreVerdict as? LeaderboardRunReplayer.ReplayOutcome.Accepted
                ?: error("Core replayer refused generated run for ${spec.boardConfiguration}: $coreVerdict")
            check(acceptedCore.score == generated.request.reportedScore && acceptedCore.moves == generated.request.reportedMoves) {
                "Core replay mismatch for ${spec.boardConfiguration}"
            }

            val serverOutcome = service.submit(generated.request)
            val serverResponse = (serverOutcome as? LeaderboardService.Outcome.Ok<LeaderboardSubmissionResponse>)?.value
                ?: error("Server refused generated run for ${spec.boardConfiguration}: $serverOutcome")
            val entry = serverResponse.entry
                ?: error("Accepted server verdict missing entry for ${spec.boardConfiguration}")
            check(serverResponse.accepted && serverResponse.created) {
                "Server verdict was not a fresh accept for ${spec.boardConfiguration}"
            }
            check(entry.score == acceptedCore.score && entry.moves == acceptedCore.moves) {
                "Server entry score/moves diverged from core replay for ${spec.boardConfiguration}"
            }

            val submissionJson = LbJsonParser.parse(LeaderboardWireCodec.encodeSubmissionRequest(generated.request))
            val decodedSubmission = LeaderboardWireCodec.decodeSubmissionRequest(submissionJson)
            check(decodedSubmission is LeaderboardWireCodec.DecodeOutcome.Decoded && decodedSubmission.value == generated.request) {
                "Submission wire round-trip failed for ${spec.boardConfiguration}"
            }

            val responseJson = LbJsonParser.parse(LeaderboardWireCodec.encodeSubmissionResponse(serverResponse))
            val decodedResponse = LeaderboardWireCodec.decodeSubmissionResponse(responseJson)
            check(decodedResponse is LeaderboardWireCodec.DecodeOutcome.Decoded && decodedResponse.value == serverResponse) {
                "Server response wire round-trip failed for ${spec.boardConfiguration}"
            }

            val transcriptJson = LbJsonWriter.obj(
                "contract" to LbJsonWriter.str(CONTRACT_ID),
                "contractVersion" to LbJsonWriter.str(CONTRACT_VERSION),
                "wireVersion" to LbJsonWriter.num(LeaderboardWire.SCHEMA_VERSION),
                "rung" to LbJsonWriter.num(RUNG),
                "vector" to LbJsonWriter.str(spec.id),
                "generatedAt" to LbJsonWriter.str(PINNED_GENERATED_AT),
                "rung1ManifestSha256" to LbJsonWriter.str(RUNG1_MANIFEST_SHA256),
                "summary" to LbJsonWriter.str(spec.summary),
                "submission" to submissionJson,
                "coreReplayVerdict" to LbJsonWriter.obj(
                    "accepted" to LbJsonWriter.bool(true),
                    "score" to LbJsonWriter.num(acceptedCore.score),
                    "moves" to LbJsonWriter.num(acceptedCore.moves),
                    "levelsCompleted" to LbJsonWriter.num(acceptedCore.levelsCompleted),
                    "rankKey" to LbJsonWriter.str(generated.request.rankKey().wireRankKey())
                ),
                "serverVerdict" to responseJson
            )

            val bytes = writeUtf8Lf(outputDir.resolve(spec.fileName), formatPrettyJson(transcriptJson))
            emittedCases += EmittedCase(
                spec = spec,
                seed = generated.seed,
                score = acceptedCore.score,
                moves = acceptedCore.moves,
                levelsCompleted = acceptedCore.levelsCompleted,
                rankKey = entry.rankKey,
                entryId = entry.entryId,
                bytes = bytes.size,
                sha256 = sha256Hex(bytes)
            )
        }

        val manifestJson = LbJsonWriter.obj(
            "contract" to LbJsonWriter.str(CONTRACT_ID),
            "contractVersion" to LbJsonWriter.str(CONTRACT_VERSION),
            "wireCarrier" to LbJsonWriter.str("schemaVersion (JSON int)"),
            "wireVersion" to LbJsonWriter.num(LeaderboardWire.SCHEMA_VERSION),
            "rung" to LbJsonWriter.num(RUNG),
            "rung1ManifestSha256" to LbJsonWriter.str(RUNG1_MANIFEST_SHA256),
            "generatedAt" to LbJsonWriter.str(PINNED_GENERATED_AT),
            "approvedRulesContentHashV1" to LbJsonWriter.str(LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1),
            "exportCommand" to LbJsonWriter.str(exportCommand),
            "cases" to LbJsonWriter.arr(
                emittedCases.map { item ->
                    LbJsonWriter.obj(
                        "id" to LbJsonWriter.str(item.spec.id),
                        "file" to LbJsonWriter.str(item.spec.fileName),
                        "bytes" to LbJsonWriter.num(item.bytes),
                        "sha256" to LbJsonWriter.str(item.sha256),
                        "gameType" to LbJsonWriter.str(item.spec.gameType.name),
                        "boardConfiguration" to LbJsonWriter.str(item.spec.boardConfiguration),
                        "rankKey" to LbJsonWriter.str(item.rankKey),
                        "seed" to LbJsonWriter.num(item.seed),
                        "score" to LbJsonWriter.num(item.score),
                        "moves" to LbJsonWriter.num(item.moves),
                        "expect" to LbJsonWriter.str("accept"),
                        "serverAccepted" to LbJsonWriter.bool(true),
                        "entryId" to LbJsonWriter.str(item.entryId),
                        "summary" to LbJsonWriter.str(item.spec.summary)
                    )
                }
            )
        )
        val manifestBytes = writeUtf8Lf(outputDir.resolve(MANIFEST_FILE_NAME), formatPrettyJson(manifestJson))
        val manifestSha256 = sha256Hex(manifestBytes)

        val provenanceText = buildProvenanceText(
            exportCommand = exportCommand,
            cases = emittedCases,
            manifestSha256 = manifestSha256
        )
        val provenanceBytes = writeUtf8Lf(outputDir.resolve(PROVENANCE_FILE_NAME), provenanceText)
        val provenanceSha256 = sha256Hex(provenanceBytes)

        return ExportResult(
            outputDir = outputDir,
            cases = emittedCases,
            manifestBytes = manifestBytes.size,
            manifestSha256 = manifestSha256,
            provenanceBytes = provenanceBytes.size,
            provenanceSha256 = provenanceSha256
        )
    }

    private data class GeneratedRun(
        val seed: Long,
        val request: LeaderboardSubmissionRequest
    )

    private fun generateEngineRunEndingInLoss(
        spec: CaseSpec,
        guestToken: String,
        sessionToken: String,
        maxActions: Int = 2000
    ): GeneratedRun {
        for (seed in CANDIDATE_SEEDS) {
            val config = GameLevelProgression.configFor(
                gameType = spec.gameType,
                levelNumber = 1,
                seed = seed,
                roundCompact = spec.boardConfiguration == "round_10x9"
            )
            if (config.boardConfigurationId() != spec.boardConfiguration) continue
            var state = generator.createInitialState(config)
            val actions = mutableListOf<LeaderboardMoveAction>()
            while (state.status == GameStatus.PLAYING && actions.size < maxActions) {
                val result = engine.applySkipTurn(state)
                actions += LeaderboardMoveAction.SKIP
                state = result.state
            }
            if (state.status != GameStatus.GAME_OVER) continue
            val request = LeaderboardSubmissionRequest(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                submissionId = spec.submissionId,
                sessionToken = sessionToken,
                playerToken = guestToken,
                gameType = spec.gameType,
                boardConfiguration = spec.boardConfiguration,
                rulesVersion = RULES_VERSION,
                contentVersion = CONTENT_VERSION,
                rulesContentHash = LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
                reportedScore = state.stats.score,
                reportedMoves = actions.size,
                levels = listOf(LeaderboardLevelMoveLog(1, seed, actions))
            )
            return GeneratedRun(seed = seed, request = request)
        }
        error("No candidate seed produced a terminal GAME_OVER run for ${spec.boardConfiguration}")
    }

    private fun buildProvenanceText(
        exportCommand: String,
        cases: List<EmittedCase>,
        manifestSha256: String
    ): String = buildString {
        append("GAME-LEADERBOARD 0.1 rung-2 engine replay transcripts (wire carrier schemaVersion 1), generated from KnC core engine and never hand-edited (RULES section 9).\n")
        append("command: ").append(exportCommand).append('\n')
        append("exitCode: 0\n")
        append("date: 2026-12-04 (").append(PINNED_GENERATED_AT).append(" pinned)\n")
        append("rung: 2 (engine replay transcripts with authoritative JVM server verdicts)\n")
        append("rung1_manifest_sha256: ").append(RUNG1_MANIFEST_SHA256).append("  vectors/v1/manifest.json\n")
        append('\n')
        append("SHA-256 of each generated file:\n")
        for (item in cases) {
            append(item.sha256).append("  ").append(item.spec.fileName).append('\n')
        }
        append(manifestSha256).append("  ").append(MANIFEST_FILE_NAME).append('\n')
    }

    private fun writeUtf8Lf(path: Path, text: String): ByteArray {
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        val bytes = normalized.toByteArray(StandardCharsets.UTF_8)
        Files.write(path, bytes)
        return bytes
    }

    companion object {
        const val CONTRACT_ID: String = "GAME-LEADERBOARD"
        const val CONTRACT_VERSION: String = "0.1"
        const val RUNG: Int = 2
        const val RULES_VERSION: Int = 1
        const val CONTENT_VERSION: Int = 1
        const val PINNED_GENERATED_AT: String = "2026-12-04T12:00:00Z"
        const val PINNED_BASE_EPOCH_MS: Long = 1_796_385_600_000L
        const val RUNG1_MANIFEST_SHA256: String =
            "ddd1bd1082ea4170eeb820050a1e43177fa57777e39492523d597cc48fadc409"
        const val DEFAULT_EXPORT_COMMAND: String = "./gradlew :server:exportRung2Transcripts"
        const val MANIFEST_FILE_NAME: String = "manifest.json"
        const val PROVENANCE_FILE_NAME: String = "PROVENANCE.txt"

        private val CANDIDATE_SEEDS: List<Long> = listOf(101L, 202L, 303L, 111L, 222L, 121L, 242L, 1L, 2L, 3L)

        val CASE_SPECS: List<CaseSpec> = listOf(
            CaseSpec(
                id = "01-rung2-square-growing",
                fileName = "01-rung2-square-growing.json",
                gameType = GameType.SQUARE_GROWING,
                boardConfiguration = "square_growing",
                submissionId = "sub_rung2_sq_0001",
                summary = "Engine-generated SQUARE_GROWING (square_growing) rung-2 replay transcript with authoritative JVM server verdict."
            ),
            CaseSpec(
                id = "02-rung2-round-12x11",
                fileName = "02-rung2-round-12x11.json",
                gameType = GameType.ROUND_FIXED,
                boardConfiguration = "round_12x11",
                submissionId = "sub_rung2_rd12_0001",
                summary = "Engine-generated ROUND_FIXED (round_12x11) rung-2 replay transcript with authoritative JVM server verdict."
            ),
            CaseSpec(
                id = "03-rung2-round-10x9",
                fileName = "03-rung2-round-10x9.json",
                gameType = GameType.ROUND_FIXED,
                boardConfiguration = "round_10x9",
                submissionId = "sub_rung2_rd10_0001",
                summary = "Engine-generated ROUND_FIXED (round_10x9) rung-2 replay transcript with authoritative JVM server verdict."
            )
        )

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString(separator = "") { "%02x".format(it) }

        fun formatPrettyJson(value: LbJson): String = buildString {
            appendPretty(value, 0, this)
            append('\n')
        }

        private fun appendPretty(value: LbJson, indent: Int, sb: StringBuilder) {
            when (value) {
                is LbJson.Obj -> {
                    if (value.members.isEmpty()) {
                        sb.append("{}")
                        return
                    }
                    sb.append("{\n")
                    val entries = value.members.entries.toList()
                    for ((index, entry) in entries.withIndex()) {
                        appendIndent(indent + 2, sb)
                        sb.append(LbJsonWriter.write(LbJson.Str(entry.key)))
                        sb.append(": ")
                        appendPretty(entry.value, indent + 2, sb)
                        if (index < entries.lastIndex) sb.append(',')
                        sb.append('\n')
                    }
                    appendIndent(indent, sb)
                    sb.append('}')
                }
                is LbJson.Arr -> {
                    if (value.items.isEmpty()) {
                        sb.append("[]")
                        return
                    }
                    sb.append("[\n")
                    for ((index, item) in value.items.withIndex()) {
                        appendIndent(indent + 2, sb)
                        appendPretty(item, indent + 2, sb)
                        if (index < value.items.lastIndex) sb.append(',')
                        sb.append('\n')
                    }
                    appendIndent(indent, sb)
                    sb.append(']')
                }
                else -> sb.append(LbJsonWriter.write(value))
            }
        }

        private fun appendIndent(spaces: Int, sb: StringBuilder) {
            repeat(spaces) { sb.append(' ') }
        }
    }
}

fun main(args: Array<String>) {
    var outDir = Path.of("build/game-leaderboard/v1-rung2")
    var command = Rung2TranscriptExporter.DEFAULT_EXPORT_COMMAND
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--out" -> {
                require(i + 1 < args.size) { "--out requires a directory path" }
                outDir = Path.of(args[i + 1])
                i += 2
            }
            "--command" -> {
                require(i + 1 < args.size) { "--command requires a value" }
                command = args[i + 1]
                i += 2
            }
            else -> throw IllegalArgumentException("Unknown argument: ${args[i]}")
        }
    }
    val result = Rung2TranscriptExporter().exportTo(outDir, command)
    println("Rung2TranscriptExporter: wrote ${result.cases.size} transcripts, manifest.json (${result.manifestSha256}), and PROVENANCE.txt to ${result.outputDir.toAbsolutePath()}")
}
