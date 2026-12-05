package com.sza.knc.core.leaderboard

import com.sza.knc.core.game.GameType
import kotlin.math.floor

/**
 * Minimal JSON value tree used by the GAME-LEADERBOARD wire codec. `core/` carries no
 * serialization dependency: the codec is hand-rolled common Kotlin so every edition and the
 * server share one dispatch on the `schemaVersion` integer (contract rule 2.2).
 */
sealed interface LbJson {
    data class Obj(val members: Map<String, LbJson>) : LbJson {
        operator fun get(key: String): LbJson? = members[key]
    }
    data class Arr(val items: List<LbJson>) : LbJson
    data class Str(val value: String) : LbJson
    data class Num(val raw: String) : LbJson {
        fun toIntOrNull(): Int? = toLongOrNull()?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else null }
        fun toLongOrNull(): Long? = raw.toLongOrNull() ?: raw.toDoubleOrNull()?.let { if (it == floor(it)) it.toLong() else null }
    }
    data class Bool(val value: Boolean) : LbJson
    data object Null : LbJson
}

// Nullable-receiver accessors: a missing key or a wrong-typed value reads as null, which keeps
// the carrier dispatch and the field decoding total without exceptions.
fun LbJson?.obj(): LbJson.Obj? = this as? LbJson.Obj
fun LbJson?.arr(): LbJson.Arr? = this as? LbJson.Arr
fun LbJson?.str(): String? = (this as? LbJson.Str)?.value
fun LbJson?.int(): Int? = (this as? LbJson.Num)?.toIntOrNull()
fun LbJson?.long(): Long? = (this as? LbJson.Num)?.toLongOrNull()
fun LbJson?.bool(): Boolean? = (this as? LbJson.Bool)?.value

/** Recursive-descent JSON parser; throws [LbJsonParseException] on malformed text. */
object LbJsonParser {

    class LbJsonParseException(message: String) : Exception(message)

    fun parse(text: String): LbJson {
        val cursor = Cursor(text)
        cursor.skipWhitespace()
        val value = cursor.readValue()
        cursor.skipWhitespace()
        if (!cursor.atEnd()) throw LbJsonParseException("trailing content at ${cursor.position}")
        return value
    }

    private class Cursor(val text: String) {
        var position = 0

        fun atEnd(): Boolean = position >= text.length

        fun peek(): Char {
            if (atEnd()) throw LbJsonParseException("unexpected end of input")
            return text[position]
        }

        fun take(): Char {
            val c = peek()
            position++
            return c
        }

        fun skipWhitespace() {
            while (!atEnd() && text[position].isWhitespace()) position++
        }

        fun expect(c: Char) {
            if (take() != c) throw LbJsonParseException("expected '$c' at ${position - 1}")
        }

        fun readValue(): LbJson = when (val c = peek()) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> LbJson.Str(readString())
            't' -> readLiteral("true", LbJson.Bool(true))
            'f' -> readLiteral("false", LbJson.Bool(false))
            'n' -> readLiteral("null", LbJson.Null)
            else -> if (c == '-' || c.isDigit()) readNumber() else throw LbJsonParseException("unexpected '$c' at $position")
        }

        fun readObject(): LbJson.Obj {
            expect('{')
            val members = mutableMapOf<String, LbJson>()
            skipWhitespace()
            if (peek() == '}') {
                position++
                return LbJson.Obj(members)
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                members[key] = readValue()
                skipWhitespace()
                when (take()) {
                    ',' -> continue
                    '}' -> return LbJson.Obj(members)
                    else -> throw LbJsonParseException("expected ',' or '}' at ${position - 1}")
                }
            }
        }

        fun readArray(): LbJson.Arr {
            expect('[')
            val items = mutableListOf<LbJson>()
            skipWhitespace()
            if (peek() == ']') {
                position++
                return LbJson.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items += readValue()
                skipWhitespace()
                when (take()) {
                    ',' -> continue
                    ']' -> return LbJson.Arr(items)
                    else -> throw LbJsonParseException("expected ',' or ']' at ${position - 1}")
                }
            }
        }

        fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                when (val c = take()) {
                    '"' -> return sb.toString()
                    '\\' -> when (val escape = take()) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> sb.append(readUnicodeEscape())
                        else -> throw LbJsonParseException("unsupported escape '\\$escape' at ${position - 1}")
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun readUnicodeEscape(): Int {
            if (position + 4 > text.length) throw LbJsonParseException("truncated unicode escape at $position")
            val hex = text.substring(position, position + 4)
            position += 4
            return hex.toIntOrNull(16) ?: throw LbJsonParseException("invalid unicode escape '$hex'")
        }

        fun readNumber(): LbJson.Num {
            val start = position
            if (peek() == '-') position++
            while (!atEnd() && (text[position].isDigit() ||
                    text[position] == '.' ||
                    text[position] == 'e' ||
                    text[position] == 'E' ||
                    text[position] == '+' ||
                    text[position] == '-')) {
                position++
            }
            val raw = text.substring(start, position)
            if (raw.toLongOrNull() == null && raw.toDoubleOrNull() == null) {
                throw LbJsonParseException("invalid number '$raw' at $start")
            }
            return LbJson.Num(raw)
        }

        fun readLiteral(word: String, value: LbJson): LbJson {
            if (position + word.length > text.length || text.substring(position, position + word.length) != word) {
                throw LbJsonParseException("invalid literal at $position")
            }
            position += word.length
            return value
        }
    }
}

/** JSON writer producing compact UTF-8-safe output. */
object LbJsonWriter {

    fun write(value: LbJson): String = StringBuilder().also { writeInto(value, it) }.toString()

    private fun writeInto(value: LbJson, sb: StringBuilder) {
        when (value) {
            is LbJson.Obj -> {
                sb.append('{')
                value.members.entries.forEachIndexed { index, (key, member) ->
                    if (index > 0) sb.append(',')
                    writeString(key, sb)
                    sb.append(':')
                    writeInto(member, sb)
                }
                sb.append('}')
            }
            is LbJson.Arr -> {
                sb.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) sb.append(',')
                    writeInto(item, sb)
                }
                sb.append(']')
            }
            is LbJson.Str -> writeString(value.value, sb)
            is LbJson.Num -> sb.append(value.raw)
            is LbJson.Bool -> sb.append(if (value.value) "true" else "false")
            is LbJson.Null -> sb.append("null")
        }
    }

    private fun writeString(value: String, sb: StringBuilder) {
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u").append(hex4(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private fun hex4(code: Int): String {
        val digits = "0123456789abcdef"
        return buildString {
            append(digits[(code ushr 12) and 0xF])
            append(digits[(code ushr 8) and 0xF])
            append(digits[(code ushr 4) and 0xF])
            append(digits[code and 0xF])
        }
    }

    fun obj(vararg members: Pair<String, LbJson>): LbJson.Obj = LbJson.Obj(linkedMapOf(*members))

    fun arr(items: List<LbJson>): LbJson.Arr = LbJson.Arr(items)

    fun str(value: String): LbJson.Str = LbJson.Str(value)

    fun num(value: Int): LbJson.Num = LbJson.Num(value.toString())

    fun num(value: Long): LbJson.Num = LbJson.Num(value.toString())

    fun bool(value: Boolean): LbJson.Bool = LbJson.Bool(value)

    fun strings(values: List<String>): LbJson.Arr = LbJson.Arr(values.map { str(it) })
}

/**
 * Forward-tolerant wire codec of the GAME-LEADERBOARD contract, carrier `schemaVersion` 1
 * (rule 2.2): dispatch is on the declared `schemaVersion` integer, never on body shape; unknown
 * fields at the supported carrier are ignored; a higher carrier and a missing carrier are refused
 * cleanly with `schema_unsupported` and no partial processing.
 */
object LeaderboardWireCodec {

    sealed interface DecodeOutcome<out T> {
        data class Decoded<out T>(val value: T) : DecodeOutcome<T>
        data class Refused(val envelope: LeaderboardErrorEnvelope) : DecodeOutcome<Nothing>
    }

    const val SUPPORTED_SCHEMA_VERSION: Int = LeaderboardWire.SCHEMA_VERSION

    // ---------------------------------------------------------------- decode: requests

