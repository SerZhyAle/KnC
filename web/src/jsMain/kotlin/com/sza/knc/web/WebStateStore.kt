package com.sza.knc.web

import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import kotlin.js.Date
import org.w3c.dom.Storage

/** Minimal synchronous key-value storage abstraction for browser persistence and JS tests. */
interface WebKeyValueStore {
    fun get(key: String): String?
    fun set(key: String, value: String): Boolean
    fun remove(key: String): Boolean
}

/** [WebKeyValueStore] backed by `window.localStorage`; handles SecurityError and QuotaExceededError safely. */
class BrowserLocalStorageStore(
    private val storage: Storage,
    private val onError: (String) -> Unit = {},
) : WebKeyValueStore {
    override fun get(key: String): String? = try {
        storage.getItem(key)
    } catch (error: Throwable) {
        onError("localStorage get($key) failed: ${error.message ?: "unavailable"}")
        null
    }

    override fun set(key: String, value: String): Boolean = try {
        storage.setItem(key, value)
        true
    } catch (error: Throwable) {
        onError("localStorage set($key) failed: ${error.message ?: "unavailable"}")
        false
    }

    override fun remove(key: String): Boolean = try {
        storage.removeItem(key)
        true
    } catch (error: Throwable) {
        onError("localStorage remove($key) failed: ${error.message ?: "unavailable"}")
        false
    }
}

/**
 * Local browser persistence over `knc.web.v1.*` keys. Reuses [GameStateSnapshot] storage format
 * and preserves unreadable snapshots when a backup write cannot complete.
 */
