package com.sza.knc.server

import com.sza.knc.core.game.GameType
import com.sza.knc.core.leaderboard.LbJsonParser
import com.sza.knc.core.leaderboard.LeaderboardWireCodec
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/**
 * The public HTTPS/JSON listener of the leaderboard (GAME-LEADERBOARD rule 2.2.3): bounded
 * endpoints for guest creation, ranked-session handshake, run submission, board pages and
 * guest deletion. The listener ships OFF by default and starts only on the explicit operator
 * opt-in of [ServerConfig.publicListenerEnabled]; a body past the byte bound is refused with
 * `payload_too_large` and never partially read.
 */
class LeaderboardHttpServer(
    private val config: ServerConfig,
    private val service: LeaderboardService,
    private val logger: RedactedServerLogger
) {
    private var server: HttpServer? = null

    fun start() {
        require(config.publicListenerEnabled) {
            "the public leaderboard listener is OFF by default; the operator must opt in explicitly"
        }
        check(server == null) { "the leaderboard listener is already running" }
        val bound = HttpServer.create(InetSocketAddress(config.publicListenerHost, config.publicListenerPort), 0)
        bound.executor = Executors.newCachedThreadPool()
        bound.createContext("/") { exchange -> routeSafely(exchange) }
        bound.start()
        server = bound
        logger.logEvent("listener-started", null)
    }

    fun stop() {
        server?.stop(0)
        server = null
        logger.logEvent("listener-stopped", null)
    }

    fun isRunning(): Boolean = server != null

    private fun routeSafely(exchange: HttpExchange) {
        try {
            route(exchange)
        } catch (unexpected: Exception) {
            logger.logEvent("listener-error", null)
            respond(exchange, 500, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(
                com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope(
                    schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                    code = com.sza.knc.core.leaderboard.LeaderboardRefusalCode.SCHEMA_UNSUPPORTED,
                    detail = "internal error"
                )
            )))
        } finally {
            exchange.close()
        }
    }

    private fun route(exchange: HttpExchange) {
        val path = exchange.requestURI.path.trimEnd('/')
        val method = exchange.requestMethod.uppercase()
        val clientIp = exchange.remoteAddress.address?.hostAddress
        when {
            method == "POST" && path == "/v1/guests" -> handleCreateGuest(exchange)
            method == "POST" && path == "/v1/sessions" -> handleOpenSession(exchange)
            method == "POST" && path == "/v1/submissions" -> handleSubmit(exchange, clientIp)
            method == "GET" && path == "/v1/boards" -> handleBoard(exchange)
            method == "DELETE" && path == "/v1/guests/me" -> handleDeleteGuest(exchange)
            else -> respond(exchange, 404, errorBytes(notFoundEnvelope()))
        }
    }

    private fun handleCreateGuest(exchange: HttpExchange) {
        val body = readBodyWithinBounds(exchange) ?: return
        when (val decoded = LeaderboardWireCodec.decodeGuestRequest(LbJsonParser.parse(body))) {
            is LeaderboardWireCodec.DecodeOutcome.Decoded ->
                respond(exchange, 200, LeaderboardWireCodec.encodeGuestResponse(service.createGuest()).toByteArray())
            is LeaderboardWireCodec.DecodeOutcome.Refused ->
                respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(decoded.envelope)))
        }
    }

    private fun handleOpenSession(exchange: HttpExchange) {
        val body = readBodyWithinBounds(exchange) ?: return
        val decoded = LeaderboardWireCodec.decodeSessionRequest(LbJsonParser.parse(body))
        when (decoded) {
            is LeaderboardWireCodec.DecodeOutcome.Decoded -> when (val outcome = service.openSession(decoded.value)) {
                is LeaderboardService.Outcome.Ok ->
                    respond(exchange, 200, LeaderboardWireCodec.encodeSessionResponse(outcome.value).toByteArray())
                is LeaderboardService.Outcome.Refused ->
                    respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(outcome.envelope)))
            }
            is LeaderboardWireCodec.DecodeOutcome.Refused ->
                respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(decoded.envelope)))
        }
    }

    private fun handleSubmit(exchange: HttpExchange, clientIp: String?) {
        val body = readBodyWithinBounds(exchange) ?: return
        val decoded = LeaderboardWireCodec.decodeSubmissionRequest(LbJsonParser.parse(body))
        when (decoded) {
            is LeaderboardWireCodec.DecodeOutcome.Decoded -> {
                val outcome = service.submit(decoded.value, clientIp)
                when (outcome) {
                    is LeaderboardService.Outcome.Ok ->
                        respond(exchange, 200, LeaderboardWireCodec.encodeSubmissionResponse(outcome.value).toByteArray())
                    is LeaderboardService.Outcome.Refused ->
                        respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(outcome.envelope)))
                }
            }
            is LeaderboardWireCodec.DecodeOutcome.Refused ->
                respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(decoded.envelope)))
        }
    }

    private fun handleBoard(exchange: HttpExchange) {
        val query = exchange.requestURI.query ?: ""
        val params = query.split('&').filter { it.isNotEmpty() }.associate {
            val index = it.indexOf('=')
            if (index < 0) it to "" else it.substring(0, index) to it.substring(index + 1)
        }
        val gameType = params["gameType"]?.let { name -> GameType.entries.firstOrNull { it.name == name } }
        val boardConfiguration = params["boardConfiguration"]
        val rulesVersion = params["rulesVersion"]?.toIntOrNull()
        if (gameType == null || boardConfiguration == null || rulesVersion == null) {
            respond(exchange, 400, errorBytes(notFoundEnvelope()))
            return
        }
        val offset = params["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val response = service.boardPage(gameType, boardConfiguration, rulesVersion, offset)
        respond(exchange, 200, LeaderboardWireCodec.encodeBoardResponse(response).toByteArray())
    }

    private fun handleDeleteGuest(exchange: HttpExchange) {
        val body = readBodyWithinBounds(exchange) ?: return
        val decoded = LeaderboardWireCodec.decodeGuestDeletion(LbJsonParser.parse(body))
        when (decoded) {
            is LeaderboardWireCodec.DecodeOutcome.Decoded -> when (val outcome = service.deleteGuest(decoded.value)) {
                is LeaderboardService.Outcome.Ok -> respond(
                    exchange, 200,
                    LeaderboardWireCodec.encodeGuestDeletionResponse(
                        com.sza.knc.core.leaderboard.LeaderboardDeleteGuestResponse(
                            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                            deleted = true,
                            entriesRemoved = outcome.value
                        )
                    ).toByteArray()
                )
                is LeaderboardService.Outcome.Refused ->
                    respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(outcome.envelope)))
            }
            is LeaderboardWireCodec.DecodeOutcome.Refused ->
                respond(exchange, 400, errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(decoded.envelope)))
        }
    }

    /**
     * Reads a request body only within the byte bound: a body past [ServerConfig.maxSubmissionBytes]
     * is refused with `payload_too_large` and never partially processed (rule 2.2.6).
     */
    private fun readBodyWithinBounds(exchange: HttpExchange): String? {
        val input = exchange.requestBody
        val buffer = ByteArray(config.maxSubmissionBytes + 1)
        var read = 0
        while (true) {
            val count = input.read(buffer, read, buffer.size - read)
            if (count < 0) break
            read += count
            if (read > config.maxSubmissionBytes) {
                respond(
                    exchange, 400,
                    errorBytes(LeaderboardWireCodec.encodeErrorEnvelope(
                        com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope(
                            schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                            code = com.sza.knc.core.leaderboard.LeaderboardRefusalCode.PAYLOAD_TOO_LARGE,
                            detail = "the submission exceeds a payload bound and is never partially read"
                        )
                    ))
                )
                return null
            }
        }
        return String(buffer, 0, read, StandardCharsets.UTF_8)
    }

    private fun respond(exchange: HttpExchange, status: Int, body: ByteArray) {
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    private fun errorBytes(envelopeJson: String): ByteArray = envelopeJson.toByteArray(StandardCharsets.UTF_8)

    private fun errorBytes(envelope: com.sza.knc.core.leaderboard.LbJson.Obj): ByteArray =
        errorBytes(com.sza.knc.core.leaderboard.LbJsonWriter.write(envelope))

    private fun notFoundEnvelope(): com.sza.knc.core.leaderboard.LbJson.Obj =
        LeaderboardWireCodec.encodeErrorEnvelope(
            com.sza.knc.core.leaderboard.LeaderboardErrorEnvelope(
                schemaVersion = LeaderboardWire.SCHEMA_VERSION,
                code = com.sza.knc.core.leaderboard.LeaderboardRefusalCode.SCHEMA_UNSUPPORTED,
                detail = "unknown endpoint"
            )
        )
}
