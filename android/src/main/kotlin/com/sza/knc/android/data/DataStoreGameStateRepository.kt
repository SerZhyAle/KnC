package com.sza.knc.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sza.knc.android.util.KncLogger
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

private val Context.kncGameDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "knc_android_game",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * App-local DataStore repository encoding snapshots via [GameStateSnapshot.toStorage] and
 * [GameStateSnapshot.fromStorage] without reflection or external JSON dependencies.
 */
class DataStoreGameStateRepository(
    private val dataStore: DataStore<Preferences>,
) : GameStateRepository {

    constructor(context: Context) : this(context.applicationContext.kncGameDataStore)

    override suspend fun loadSnapshot(): GameSnapshotLoadResult {
        val preferences = readPreferencesSafely()
        val raw = preferences[KEY_GAME_STATE]
        if (raw.isNullOrBlank()) return GameSnapshotLoadResult.Missing

        val snapshot = GameStateSnapshot.fromStorage(raw)
            ?: return GameSnapshotLoadResult.Corrupted("Unsupported or malformed saved game snapshot.")
        if (!hasValidStructure(snapshot)) {
            return GameSnapshotLoadResult.Corrupted("Saved game snapshot failed integrity checks.")
        }
        return try {
            snapshot.toLevelState()
            GameSnapshotLoadResult.Valid(snapshot)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: RuntimeException) {
            KncLogger.w(TAG, "Saved game snapshot failed state validation", exception)
            GameSnapshotLoadResult.Corrupted(exception.message ?: "Invalid saved game snapshot.")
        }
    }

    override suspend fun saveSnapshot(snapshot: GameStateSnapshot) {
        dataStore.edit { preferences ->
            preferences[KEY_GAME_STATE] = snapshot.toStorage()
        }
    }

    override suspend fun clearSnapshot() {
        dataStore.edit { preferences ->
            preferences.remove(KEY_GAME_STATE)
        }
    }

    override suspend fun loadMode(): GameMode {
        val preferences = readPreferencesSafely()
        return GameMode.fromStorageName(preferences[KEY_GAME_MODE])
    }

    override suspend fun saveMode(mode: GameMode) {
        dataStore.edit { preferences ->
            preferences[KEY_GAME_MODE] = mode.name
        }
    }

    override suspend fun loadPreferredGameType(): GameType {
        val preferences = readPreferencesSafely()
        val storedName = preferences[KEY_GAME_TYPE]
        return GameType.entries.firstOrNull { it.name == storedName } ?: GameType.SQUARE_GROWING
    }

    override suspend fun savePreferredGameType(gameType: GameType) {
        dataStore.edit { preferences ->
            preferences[KEY_GAME_TYPE] = gameType.name
        }
    }

    override suspend fun loadPersonalRecords(): PersonalRecordsLoadResult {
        val preferences = readPreferencesSafely()
        return PersonalRecordsStore.fromStorage(preferences[KEY_PERSONAL_RECORDS])
    }

    override suspend fun savePersonalRecords(records: PersonalRecordsStore) {
        dataStore.edit { preferences ->
            preferences[KEY_PERSONAL_RECORDS] = records.toStorage()
        }
    }

    override suspend fun clearPersonalRecords() {
        dataStore.edit { preferences ->
            preferences.remove(KEY_PERSONAL_RECORDS)
        }
    }

    private suspend fun readPreferencesSafely(): Preferences = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                KncLogger.w(TAG, "Failed to read DataStore preferences", exception)
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .first()

    private fun hasValidStructure(snapshot: GameStateSnapshot): Boolean {
        val stats = snapshot.stats
        return snapshot.level >= 1 &&
            snapshot.level == snapshot.config.levelNumber &&
            snapshot.board.width == snapshot.config.width &&
            snapshot.board.height == snapshot.config.height &&
            stats.turns >= 0 &&
            stats.wallPushes >= 0 &&
            stats.levelsCompleted >= 0 &&
            stats.survivalStreak >= 0 &&
            stats.score >= 0 &&
            stats.highScore >= 0
    }

    companion object {
        private const val TAG = "DataStoreGameRepo"
        internal val KEY_GAME_STATE = stringPreferencesKey("knc_game_state")
        internal val KEY_GAME_MODE = stringPreferencesKey("knc_game_mode")
        internal val KEY_GAME_TYPE = stringPreferencesKey("knc_game_type")
        internal val KEY_PERSONAL_RECORDS = stringPreferencesKey("knc_personal_records")
    }
}