class WebStateStore(
    private val kv: WebKeyValueStore,
    private val clock: () -> Long = { Date.now().toLong() },
) {
    private var preserveUnreadableSnapshot = false

    fun load(): WebSessionRestore {
        val mode = GameMode.fromStorageName(kv.get(KEY_MODE))
        val storedGameType = parseGameType(kv.get(KEY_GAME_TYPE)) ?: GameType.SQUARE_GROWING
        val (records, recordsNotice) = when (val recordsLoad = PersonalRecordsStore.fromStorage(kv.get(KEY_PERSONAL_RECORDS))) {
            PersonalRecordsLoadResult.Missing -> PersonalRecordsStore() to WebNotice.None
            is PersonalRecordsLoadResult.Valid -> recordsLoad.store to WebNotice.None
            is PersonalRecordsLoadResult.Corrupted -> {
                kv.remove(KEY_PERSONAL_RECORDS)
                PersonalRecordsStore() to WebNotice.RecordsReset
            }
        }
        val rawSnapshot = kv.get(KEY_SNAPSHOT)
        if (rawSnapshot.isNullOrBlank()) {
            return WebSessionRestore(
                snapshot = null,
                mode = mode,
                gameType = storedGameType,
                notice = recordsNotice,
                personalRecords = records,
            )
        }
        val decoded = GameStateSnapshot.fromStorage(rawSnapshot)
        if (decoded != null) {
            return WebSessionRestore(
                snapshot = decoded,
                mode = mode,
                gameType = decoded.config.gameType,
                notice = recordsNotice,
                personalRecords = records,
            )
        }

        val backupKey = "$KEY_UNREADABLE_PREFIX${clock()}"
        return if (kv.set(backupKey, rawSnapshot)) {
            val nextBackups = unreadableBackupsCount() + 1
            kv.set(KEY_UNREADABLE_COUNT, nextBackups.toString())
            kv.remove(KEY_SNAPSHOT)
            preserveUnreadableSnapshot = false
            WebSessionRestore(
                snapshot = null,
                mode = mode,
                gameType = storedGameType,
                notice = WebNotice.StorageReset(backupKey),
                personalRecords = records,
            )
        } else {
            preserveUnreadableSnapshot = true
            WebSessionRestore(
                snapshot = null,
                mode = mode,
                gameType = storedGameType,
                notice = WebNotice.StorageBackupFailed,
                personalRecords = records,
            )
        }
    }

    fun save(state: WebGameState) {
        kv.set(KEY_MODE, state.mode.name)
        kv.set(KEY_GAME_TYPE, state.gameType.name)
        kv.set(KEY_PERSONAL_RECORDS, state.personalRecords.toStorage())
        if (preserveUnreadableSnapshot) return

        val snapshot = GameStateSnapshot.fromLevelState(
            state = state.levelState,
            customBoard = state.customBoard,
            updatedAtEpochMillis = clock(),
            rulesVersion = state.buildStamp.rulesVersion,
            contentVersion = state.buildStamp.contentVersion,
        )
        kv.set(KEY_SNAPSHOT, snapshot.toStorage())
        kv.set(KEY_APP_VERSION, state.buildStamp.appVersion)
        kv.set(KEY_RULES_VERSION, state.buildStamp.rulesVersion.toString())
        kv.set(KEY_CONTENT_VERSION, state.buildStamp.contentVersion.toString())
        kv.set(KEY_CONTENT_HASH, state.buildStamp.contentManifestHash)
    }

    fun loadLocaleOverride(): String? = kv.get(KEY_LOCALE)?.takeIf { it.isNotBlank() }

    fun loadSiteLocale(): String? {
        val raw = kv.get(KEY_SITE_LOCALE)?.trim()?.lowercase() ?: return null
        if (raw.isEmpty()) return null
        return if (raw == "ua") "uk" else raw
    }

    fun saveLocaleOverride(locale: String) {
        kv.set(KEY_LOCALE, locale)
    }

    fun loadSoundEnabled(): Boolean = kv.get(KEY_SOUND)?.toBooleanStrictOrNull() ?: true

    fun saveSoundEnabled(enabled: Boolean) {
        kv.set(KEY_SOUND, enabled.toString())
    }

    fun loadLeaderboardGuest(): LeaderboardGuestIdentity? {
        val guestId = kv.get(KEY_LB_GUEST)?.takeIf { it.isNotBlank() } ?: return null
        val pseudonym = kv.get(KEY_LB_PSEUDONYM)?.takeIf { it.isNotBlank() } ?: return null
        return LeaderboardGuestIdentity(guestToken = guestId, pseudonym = pseudonym)
    }

    fun saveLeaderboardGuest(identity: LeaderboardGuestIdentity) {
        kv.set(KEY_LB_GUEST, identity.guestToken)
        kv.set(KEY_LB_PSEUDONYM, identity.pseudonym)
    }

    fun clearLeaderboardGuest() {
        kv.remove(KEY_LB_GUEST)
        kv.remove(KEY_LB_PSEUDONYM)
    }

    fun savedGamesCount(): Int = if (kv.get(KEY_SNAPSHOT).isNullOrBlank()) 0 else 1

    fun unreadableBackupsCount(): Int = kv.get(KEY_UNREADABLE_COUNT)?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    private fun parseGameType(raw: String?): GameType? =
        GameType.entries.firstOrNull { it.name == raw }

    companion object {
        const val KEY_SNAPSHOT = "knc.web.v1.snapshot"
        const val KEY_PERSONAL_RECORDS = "knc.web.v1.personal_records"
        const val KEY_MODE = "knc.web.v1.mode"
        const val KEY_GAME_TYPE = "knc.web.v1.gameType"
        const val KEY_APP_VERSION = "knc.web.v1.appVersion"
        const val KEY_RULES_VERSION = "knc.web.v1.rulesVersion"
        const val KEY_CONTENT_VERSION = "knc.web.v1.contentVersion"
        const val KEY_CONTENT_HASH = "knc.web.v1.contentHash"
        const val KEY_LOCALE = "knc.web.v1.locale"
        const val KEY_SOUND = "knc.web.v1.sound"
        const val KEY_SITE_LOCALE = "sza-lang"
        const val KEY_UNREADABLE_COUNT = "knc.web.v1.unreadableBackups"
        const val KEY_UNREADABLE_PREFIX = "knc.web.v1.unreadable."
        const val KEY_LB_GUEST = "knc.web.v1.lbGuest"
        const val KEY_LB_PSEUDONYM = "knc.web.v1.lbPseudonym"
    }
}
