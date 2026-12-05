package com.sza.knc.android.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.sza.knc.android.BuildConfig
import com.sza.knc.android.data.DataStoreGameStateRepository
import com.sza.knc.android.data.GameStateRepository
import com.sza.knc.android.leaderboard.AndroidLeaderboardGuestStore
import com.sza.knc.android.leaderboard.AndroidLeaderboardTransport
import com.sza.knc.android.ui.game.GameViewModel
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.CoreBuildInfo
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual application dependency container for KNC_A.
 * Verifies build-time version and content manifest parity before exposing shared core services.
 */
class KncAppContainer(context: Context) {

    init {
        check(BuildConfig.CONTENT_MANIFEST_HASH == ContentBuildInfo.CONTENT_MANIFEST_HASH) {
            "Content manifest hash mismatch between BuildConfig and ContentBuildInfo."
        }
        check(BuildConfig.RULES_VERSION == CoreBuildInfo.RULES_VERSION) {
            "Rules version mismatch between BuildConfig and CoreBuildInfo."
        }
        check(BuildConfig.CONTENT_VERSION == ContentBuildInfo.CONTENT_VERSION) {
            "Content version mismatch between BuildConfig and ContentBuildInfo."
        }
    }

    val buildStamp: BuildStamp = BuildStamp(
        appVersion = BuildConfig.VERSION_NAME,
        rulesVersion = BuildConfig.RULES_VERSION,
        contentVersion = BuildConfig.CONTENT_VERSION,
        contentManifestHash = BuildConfig.CONTENT_MANIFEST_HASH,
    )

    val boardGenerator: GameBoardGenerator = GameBoardGenerator()
    val rulesEngine: GameRulesEngine = GameRulesEngine()
    val seedSource: GameSeedSource = GameSeedSource { System.nanoTime() xor System.currentTimeMillis() }
    val repository: GameStateRepository = DataStoreGameStateRepository(context.applicationContext)
    val persistenceScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val leaderboardClient: LeaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(
            enabled = BuildConfig.LEADERBOARD_ENABLED,
            baseUrl = BuildConfig.LEADERBOARD_BASE_URL,
            edition = "android",
        ),
        guestStorage = AndroidLeaderboardGuestStore(context.applicationContext),
        transport = if (BuildConfig.LEADERBOARD_ENABLED) {
            AndroidLeaderboardTransport(BuildConfig.LEADERBOARD_BASE_URL, persistenceScope)
        } else {
            NoOpLeaderboardHttpTransport
        },
        idGenerator = { UUID.randomUUID().toString() },
    )

    val gameViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(GameViewModel::class.java)) {
                return GameViewModel(
                    repository = repository,
                    boardGenerator = boardGenerator,
                    rulesEngine = rulesEngine,
                    seedSource = seedSource,
                    buildStamp = buildStamp,
                    persistenceScope = persistenceScope,
                    leaderboardClient = leaderboardClient,
                ) as T
            }
            throw IllegalArgumentException("Unsupported ViewModel class: ${modelClass.name}")
        }
    }
}
