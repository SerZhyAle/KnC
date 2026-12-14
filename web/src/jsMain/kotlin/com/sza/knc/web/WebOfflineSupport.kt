package com.sza.knc.web

import kotlinx.browser.window

/**
 * Registers the generated `./sw.js` service worker for offline browser play, listens for
 * background release updates without interrupting the active game, and guards external links
 * while offline.
 *
 * In private browsing windows or browsers that disallow service workers, registration fails
 * silently and the game continues online with no error banners.
 */
class WebOfflineSupport(
    private val onUpdateReady: () -> Unit,
    private val log: (String) -> Unit = {},
    private val isOnlineProvider: () -> Boolean = { window.navigator.onLine },
    private val reloadPage: () -> Unit = { window.location.reload() },
) {
    private var waitingWorker: dynamic = null
    private var registrationRef: dynamic = null
    private var reloading: Boolean = false
    private var attached: Boolean = false

    fun isOnline(): Boolean = runCatching { isOnlineProvider() }.getOrDefault(true)

    fun isOfflineLinkBlocked(href: String?): Boolean {
        if (href.isNullOrBlank()) return false
        return !isOnline()
    }

    fun attach() {
        if (attached) return
        attached = true
        if (!isServiceWorkerSupported()) {
            log("Offline cache unavailable in this browser context; continuing online.")
            return
        }
        val sw = window.navigator.asDynamic().serviceWorker
        sw.addEventListener("controllerchange", {
            if (!reloading) {
                reloading = true
                reloadPage()
            }
        })
        window.addEventListener("online", {
            val reg = registrationRef
            if (reg != null) {
                runCatching { reg.update() }
            }
        })
        try {
            val promise: dynamic = sw.register("./sw.js")
            promise.then(
                { registration: dynamic ->
                    registrationRef = registration
                    handleRegistration(registration, sw)
                },
                { error: dynamic ->
                    log("Offline cache skipped: ${error?.message ?: error}")
                },
            )
        } catch (t: Throwable) {
            log("Offline cache skipped: ${t.message ?: t}")
        }
    }

    internal fun handleRegistration(registration: dynamic, swContainer: dynamic) {
        if (registration == null) return
        if (registration.waiting != null) {
            markUpdateReady(registration.waiting)
        }
        registration.addEventListener("updatefound", {
            val installing = registration.installing
            if (installing != null) {
                installing.addEventListener("statechange", {
                    val state = installing.state as? String
                    val hasController = swContainer?.controller != null
                    if (state == "installed" && hasController) {
                        markUpdateReady(registration.waiting ?: installing)
                    }
                })
            }
        })
    }

    internal fun markUpdateReady(worker: dynamic) {
        waitingWorker = worker
        log("Web update ready in background.")
        onUpdateReady()
    }

    fun applyUpdate() {
        val worker = waitingWorker
        if (worker != null) {
            val msg = js("({ type: 'SKIP_WAITING' })")
            runCatching { worker.postMessage(msg) }
                .onFailure {
                    if (!reloading) {
                        reloading = true
                        reloadPage()
                    }
                }
        } else if (!reloading) {
            reloading = true
            reloadPage()
        }
    }

    companion object {
        internal fun isSecureOriginForServiceWorker(protocol: String, hostname: String): Boolean {
            if (protocol == "https:") return true
            return hostname == "localhost" || hostname == "127.0.0.1" || hostname == "[::1]"
        }

        private fun isServiceWorkerSupported(): Boolean {
            val hasSw = js("'serviceWorker' in navigator") as? Boolean ?: false
            if (!hasSw) return false
            return isSecureOriginForServiceWorker(window.location.protocol, window.location.hostname)
        }
    }
}
