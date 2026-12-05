package com.sza.knc.wear.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.game.GameBoardGenerator
import com.sza.knc.core.game.GameRulesEngine
import com.sza.knc.core.game.GameSeedSource
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import com.sza.knc.wear.BuildConfig
import com.sza.knc.wear.data.DataStoreWearGameStateRepository
import com.sza.knc.wear.data.WearGameStateRepository
import com.sza.knc.wear.leaderboard.WearLeaderboardGuestStore
import com.sza.knc.wear.leaderboard.WearLeaderboardTransport
import com.sza.knc.wear.ui.common.WearScreenProfile
import com.sza.knc.wear.ui.game.WearGameViewModel
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class WearAppContainer(
    context: Context,
) {
    private val resources = context.resources
    val buildStamp: BuildStamp = BuildStamp(
        appVersion = BuildConfig.VERSION_NAME,
        rulesVersion = BuildConfig.RULES_VERSION,
        contentVersion = BuildConfig.CONTENT_VERSION,
        contentManifestHash = BuildConfig.CONTENT_MANIFEST_HASH,
    )

    val gameRepository: WearGameStateRepository = DataStoreWearGameStateRepository(context)
    val boardGenerator: GameBoardGenerator = GameBoardGenerator()
    val rulesEngine: GameRulesEngine = GameRulesEngine()
    val seedSource: GameSeedSource = GameSeedSource { System.currentTimeMillis() }
    val networkScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val leaderboardClient: LeaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(
            enabled = BuildConfig.LEADERBOARD_ENABLED,
            baseUrl = BuildConfig.LEADERBOARD_BASE_URL,
            edition = "wear",
        ),
        guestStorage = WearLeaderboardGuestStore(context.applicationContext),
        transport = if (BuildConfig.LEADERBOARD_ENABLED) {
            WearLeaderboardTransport(BuildConfig.LEADERBOARD_BASE_URL, networkScope)
        } else {
            NoOpLeaderboardHttpTransport
        },
        idGenerator = { UUID.randomUUID().toString() },
    )

    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(WearGameViewModel::class.java)) {
                return WearGameViewModel(
                    repository = gameRepository,
                    buildStamp = buildStamp,
                    generator = boardGenerator,
                    rulesEngine = rulesEngine,
                    seedSource = seedSource,
                    initialScreenProfile = resources.configuration.let { configuration ->
                        WearScreenProfile(
                            isRound = configuration.isScreenRound,
                            shorterEdgeDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp),
                        )
                    },
                    leaderboardClient = leaderboardClient,
                ) as T
            }
            error("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
