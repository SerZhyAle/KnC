package com.sza.knc.server

import com.sza.knc.core.leaderboard.LbJsonParser
import com.sza.knc.core.leaderboard.LeaderboardRunReplayer
import com.sza.knc.core.leaderboard.LeaderboardSubmissionRequest
import com.sza.knc.core.leaderboard.LeaderboardSubmissionResponse
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import com.sza.knc.core.leaderboard.arr
import com.sza.knc.core.leaderboard.bool
import com.sza.knc.core.leaderboard.int
import com.sza.knc.core.leaderboard.obj
import com.sza.knc.core.leaderboard.str
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Rung2TranscriptExporterTest {

    @Test
    fun exportProducesDeterministicUtf8LfCorpusWithMatchingDigests() {
        val firstDir = Files.createTempDirectory("knc-rung2-first-")
        val secondDir = Files.createTempDirectory("knc-rung2-second-")
        try {
            val exporter = Rung2TranscriptExporter()
            val first = exporter.exportTo(firstDir)
            val second = exporter.exportTo(secondDir)

            assertEquals(3, first.cases.size)
            assertEquals(first.manifestSha256, second.manifestSha256)
            assertEquals(first.provenanceSha256, second.provenanceSha256)

            val expectedFiles = listOf(
                "01-rung2-square-growing.json",
                "02-rung2-round-12x11.json",
                "03-rung2-round-10x9.json",
                Rung2TranscriptExporter.MANIFEST_FILE_NAME,
                Rung2TranscriptExporter.PROVENANCE_FILE_NAME
            )
            for (fileName in expectedFiles) {
                val bytesA = Files.readAllBytes(firstDir.resolve(fileName))
                val bytesB = Files.readAllBytes(secondDir.resolve(fileName))
                assertContentEquals(bytesA, bytesB, "Export must be byte-identical for $fileName")
                assertFalse(
                    bytesA.size >= 3 &&
                        bytesA[0] == 0xEF.toByte() &&
                        bytesA[1] == 0xBB.toByte() &&
                        bytesA[2] == 0xBF.toByte(),
                    "$fileName must not carry a UTF-8 BOM"
                )
                assertFalse(bytesA.any { it == '\r'.code.toByte() }, "$fileName must use LF line endings only")
                assertTrue(bytesA.isNotEmpty() && bytesA.last() == '\n'.code.toByte(), "$fileName must end with LF")
            }

            val manifestRoot = LbJsonParser.parse(
                Files.readString(firstDir.resolve(Rung2TranscriptExporter.MANIFEST_FILE_NAME), StandardCharsets.UTF_8)
            ).obj()
            assertNotNull(manifestRoot)
            assertEquals("GAME-LEADERBOARD", manifestRoot["contract"].str())
            assertEquals("0.1", manifestRoot["contractVersion"].str())
            assertEquals(1, manifestRoot["wireVersion"].int())
            assertEquals(2, manifestRoot["rung"].int())
            assertEquals(
                Rung2TranscriptExporter.RUNG1_MANIFEST_SHA256,
                manifestRoot["rung1ManifestSha256"].str()
            )
            assertEquals(
                LeaderboardWire.APPROVED_RULES_CONTENT_HASH_V1,
                manifestRoot["approvedRulesContentHashV1"].str()
            )

            val manifestCases = assertNotNull(manifestRoot["cases"].arr()).items
            assertEquals(3, manifestCases.size)
            assertEquals(
                listOf("square_growing", "round_12x11", "round_10x9"),
                manifestCases.map { assertNotNull(it.obj())["boardConfiguration"].str() }
            )

            val provenance = Files.readString(
                firstDir.resolve(Rung2TranscriptExporter.PROVENANCE_FILE_NAME),
                StandardCharsets.UTF_8
            )
            assertTrue(provenance.contains("command: ${Rung2TranscriptExporter.DEFAULT_EXPORT_COMMAND}\n"))
            assertTrue(provenance.contains("exitCode: 0\n"))
            assertTrue(provenance.contains("rung1_manifest_sha256: ${Rung2TranscriptExporter.RUNG1_MANIFEST_SHA256}"))

            for (caseNode in manifestCases) {
                val obj = assertNotNull(caseNode.obj())
                val fileName = assertNotNull(obj["file"].str())
                val declaredBytes = assertNotNull(obj["bytes"].int())
                val declaredSha = assertNotNull(obj["sha256"].str())
                val actualBytes = Files.readAllBytes(firstDir.resolve(fileName))
                val actualSha = Rung2TranscriptExporter.sha256Hex(actualBytes)
                assertEquals(actualBytes.size, declaredBytes)
                assertEquals(actualSha, declaredSha)
                assertTrue(provenance.contains("$actualSha  $fileName\n"))
            }
            assertTrue(provenance.contains("${first.manifestSha256}  ${Rung2TranscriptExporter.MANIFEST_FILE_NAME}\n"))
        } finally {
            firstDir.toFile().deleteRecursively()
            secondDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun exportedTranscriptsRoundTripThroughCodecReplayerAndServerVerdict() {
        val dir = Files.createTempDirectory("knc-rung2-roundtrip-")
        try {
            val exporter = Rung2TranscriptExporter()
            val result = exporter.exportTo(dir)
            val replayer = LeaderboardRunReplayer()

            for (emitted in result.cases) {
                val raw = Files.readString(dir.resolve(emitted.spec.fileName), StandardCharsets.UTF_8)
                val root = assertNotNull(LbJsonParser.parse(raw).obj())
                assertEquals(2, root["rung"].int())
                assertEquals(Rung2TranscriptExporter.RUNG1_MANIFEST_SHA256, root["rung1ManifestSha256"].str())

                val submissionOutcome = LeaderboardWireCodec.decodeSubmissionRequest(assertNotNull(root["submission"]))
                val submission = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionRequest>>(
                    submissionOutcome
                ).value
                assertEquals(emitted.spec.gameType, submission.gameType)
                assertEquals(emitted.spec.boardConfiguration, submission.boardConfiguration)

                val replayOutcome = replayer.replayAndVerify(submission)
                val accepted = assertIs<LeaderboardRunReplayer.ReplayOutcome.Accepted>(replayOutcome)
                assertEquals(emitted.score, accepted.score)
                assertEquals(emitted.moves, accepted.moves)

                val coreVerdict = assertNotNull(root["coreReplayVerdict"].obj())
                assertEquals(true, coreVerdict["accepted"].bool())
                assertEquals(accepted.score, coreVerdict["score"].int())
                assertEquals(accepted.moves, coreVerdict["moves"].int())
                assertEquals(emitted.rankKey, coreVerdict["rankKey"].str())

                val serverOutcome = LeaderboardWireCodec.decodeSubmissionResponse(assertNotNull(root["serverVerdict"]))
                val serverVerdict = assertIs<LeaderboardWireCodec.DecodeOutcome.Decoded<LeaderboardSubmissionResponse>>(
                    serverOutcome
                ).value
                assertTrue(serverVerdict.accepted)
                assertTrue(serverVerdict.created)
                val entry = assertNotNull(serverVerdict.entry)
                assertEquals(accepted.score, entry.score)
                assertEquals(accepted.moves, entry.moves)
                assertEquals(emitted.rankKey, entry.rankKey)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun exportWritesBuildCorpusForCatalogDeposit() {
        val outDir = Path.of("build/game-leaderboard/v1-rung2")
        val result = Rung2TranscriptExporter().exportTo(outDir)
        assertEquals(3, result.cases.size)
        assertTrue(Files.isRegularFile(outDir.resolve(Rung2TranscriptExporter.MANIFEST_FILE_NAME)))
        assertTrue(Files.isRegularFile(outDir.resolve(Rung2TranscriptExporter.PROVENANCE_FILE_NAME)))
    }
}
