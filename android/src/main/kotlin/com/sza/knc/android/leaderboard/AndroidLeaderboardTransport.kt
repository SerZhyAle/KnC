package com.sza.knc.android.leaderboard

import android.content.Context
import android.content.SharedPreferences
import com.sza.knc.android.util.KncLogger
import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import com.sza.knc.core.leaderboard.LeaderboardGuestStorage
import com.sza.knc.core.leaderboard.LeaderboardHttpRequest
import com.sza.knc.core.leaderboard.LeaderboardHttpResult
import com.sza.knc.core.leaderboard.LeaderboardHttpTransport
import com.sza.knc.core.leaderboard.LeaderboardWire
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android HTTP transport using JDK [HttpURLConnection] without external HTTP client dependencies.
 * Never opens a socket when [baseUrl] is blank.
 */
class AndroidLeaderboardTransport(
    private val baseUrl: String,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val callbackDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : LeaderboardHttpTransport {

    override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
        val trimmedBase = baseUrl.trimEnd('/')
        if (trimmedBase.isBlank()) {
            onResult(LeaderboardHttpResult.Unavailable("leaderboard endpoint is not configured"))
            return
        }
        scope.launch {
            val result = withContext(ioDispatcher) {
                executeSync(trimmedBase, request)
            }
            withContext(callbackDispatcher) {
                onResult(result)
            }
        }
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
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            KncLogger.w(TAG, "Leaderboard request failed (${request.method} ${request.pathWithQuery}): ${exception.javaClass.simpleName}")
            LeaderboardHttpResult.Unavailable("network unavailable")
        } catch (exception: SecurityException) {
            KncLogger.w(TAG, "Leaderboard request blocked by permissions: ${exception.javaClass.simpleName}")
            LeaderboardHttpResult.Unavailable("network permission unavailable")
        } catch (exception: RuntimeException) {
            KncLogger.w(TAG, "Leaderboard request error: ${exception.javaClass.simpleName}")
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
        const val TAG = "AndroidLbTransport"
        const val CONNECT_TIMEOUT_MS = 5000
        const val READ_TIMEOUT_MS = 8000
    }
}

/** App-private SharedPreferences guest identity store for KNC_A (no backup, no personal data). */
class AndroidLeaderboardGuestStore(context: Context) : LeaderboardGuestStorage {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun loadGuest(): LeaderboardGuestIdentity? {
        val guestId = prefs.getString(KEY_GUEST_CREDENTIAL, null)?.takeIf { it.isNotBlank() } ?: return null
        val pseudonym = prefs.getString(KEY_PSEUDONYM, null)?.takeIf { it.isNotBlank() } ?: return null
        return LeaderboardGuestIdentity(guestToken = guestId, pseudonym = pseudonym)
    }

    override fun saveGuest(identity: LeaderboardGuestIdentity) {
        prefs.edit()
            .putString(KEY_GUEST_CREDENTIAL, identity.guestToken)
            .putString(KEY_PSEUDONYM, identity.pseudonym)
            .apply()
    }

    override fun clearGuest() {
        prefs.edit()
            .remove(KEY_GUEST_CREDENTIAL)
            .remove(KEY_PSEUDONYM)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "knc_android_leaderboard"
        const val KEY_GUEST_CREDENTIAL = "guest_credential"
        const val KEY_PSEUDONYM = "guest_pseudonym"
    }
}