    fun decodeGuestRequest(json: LbJson): DecodeOutcome<LeaderboardGuestRequest> =
        withCarrier(json) { root ->
            val edition = root["edition"].str()
                ?: return@withCarrier missing("edition")
            DecodeOutcome.Decoded(LeaderboardGuestRequest(carrierOf(root), edition))
        }

    fun decodeSessionRequest(json: LbJson): DecodeOutcome<LeaderboardSessionRequest> =
        withCarrier(json) { root ->
            val gameType = root["gameType"].str()?.let { GameType.entries.firstOrNull { g -> g.name == it } }
                ?: return@withCarrier missing("gameType")
            val boardConfiguration = root["boardConfiguration"].str()
                ?: return@withCarrier missing("boardConfiguration")
            val rulesVersion = root["rulesVersion"].int()
                ?: return@withCarrier missing("rulesVersion")
            val contentVersion = root["contentVersion"].int()
                ?: return@withCarrier missing("contentVersion")
            val rulesContentHash = root["rulesContentHash"].str()
                ?: return@withCarrier missing("rulesContentHash")
            DecodeOutcome.Decoded(
                LeaderboardSessionRequest(
                    schemaVersion = carrierOf(root),
                    gameType = gameType,
                    boardConfiguration = boardConfiguration,
                    rulesVersion = rulesVersion,
                    contentVersion = contentVersion,
                    rulesContentHash = rulesContentHash
                )
            )
        }

    fun decodeSubmissionRequest(json: LbJson): DecodeOutcome<LeaderboardSubmissionRequest> =
        withCarrier(json) { root ->
            val submissionId = root["submissionId"].str() ?: return@withCarrier missing("submissionId")
            val sessionToken = root["sessionToken"].str() ?: return@withCarrier missing("sessionToken")
            val playerToken = root["playerToken"].str() ?: return@withCarrier missing("playerToken")
            val gameType = root["gameType"].str()?.let { GameType.entries.firstOrNull { g -> g.name == it } }
                ?: return@withCarrier missing("gameType")
            val boardConfiguration = root["boardConfiguration"].str()
                ?: return@withCarrier missing("boardConfiguration")
            val rulesVersion = root["rulesVersion"].int() ?: return@withCarrier missing("rulesVersion")
            val contentVersion = root["contentVersion"].int() ?: return@withCarrier missing("contentVersion")
            val rulesContentHash = root["rulesContentHash"].str()
                ?: return@withCarrier missing("rulesContentHash")
            val reportedScore = root["reportedScore"].int() ?: return@withCarrier missing("reportedScore")
            val reportedMoves = root["reportedMoves"].int() ?: return@withCarrier missing("reportedMoves")
            val levelsJson = root["levels"].arr() ?: return@withCarrier missing("levels")
            val levels = mutableListOf<LeaderboardLevelMoveLog>()
            for (levelJson in levelsJson.items) {
                val level = levelJson.obj() ?: return@withCarrier illegalMove()
                val levelNumber = level["levelNumber"].int()
                    ?: return@withCarrier illegalMove()
                val seed = level["seed"].long() ?: return@withCarrier illegalMove()
                val actionsJson = level["actions"].arr() ?: return@withCarrier illegalMove()
                val actions = mutableListOf<LeaderboardMoveAction>()
                for (actionJson in actionsJson.items) {
                    val actionName = actionJson.str() ?: return@withCarrier illegalMove()
                    val action = LeaderboardMoveAction.fromWireName(actionName)
                        ?: return@withCarrier illegalMove()
                    actions += action
                }
                levels += LeaderboardLevelMoveLog(levelNumber, seed, actions)
            }
            DecodeOutcome.Decoded(
                LeaderboardSubmissionRequest(
                    schemaVersion = carrierOf(root),
                    submissionId = submissionId,
                    sessionToken = sessionToken,
                    playerToken = playerToken,
                    gameType = gameType,
                    boardConfiguration = boardConfiguration,
                    rulesVersion = rulesVersion,
                    contentVersion = contentVersion,
                    rulesContentHash = rulesContentHash,
                    reportedScore = reportedScore,
                    reportedMoves = reportedMoves,
                    levels = levels
                )
            )
        }

