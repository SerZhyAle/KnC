package com.sza.knc.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebOfflineSupportTest {
    @Test
    fun secureOriginAllowsHttpsAndLoopbackOnly() {
        assertTrue(WebOfflineSupport.isSecureOriginForServiceWorker("https:", "knc.sza.od.ua"))
        assertTrue(WebOfflineSupport.isSecureOriginForServiceWorker("http:", "localhost"))
        assertTrue(WebOfflineSupport.isSecureOriginForServiceWorker("http:", "127.0.0.1"))
        assertTrue(WebOfflineSupport.isSecureOriginForServiceWorker("http:", "[::1]"))
        assertFalse(WebOfflineSupport.isSecureOriginForServiceWorker("http:", "example.com"))
        assertFalse(WebOfflineSupport.isSecureOriginForServiceWorker("file:", ""))
    }

    @Test
    fun offlineLinkGuardBlocksExternalLinksOnlyWhenOffline() {
        var online = false
        val support = WebOfflineSupport(
            onUpdateReady = {},
            isOnlineProvider = { online },
        )
        assertTrue(support.isOfflineLinkBlocked("https://knc.sza.od.ua/privacy/"))
        assertTrue(support.isOfflineLinkBlocked("/guide/"))
        assertFalse(support.isOfflineLinkBlocked(""))
        assertFalse(support.isOfflineLinkBlocked(null))

        online = true
        assertFalse(support.isOfflineLinkBlocked("https://knc.sza.od.ua/privacy/"))
    }

    @Test
    fun waitingWorkerTriggersUpdateReadyAndSkipWaiting() {
        var readyCount = 0
        var postedType: String? = null
        val fakeWorker = js("({})")
        fakeWorker.postMessage = { msg: dynamic -> postedType = msg.type as? String }

        val fakeRegistration = js("({})")
        fakeRegistration.waiting = fakeWorker
        fakeRegistration.addEventListener = { _: String, _: () -> Unit -> }

        val support = WebOfflineSupport(onUpdateReady = { readyCount++ })
        support.handleRegistration(fakeRegistration, js("({ controller: {} })"))

        assertEquals(1, readyCount)
        support.applyUpdate()
        assertEquals("SKIP_WAITING", postedType)
    }

    @Test
    fun updateFoundTriggersReadyWhenInstalledWithActiveController() {
        var readyCount = 0
        var updateFoundHandler: (() -> Unit)? = null
        var stateChangeHandler: (() -> Unit)? = null

        val fakeInstalling = js("({ state: 'installing' })")
        fakeInstalling.addEventListener = { event: String, cb: () -> Unit ->
            if (event == "statechange") stateChangeHandler = cb
        }

        val fakeRegistration = js("({ waiting: null })")
        fakeRegistration.installing = fakeInstalling
        fakeRegistration.addEventListener = { event: String, cb: () -> Unit ->
            if (event == "updatefound") updateFoundHandler = cb
        }

        val support = WebOfflineSupport(onUpdateReady = { readyCount++ })
        support.handleRegistration(fakeRegistration, js("({ controller: {} })"))

        assertEquals(0, readyCount)
        updateFoundHandler?.invoke()
        assertEquals(0, readyCount)
        fakeInstalling.state = "installed"
        stateChangeHandler?.invoke()
        assertEquals(1, readyCount)
    }

    @Test
    fun applyUpdateWithoutWaitingWorkerReloadsOnce() {
        var reloads = 0
        val support = WebOfflineSupport(
            onUpdateReady = {},
            reloadPage = { reloads++ },
        )
        support.applyUpdate()
        support.applyUpdate()
        assertEquals(1, reloads)
    }

    @Test
    fun updateAndOfflineStringsExistInAllWebLocales() {
        val keys = listOf(
            "update_ready_notice",
            "action_reload",
            "help_update_notice",
            "status_offline_link",
        )
        for (locale in listOf("en", "ru", "uk")) {
            val strings = WebStrings(locale)
            for (key in keys) {
                val value = strings[key]
                assertTrue(value.isNotBlank() && value != key, "Missing $key for locale $locale")
            }
        }
    }
}
