package com.sza.knc.desktop.ui

import androidx.compose.ui.window.application
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardGuestIdentity
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import com.sza.knc.desktop.DesktopActivationHandle
import com.sza.knc.desktop.DesktopBuildInfo
import com.sza.knc.desktop.DesktopLog
import com.sza.knc.desktop.game.DesktopGameSession
import com.sza.knc.desktop.game.DesktopGameFeedback
import com.sza.knc.desktop.game.DesktopNotice
import com.sza.knc.desktop.game.DesktopSaveQueue
import com.sza.knc.desktop.game.DesktopSavedState
import com.sza.knc.desktop.game.DesktopSessionRestore
import com.sza.knc.desktop.game.DesktopStateStore
import com.sza.knc.desktop.game.DesktopStoreLoad
import com.sza.knc.desktop.game.DesktopWindowPlacementPolicy
import com.sza.knc.desktop.leaderboard.DesktopLeaderboardGuestStore
import com.sza.knc.desktop.leaderboard.DesktopLeaderboardTransport
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.swing.UIManager
import javax.swing.UnsupportedLookAndFeelException
import kotlinx.coroutines.flow.MutableStateFlow

private const val APP_FOLDER = "KnC"

/**
 * Runs the game window and returns once it has closed and the last save is on disk. The save is
 * read and the artwork loaded here, on the launching thread; writes run on the save queue's thread.
 */
fun runDesktopApp(stamp: BuildStamp, activationHandle: DesktopActivationHandle? = null) {
    useSystemLookAndFeel()
    val store = DesktopStateStore(saveFile(), stamp)
    val load = store.load()
    val saved = (load as? DesktopStoreLoad.Loaded)?.saved ?: DesktopSavedState()
    val notice = when {
        load is DesktopStoreLoad.Unreadable -> DesktopNotice.StorageReset(load.backup?.fileName?.toString())
        saved.personalRecordsReset -> DesktopNotice.RecordsReset
        else -> DesktopNotice.None
    }
    val artwork = DesktopArtwork.load()
    val latest = AtomicReference(saved)
    DesktopSaveQueue(store::write).use { queue ->
        val feedback = DesktopGameFeedback(saved.soundEnabled)
        val transport = if (DesktopBuildInfo.LEADERBOARD_ENABLED) {
            DesktopLeaderboardTransport(DesktopBuildInfo.LEADERBOARD_BASE_URL)
        } else {
            null
        }
        try {
            val guestStore = DesktopLeaderboardGuestStore(
                read = {
                    val cur = latest.get()
                    val tok = cur.leaderboardGuestToken?.takeIf { it.isNotBlank() }
                    val name = cur.leaderboardGuestPseudonym?.takeIf { it.isNotBlank() }
                    if (tok != null && name != null) LeaderboardGuestIdentity(tok, name) else null
                },
                write = { identity ->
                    val updated = latest.updateAndGet { current ->
                        current.copy(
                            leaderboardGuestToken = identity?.guestToken,
                            leaderboardGuestPseudonym = identity?.pseudonym,
                        )
                    }
                    queue.submit(updated)
                },
            )
            val leaderboardClient = LeaderboardClient(
                config = LeaderboardClientConfig(
                    enabled = DesktopBuildInfo.LEADERBOARD_ENABLED,
                    baseUrl = DesktopBuildInfo.LEADERBOARD_BASE_URL,
                    edition = "desktop",
                ),
                guestStorage = guestStore,
                transport = transport ?: NoOpLeaderboardHttpTransport,
                idGenerator = { UUID.randomUUID().toString() },
            )
            val lastSubmission = MutableStateFlow<LeaderboardSubmissionFeedback>(LeaderboardSubmissionFeedback.None)
            val leaderboardTracker = LeaderboardRunTracker(
                client = leaderboardClient,
                rulesVersion = stamp.rulesVersion,
                contentVersion = stamp.contentVersion,
                rulesContentHash = ContentBuildInfo.RULES_CONTENT_HASH,
                onFeedback = { lastSubmission.value = it },
            )
            val session = DesktopGameSession(
                restore = DesktopSessionRestore(saved.snapshot, saved.mode, saved.gameType, notice, saved.personalRecords),
                buildStamp = stamp,
                persist = { game -> queue.submit(latest.updateAndGet { it.withGame(game, System.currentTimeMillis()) }) },
                leaderboardTracker = leaderboardTracker,
                onTurnFeedback = feedback::play,
            )
            val start = DesktopWindowPlacementPolicy.start(saved.window, DesktopScreens.workAreas())
            application(exitProcessOnExit = false) {
                DesktopGameWindow(
                    session = session,
                    initialSaved = saved,
                    stamp = stamp,
                    artwork = artwork,
                    start = start,
                    activationHandle = activationHandle,
                    onPlacementChanged = { placement -> latest.updateAndGet { it.copy(window = placement) } },
                    onPreferencesChanged = { languageCode, themeMode, settingsPage, settingsBounds ->
                        val updated = latest.updateAndGet { current ->
                            current.copy(
                                languageCode = languageCode,
                                themeMode = themeMode,
                                settingsPage = settingsPage,
                                settingsWindow = settingsBounds,
                            )
                        }
                        queue.submit(updated)
                    },
                    onClosing = { queue.submit(latest.get()) },
                    onSoundChanged = { enabled ->
                        feedback.enableSound(enabled)
                        queue.submit(latest.updateAndGet { it.copy(soundEnabled = enabled) })
                    },
                    leaderboardClient = leaderboardClient,
                    lastSubmissionFeedback = lastSubmission,
                )
            }
        } finally {
            feedback.close()
            transport?.close()
        }
    }
}

/** The native menu bar and dialogs follow the Windows look and feel. */
private fun useSystemLookAndFeel() {
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (exception: ReflectiveOperationException) {
        DesktopLog.warn("The system look and feel is unavailable", exception)
    } catch (exception: UnsupportedLookAndFeelException) {
        DesktopLog.warn("The system look and feel is unavailable", exception)
    }
}

/** `%APPDATA%\KnC\knc-desktop.properties`, the roaming profile of the signed-in user. */
private fun saveFile(): Path {
    val roaming = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
        ?: Path.of(System.getProperty("user.home"), "AppData", "Roaming")
    return roaming.resolve(APP_FOLDER).resolve(DesktopStateStore.FILE_NAME)
}