    fun decodeGuestDeletion(json: LbJson): DecodeOutcome<String> =
        withCarrier(json) { root ->
            val playerToken = root["playerToken"].str() ?: return@withCarrier missing("playerToken")
            DecodeOutcome.Decoded(playerToken)
        }

    // ---------------------------------------------------------------- decode: responses

    fun decodeGuestResponse(json: LbJson): DecodeOutcome<LeaderboardGuestResponse> =
        withCarrier(json) { root ->
            val guestToken = root["guestToken"].str() ?: return@withCarrier missing("guestToken")
            val pseudonym = root["pseudonym"].str() ?: return@withCarrier missing("pseudonym")
            DecodeOutcome.Decoded(LeaderboardGuestResponse(carrierOf(root), guestToken, pseudonym))
        }

    fun decodeSessionResponse(json: LbJson): DecodeOutcome<LeaderboardSessionResponse> =
        withCarrier(json) { root ->
            val sessionToken = root["sessionToken"].str() ?: return@withCarrier missing("sessionToken")
            val ttlHours = root["ttlHours"].int() ?: return@withCarrier missing("ttlHours")
            val singleUse = root["singleUse"].bool() ?: return@withCarrier missing("singleUse")
            val expiresAtEpochMs = root["expiresAtEpochMs"].long()
                ?: return@withCarrier missing("expiresAtEpochMs")
            DecodeOutcome.Decoded(
                LeaderboardSessionResponse(
                    schemaVersion = carrierOf(root),
                    sessionToken = sessionToken,
                    ttlHours = ttlHours,
                    singleUse = singleUse,
                    expiresAtEpochMs = expiresAtEpochMs
                )
            )
        }

    fun decodeSubmissionResponse(json: LbJson): DecodeOutcome<LeaderboardSubmissionResponse> =
        withCarrier(json) { root ->
            val accepted = root["accepted"].bool() ?: return@withCarrier missing("accepted")
            if (!accepted) {
                val envelope = decodeErrorEnvelope(root["errorEnvelope"] ?: return@withCarrier missing("errorEnvelope"))
                    ?: return@withCarrier missing("errorEnvelope")
                DecodeOutcome.Decoded(
                    LeaderboardSubmissionResponse(
                        schemaVersion = carrierOf(root),
                        accepted = false,
                        errorEnvelope = envelope
                    )
                )
            } else {
                val entry = decodeEntry(root["entry"] ?: return@withCarrier missing("entry"))
                    ?: return@withCarrier missing("entry")
                val created = root["created"].bool() ?: false
                DecodeOutcome.Decoded(
                    LeaderboardSubmissionResponse(
                        schemaVersion = carrierOf(root),
                        accepted = true,
                        entry = entry,
                        created = created
                    )
                )
            }
        }

    fun decodeBoardResponse(json: LbJson): DecodeOutcome<LeaderboardBoardResponse> =
        withCarrier(json) { root ->
            val rankKey = root["rankKey"].str() ?: return@withCarrier missing("rankKey")
            val seasonId = root["seasonId"].str() ?: return@withCarrier missing("seasonId")
            val entriesJson = root["entries"].arr() ?: return@withCarrier missing("entries")
            val entries = entriesJson.items.mapNotNull { decodeEntry(it) }
            DecodeOutcome.Decoded(LeaderboardBoardResponse(carrierOf(root), rankKey, seasonId, entries))
        }

    fun decodeGuestDeletionResponse(json: LbJson): DecodeOutcome<LeaderboardDeleteGuestResponse> =
        withCarrier(json) { root ->
            val deleted = root["deleted"].bool() ?: return@withCarrier missing("deleted")
            val entriesRemoved = root["entriesRemoved"].int() ?: return@withCarrier missing("entriesRemoved")
            DecodeOutcome.Decoded(LeaderboardDeleteGuestResponse(carrierOf(root), deleted, entriesRemoved))
        }

    fun decodeErrorEnvelope(json: LbJson): LeaderboardErrorEnvelope? {
        val root = json.obj() ?: return null
        val code = root["code"].str()?.let { LeaderboardRefusalCode.fromWireName(it) } ?: return null
        return LeaderboardErrorEnvelope(
            schemaVersion = root["schemaVersion"].int() ?: SUPPORTED_SCHEMA_VERSION,
            code = code,
            detail = root["detail"].str(),
            activeRulesVersions = root["activeRulesVersions"].arr()
                ?.items?.mapNotNull { it.int() ?: it.str()?.toIntOrNull() },
            updateHint = root["updateHint"].str()
        )
    }

