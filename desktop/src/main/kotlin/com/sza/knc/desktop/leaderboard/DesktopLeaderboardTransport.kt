package com.sza.knc.desktop.leaderboard

import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import com.sza.knc.core.leaderboard.LeaderboardGuestStorage
import com.sza.knc.core.leaderboard.LeaderboardHttpRequest
import com.sza.knc.core.leaderboard.LeaderboardHttpResult
import com.sza.knc.core.leaderboard.LeaderboardHttpTransport
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.desktop.DesktopLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.swing.SwingUtilities

/**
 * Windows desktop HTTP transport backed by JDK [HttpURLConnection] on a single daemon executor.
 * Never opens a socket when [baseUrl] is blank.
 */
class DesktopLeaderboardTransport(
    private val baseUrl: String,
    private val dispatchToUi: (() -> Unit) -> Unit = { SwingUtilities.invokeLater(it) },
) : LeaderboardHttpTransport, AutoCloseable {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "knc-desktop-leaderboard").apply { isDaemon = true }
    }

    override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
        val trimmedBase = baseUrl.trimEnd('/')
        if (trimmedBase.isBlank()) {
            onResult(LeaderboardHttpResult.Unavailable("leaderboard endpoint is not configured"))
            return
        }
        executor.execute {
            val result = executeSync(trimmedBase, request)
            dispatchToUi { onResult(result) }
        }
    }

    override fun close() {
        executor.shutdown()
    }

    private fun executeSync(trimmedBase: String, request: LeaderboardHttpRequest): LeaderboardHttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL("$trimmedBase${request.pathWithQuery}")
            val requestBody = request.body
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = request.method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                if (requestBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (requestBody != null) {
                val payload = requestBody.toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..399) connection.inputStream else connection.errorStream
            val body = if (stream != null) readBoundedUtf8(stream) else ""
            LeaderboardHttpResult.Response(statusCode = statusCode, body = body)
        } catch (exception: IOException) {
            DesktopLog.warn("Leaderboard request failed (${request.method} ${request.pathWithQuery})", exception)
            LeaderboardHttpResult.Unavailable("network unavailable")
        } catch (exception: SecurityException) {
            DesktopLog.warn("Leaderboard request blocked", exception)
            LeaderboardHttpResult.Unavailable("network access blocked")
        } catch (exception: RuntimeException) {
            DesktopLog.warn("Leaderboard request error", exception)
            LeaderboardHttpResult.Unavailable("request failed")
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedUtf8(stream: InputStream): String = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (total <= LeaderboardWire.MAX_SUBMISSION_BYTES) {
            val read = input.read(buffer)
            if (read < 0) break
            val remaining = LeaderboardWire.MAX_SUBMISSION_BYTES - total
            val toWrite = minOf(read, remaining)
            out.write(buffer, 0, toWrite)
            total += read
        }
        out.toString(StandardCharsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5000
        const val READ_TIMEOUT_MS = 8000
    }
}

/** Guest identity adapter backed by [com.sza.knc.desktop.game.DesktopSavedState] persistence. */
class DesktopLeaderboardGuestStore(
    private val read: () -> LeaderboardGuestIdentity?,
    private val write: (LeaderboardGuestIdentity?) -> Unit,
) : LeaderboardGuestStorage {
    override fun loadGuest(): LeaderboardGuestIdentity? = read()

    override fun saveGuest(identity: LeaderboardGuestIdentity) {
        write(identity)
    }

    override fun clearGuest() {
        write(null)
    }
}
