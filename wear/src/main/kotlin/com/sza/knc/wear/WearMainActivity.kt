package com.sza.knc.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.sza.knc.content.AndroidGameFeedback
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.ContentHelp
import com.sza.knc.content.HelpTarget
import com.sza.knc.wear.ui.common.LocalWearRotaryFocusStack
import com.sza.knc.wear.ui.common.WearRotaryFocusStack
import com.sza.knc.wear.ui.game.WearGameAboutScreen
import com.sza.knc.wear.ui.game.WearGameRulesScreen
import com.sza.knc.wear.ui.game.WearGameScreen
import com.sza.knc.wear.ui.game.WearGameViewModel
import com.sza.knc.wear.ui.theme.WearKncTheme
import com.sza.knc.wear.util.WearKncLogger

private const val ROUTE_GAME = "game"
private const val ROUTE_GAME_RULES = "game_rules"
private const val ROUTE_GAME_ABOUT = "game_about"

class WearMainActivity : ComponentActivity() {

    private val viewModel: WearGameViewModel by viewModels {
        (application as WearKncApplication).container.viewModelFactory
    }

    private var launchReturnToken by mutableIntStateOf(0)
    private lateinit var feedback: AndroidGameFeedback

    override fun onCreate(savedInstanceState: Bundle?) {
        // Leave the launch theme, whose window background is the splash icon, before the window is created.
        setTheme(R.style.Theme_KncWear)
        super.onCreate(savedInstanceState)
        feedback = AndroidGameFeedback(this, soundDefault = false)
        check(BuildConfig.CONTENT_MANIFEST_HASH == ContentBuildInfo.CONTENT_MANIFEST_HASH) {
            "Content manifest hash mismatch between BuildConfig and ContentBuildInfo."
        }
        setContent {
            WearKncTheme {
                val rotaryFocusStack = remember { WearRotaryFocusStack() }
                val navController = rememberSwipeDismissableNavController()
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                var rulesSurface by rememberSaveable { mutableStateOf("wear.game") }
                fun openRules(surface: String) {
                    if (ContentHelp.resolve(surface) == null) return
                    rulesSurface = surface
                    navController.navigate(ROUTE_GAME_RULES) { launchSingleTop = true }
                }

                LaunchedEffect(launchReturnToken) {
                    if (launchReturnToken > 0) {
                        navController.popBackStack(route = ROUTE_GAME, inclusive = false)
                    }
                }

                CompositionLocalProvider(LocalWearRotaryFocusStack provides rotaryFocusStack) {
                    SwipeDismissableNavHost(
                        navController = navController,
                        startDestination = ROUTE_GAME,
                    ) {
                        composable(ROUTE_GAME) {
                            WearGameScreen(
                                viewModel = viewModel,
                                feedback = feedback,
                                launchReturnToken = launchReturnToken,
                                onOpenRules = ::openRules,
                                onOpenAbout = {
                                    navController.navigate(ROUTE_GAME_ABOUT) { launchSingleTop = true }
                                },
                                onBack = { onBackPressedDispatcher.onBackPressed() },
                                onExit = { finish() },
                            )
                        }
                        composable(ROUTE_GAME_RULES) {
                            WearGameRulesScreen(
                                mode = uiState.mode,
                                target = ContentHelp.resolve(rulesSurface) ?: HelpTarget("wear-game", null),
                                onBack = { onBackPressedDispatcher.onBackPressed() },
                            )
                        }
                        composable(ROUTE_GAME_ABOUT) {
                            WearGameAboutScreen(
                                onOpenRules = { openRules("wear.game_about") },
                                onBack = { onBackPressedDispatcher.onBackPressed() },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchReturnToken += 1
    }

    override fun onStart() {
        super.onStart()
        feedback.start()
    }

    override fun onStop() {
        feedback.stop()
        super.onStop()
    }

    override fun onDestroy() {
        feedback.close()
        super.onDestroy()
    }
}
