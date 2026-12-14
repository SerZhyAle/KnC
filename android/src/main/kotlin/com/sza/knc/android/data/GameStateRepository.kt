package com.sza.knc.android.data

import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore

sealed interface GameSnapshotLoadResult {
    data object Missing : GameSnapshotLoadResult
    data class Valid(val snapshot: GameStateSnapshot) : GameSnapshotLoadResult
    data class Corrupted(val reason: String) : GameSnapshotLoadResult
}

interface GameStateRepository {
    suspend fun loadSnapshot(): GameSnapshotLoadResult
    suspend fun saveSnapshot(snapshot: GameStateSnapshot)
    suspend fun clearSnapshot()
    suspend fun loadMode(): GameMode
    suspend fun saveMode(mode: GameMode)
    suspend fun loadPreferredGameType(): GameType
    suspend fun savePreferredGameType(gameType: GameType)
    suspend fun loadPersonalRecords(): PersonalRecordsLoadResult = PersonalRecordsLoadResult.Missing
    suspend fun savePersonalRecords(records: PersonalRecordsStore) {}
    suspend fun clearPersonalRecords() {}
}