    private fun decodeEntry(json: LbJson): LeaderboardEntryDto? {
        val root = json.obj() ?: return null
        return LeaderboardEntryDto(
            entryId = root["entryId"].str() ?: return null,
            score = root["score"].int() ?: return null,
            moves = root["moves"].int() ?: return null,
            acceptedAtEpochMs = root["acceptedAtEpochMs"].long() ?: return null,
            rankKey = root["rankKey"].str() ?: return null,
            pseudonym = root["pseudonym"].str() ?: return null
        )
    }

    // ---------------------------------------------------------------- encode

    fun encodeGuestRequest(request: LeaderboardGuestRequest): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(request.schemaVersion),
                "edition" to LbJsonWriter.str(request.edition)
            )
        )

    fun encodeSessionRequest(request: LeaderboardSessionRequest): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(request.schemaVersion),
                "gameType" to LbJsonWriter.str(request.gameType.name),
                "boardConfiguration" to LbJsonWriter.str(request.boardConfiguration),
                "rulesVersion" to LbJsonWriter.num(request.rulesVersion),
                "contentVersion" to LbJsonWriter.num(request.contentVersion),
                "rulesContentHash" to LbJsonWriter.str(request.rulesContentHash)
            )
        )

    fun encodeSubmissionRequest(request: LeaderboardSubmissionRequest): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(request.schemaVersion),
                "submissionId" to LbJsonWriter.str(request.submissionId),
                "sessionToken" to LbJsonWriter.str(request.sessionToken),
                "playerToken" to LbJsonWriter.str(request.playerToken),
                "gameType" to LbJsonWriter.str(request.gameType.name),
                "boardConfiguration" to LbJsonWriter.str(request.boardConfiguration),
                "rulesVersion" to LbJsonWriter.num(request.rulesVersion),
                "contentVersion" to LbJsonWriter.num(request.contentVersion),
                "rulesContentHash" to LbJsonWriter.str(request.rulesContentHash),
                "reportedScore" to LbJsonWriter.num(request.reportedScore),
                "reportedMoves" to LbJsonWriter.num(request.reportedMoves),
                "levels" to LbJsonWriter.arr(
                    request.levels.map { level ->
                        LbJsonWriter.obj(
                            "levelNumber" to LbJsonWriter.num(level.levelNumber),
                            "seed" to LbJsonWriter.num(level.seed),
                            "actions" to LbJsonWriter.strings(level.actions.map { it.wireName })
                        )
                    }
                )
            )
        )

    fun encodeGuestDeletion(playerToken: String): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(LeaderboardWire.SCHEMA_VERSION),
                "playerToken" to LbJsonWriter.str(playerToken)
            )
        )

    fun encodeGuestResponse(response: LeaderboardGuestResponse): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                "guestToken" to LbJsonWriter.str(response.guestToken),
                "pseudonym" to LbJsonWriter.str(response.pseudonym)
            )
        )

    fun encodeSessionResponse(response: LeaderboardSessionResponse): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                "sessionToken" to LbJsonWriter.str(response.sessionToken),
                "ttlHours" to LbJsonWriter.num(response.ttlHours),
                "singleUse" to LbJsonWriter.bool(response.singleUse),
                "expiresAtEpochMs" to LbJsonWriter.num(response.expiresAtEpochMs)
            )
        )

    fun encodeSubmissionResponse(response: LeaderboardSubmissionResponse): String =
        LbJsonWriter.write(
            if (response.accepted) {
                LbJsonWriter.obj(
                    "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                    "accepted" to LbJsonWriter.bool(true),
                    "entry" to encodeEntry(response.entry!!),
                    "created" to LbJsonWriter.bool(response.created)
                )
            } else {
                LbJsonWriter.obj(
                    "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                    "accepted" to LbJsonWriter.bool(false),
                    "errorEnvelope" to encodeErrorEnvelope(response.errorEnvelope!!)
                )
            }
        )

    fun encodeBoardResponse(response: LeaderboardBoardResponse): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                "rankKey" to LbJsonWriter.str(response.rankKey),
                "seasonId" to LbJsonWriter.str(response.seasonId),
                "entries" to LbJsonWriter.arr(response.entries.map { encodeEntry(it) })
            )
        )

    fun encodeGuestDeletionResponse(response: LeaderboardDeleteGuestResponse): String =
        LbJsonWriter.write(
            LbJsonWriter.obj(
                "schemaVersion" to LbJsonWriter.num(response.schemaVersion),
                "deleted" to LbJsonWriter.bool(response.deleted),
                "entriesRemoved" to LbJsonWriter.num(response.entriesRemoved)
            )
        )

    fun encodeErrorEnvelope(envelope: LeaderboardErrorEnvelope): LbJson.Obj {
        val members = mutableListOf<Pair<String, LbJson>>(
            "schemaVersion" to LbJsonWriter.num(envelope.schemaVersion),
            "code" to LbJsonWriter.str(envelope.code.wireName)
        )
        envelope.detail?.let { members += "detail" to LbJsonWriter.str(it) }
        envelope.activeRulesVersions?.let {
            members += "activeRulesVersions" to LbJsonWriter.strings(it.map { v -> v.toString() })
        }
        envelope.updateHint?.let { members += "updateHint" to LbJsonWriter.str(it) }
        return LbJsonWriter.obj(*members.toTypedArray())
    }

    private fun encodeEntry(entry: LeaderboardEntryDto): LbJson.Obj =
        LbJsonWriter.obj(
            "entryId" to LbJsonWriter.str(entry.entryId),
            "score" to LbJsonWriter.num(entry.score),
            "moves" to LbJsonWriter.num(entry.moves),
            "acceptedAtEpochMs" to LbJsonWriter.num(entry.acceptedAtEpochMs),
            "rankKey" to LbJsonWriter.str(entry.rankKey),
            "pseudonym" to LbJsonWriter.str(entry.pseudonym)
        )

    // ---------------------------------------------------------------- carrier dispatch

    /**
     * Carrier dispatch of contract rule 2.2.2: the `schemaVersion` integer is read first, a body
     * without it or above the supported carrier is refused with `schema_unsupported` and nothing
     * of the body is interpreted; unknown fields at the supported carrier are ignored.
     */
    private fun <T> withCarrier(
        json: LbJson,
        decode: (LbJson.Obj) -> DecodeOutcome<T>
    ): DecodeOutcome<T> {
        val root = json.obj() ?: return unsupported("the body is not a JSON object")
        val carrier = root["schemaVersion"]?.int()
            ?: return unsupported("no schemaVersion carrier in the body")
        if (carrier != SUPPORTED_SCHEMA_VERSION) {
            return unsupported("this schemaVersion is not supported; update the client")
        }
        return decode(root)
    }

    private fun carrierOf(root: LbJson.Obj): Int =
        root["schemaVersion"]?.int() ?: SUPPORTED_SCHEMA_VERSION

    private fun unsupported(detail: String): DecodeOutcome.Refused =
        DecodeOutcome.Refused(
            LeaderboardErrorEnvelope(
                schemaVersion = SUPPORTED_SCHEMA_VERSION,
                code = LeaderboardRefusalCode.SCHEMA_UNSUPPORTED,
                detail = detail
            )
        )

    private fun missing(field: String): DecodeOutcome.Refused =
        DecodeOutcome.Refused(
            LeaderboardErrorEnvelope(
                schemaVersion = SUPPORTED_SCHEMA_VERSION,
                code = LeaderboardRefusalCode.SCHEMA_UNSUPPORTED,
                detail = "missing required field '$field' at schemaVersion $SUPPORTED_SCHEMA_VERSION"
            )
        )

    private fun illegalMove(): DecodeOutcome.Refused =
        DecodeOutcome.Refused(
            LeaderboardErrorEnvelope(
                schemaVersion = SUPPORTED_SCHEMA_VERSION,
                code = LeaderboardRefusalCode.ILLEGAL_MOVE,
                detail = "the move log is not a legal deterministic replay"
            )
        )
}
