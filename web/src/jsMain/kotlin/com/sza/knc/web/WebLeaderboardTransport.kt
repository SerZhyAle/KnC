package com.sza.knc.web

import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import com.sza.knc.core.leaderboard.LeaderboardGuestStorage
import com.sza.knc.core.leaderboard.LeaderboardHttpRequest
import com.sza.knc.core.leaderboard.LeaderboardHttpResult
import com.sza.knc.core.leaderboard.LeaderboardHttpTransport
import kotlinx.browser.window
import org.w3c.fetch.RequestInit

/**
 * Browser HTTP transport using `window.fetch` without external HTTP libraries.
 * Uses request outcome rather than `navigator.onLine` alone so unavailable services fall back cleanly.
 */
class WebLeaderboardTransport(
    private val baseUrl: String,
    private val log: WebSessionLog? = null,
) : LeaderboardHttpTransport {

    override fun send(request: LeaderboardHttpRequest, onResult: (LeaderboardHttpResult) -> Unit) {
        val trimmedBase = baseUrl.trimEnd('/')
        if (trimmedBase.isBlank()) {
            onResult(LeaderboardHttpResult.Unavailable("leaderboard endpoint is not configured"))
            return
        }
        val url = "$trimmedBase${request.pathWithQuery}"
        val headers: dynamic = js("({})")
        headers["Accept"] = "application/json"
        if (request.body != null) {
            headers["Content-Type"] = "application/json; charset=utf-8"
        }
        val init = if (request.body != null) {
            RequestInit(method = request.method, headers = headers, body = request.body)
        } else {
            RequestInit(method = request.method, headers = headers)
        }
        window.fetch(url, init).then(
            onFulfilled = { response ->
                response.text().then(
                    onFulfilled = { body ->
                        onResult(LeaderboardHttpResult.Response(statusCode = response.status.toInt(), body = body))
                    },
                    onRejected = { err ->
                        log?.append("Leaderboard read failed (${request.method} ${request.pathWithQuery})")
                        onResult(LeaderboardHttpResult.Unavailable(err.message ?: "response unreadable"))
                    },
                )
            },
            onRejected = { err ->
                log?.append("Leaderboard unavailable (${request.method} ${request.pathWithQuery})")
                onResult(LeaderboardHttpResult.Unavailable(err.message ?: "network unavailable"))
            },
        )
    }
}

/** Browser guest storage backed by [WebStateStore] localStorage keys. */
class WebLeaderboardGuestStore(
    private val store: WebStateStore,
) : LeaderboardGuestStorage {
    override fun loadGuest(): LeaderboardGuestIdentity? = store.loadLeaderboardGuest()

    override fun saveGuest(identity: LeaderboardGuestIdentity) {
        store.saveLeaderboardGuest(identity)
    }

    override fun clearGuest() {
        store.clearLeaderboardGuest()
    }
}
