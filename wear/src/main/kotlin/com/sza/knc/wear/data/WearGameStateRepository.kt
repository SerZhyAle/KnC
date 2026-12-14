package com.sza.knc.wear.data

import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStateSnapshot
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsLoadResult
import com.sza.knc.core.game.PersonalRecordsStore

sealed interface WearGameSnapshotLoadResult {
    data object Missing : WearGameSnapshotLoadResult
    data class Valid(val snapshot: GameStateSnapshot) : WearGameSnapshotLoadResult
    data class Corrupted(val reason: String) : WearGameSnapshotLoadResult
}

interface WearGameStateRepository {
    suspend fun loadSnapshot(): WearGameSnapshotLoadResult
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
