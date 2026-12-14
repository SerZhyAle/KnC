package com.sza.knc.wear.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.wear.util.WearKncLogger
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

private val Context.kncWearGameDataStore: DataStore<Preferences> by preferencesDataStore(name = "knc_wear_game")

/**
 * App-local DataStore repository encoding snapshots via [GameStateSnapshot.toStorage] and
 * [GameStateSnapshot.fromStorage] without phone dependency or reflection.
 */
class DataStoreWearGameStateRepository(
    private val dataStore: DataStore<Preferences>,
) : WearGameStateRepository {

    constructor(context: Context) : this(context.applicationContext.kncWearGameDataStore)

    override suspend fun loadSnapshot(): WearGameSnapshotLoadResult {
        val preferences = readPreferencesSafely()
        val raw = preferences[KEY_GAME_STATE]
        if (raw.isNullOrBlank()) return WearGameSnapshotLoadResult.Missing

        val snapshot = GameStateSnapshot.fromStorage(raw)
            ?: return WearGameSnapshotLoadResult.Corrupted("Unsupported or malformed saved game snapshot.")
        return try {
            snapshot.toLevelState()
            WearGameSnapshotLoadResult.Valid(snapshot)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: RuntimeException) {
            WearKncLogger.w(TAG, "Saved wear game snapshot failed state validation", exception)
            WearGameSnapshotLoadResult.Corrupted(exception.message ?: "Invalid saved game snapshot.")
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
        return GameType.entries.firstOrNull { it.name == storedName } ?: GameType.ROUND_FIXED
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
                WearKncLogger.w(TAG, "Failed to read Wear DataStore preferences", exception)
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .first()

    companion object {
        private const val TAG = "DataStoreWearRepo"
        private val KEY_GAME_STATE = stringPreferencesKey("knc_wear_game_state")
        private val KEY_GAME_MODE = stringPreferencesKey("knc_wear_game_mode")
        private val KEY_GAME_TYPE = stringPreferencesKey("knc_wear_game_type")
        private val KEY_PERSONAL_RECORDS = stringPreferencesKey("knc_wear_personal_records")
    }
}
