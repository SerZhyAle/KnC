package com.sza.knc.web

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameLevelProgression
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeWebKeyValueStore(
    private val rejectKeyPrefix: String? = null,
) : WebKeyValueStore {
    val map = mutableMapOf<String, String>()

    override fun get(key: String): String? = map[key]

    override fun set(key: String, value: String): Boolean {
        if (rejectKeyPrefix != null && key.startsWith(rejectKeyPrefix)) return false
        map[key] = value
        return true
    }

    override fun remove(key: String): Boolean {
        map.remove(key)
        return true
    }
}

class WebStateStoreTest {
    private val stamp = BuildStamp(
        appVersion = "26.1204.0000",
        rulesVersion = 1,
        contentVersion = 1,
        contentManifestHash = "a".repeat(64),
    )

    @Test
    fun saveAndLoadRoundTripsSnapshotModeBoardTypeAndVersionStamps() {
        val kv = FakeWebKeyValueStore()
        var now = 1_700_000_000_000L
        val store = WebStateStore(kv) { now }
        val levelState = GameBoardGenerator().createInitialState(
            GameLevelProgression.configFor(GameType.ROUND_FIXED, levelNumber = 2, seed = 77L),
        )
        val state = WebGameState(
            levelState = levelState,
            mode = GameMode.CONTRAST,
            buildStamp = stamp,
        )

        store.save(state)
        assertEquals(stamp.appVersion, kv.get(WebStateStore.KEY_APP_VERSION))
        assertEquals("1", kv.get(WebStateStore.KEY_RULES_VERSION))
        assertEquals("1", kv.get(WebStateStore.KEY_CONTENT_VERSION))
        assertEquals(stamp.contentManifestHash, kv.get(WebStateStore.KEY_CONTENT_HASH))

        val restored = store.load()
        assertIs<WebNotice.None>(restored.notice)
        assertEquals(GameMode.CONTRAST, restored.mode)
        assertEquals(GameType.ROUND_FIXED, restored.gameType)
        assertNotNull(restored.snapshot)
        assertEquals(2, restored.snapshot!!.level)
    }

    @Test
    fun corruptSnapshotIsBackedUpAndFailingBackupPreservesOriginal() {
        val kv = FakeWebKeyValueStore()
        kv.set(WebStateStore.KEY_SNAPSHOT, "corrupt-data")
        val store = WebStateStore(kv) { 555L }

        val restored = store.load()
        val notice = assertIs<WebNotice.StorageReset>(restored.notice)
        assertEquals("${WebStateStore.KEY_UNREADABLE_PREFIX}555", notice.backupKey)
        assertEquals("corrupt-data", kv.get(notice.backupKey))
        assertNull(kv.get(WebStateStore.KEY_SNAPSHOT))
        assertEquals(1, store.unreadableBackupsCount())

        val failingKv = FakeWebKeyValueStore(rejectKeyPrefix = WebStateStore.KEY_UNREADABLE_PREFIX)
        failingKv.set(WebStateStore.KEY_SNAPSHOT, "precious-corrupt-data")
        val failingStore = WebStateStore(failingKv) { 999L }
        val failedRestore = failingStore.load()
        assertIs<WebNotice.StorageBackupFailed>(failedRestore.notice)

        val freshLevel = GameBoardGenerator().createInitialState(
            GameLevelProgression.configFor(GameType.SQUARE_GROWING, levelNumber = 1, seed = 11L),
        )
        failingStore.save(WebGameState(freshLevel, GameMode.CLASSIC, stamp))
        assertEquals("precious-corrupt-data", failingKv.get(WebStateStore.KEY_SNAPSHOT))
    }

    @Test
    fun soundIsOnUntilTurnedOffAndTheChoiceIsKept() {
        val kv = FakeWebKeyValueStore()
        assertTrue(WebStateStore(kv).loadSoundEnabled())

        WebStateStore(kv).saveSoundEnabled(false)
        assertFalse(WebStateStore(kv).loadSoundEnabled())

        WebStateStore(kv).saveSoundEnabled(true)
        assertTrue(WebStateStore(kv).loadSoundEnabled())
    }

    @Test
    fun siteLocaleReadsSzaLangAndMapsUaToUkWithoutWriting() {
        val kv = FakeWebKeyValueStore()
        val store = WebStateStore(kv)
        assertNull(store.loadSiteLocale())

        kv.set(WebStateStore.KEY_SITE_LOCALE, "ua")
        assertEquals("uk", store.loadSiteLocale())

        kv.set(WebStateStore.KEY_SITE_LOCALE, "ru")
        assertEquals("ru", store.loadSiteLocale())

        store.saveLocaleOverride("de")
        assertEquals("de", store.loadLocaleOverride())
        assertEquals("ru", kv.get(WebStateStore.KEY_SITE_LOCALE))
    }
}
