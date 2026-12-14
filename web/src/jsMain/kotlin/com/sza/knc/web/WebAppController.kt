package com.sza.knc.web

import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.ContentCatalog
import com.sza.knc.content.ContentHelp
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.core.BuildStamp
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GameStatus
import com.sza.knc.core.game.GameType
import com.sza.knc.core.game.PersonalRecordsStore
import com.sza.knc.core.leaderboard.LeaderboardClient
import com.sza.knc.core.leaderboard.LeaderboardClientConfig
import com.sza.knc.core.leaderboard.LeaderboardClientOutcome
import com.sza.knc.core.leaderboard.LeaderboardPanelLoadStatus
import com.sza.knc.core.leaderboard.LeaderboardPanelState
import com.sza.knc.core.leaderboard.LeaderboardRunTracker
import com.sza.knc.core.leaderboard.LeaderboardSubmissionFeedback
import com.sza.knc.core.leaderboard.LeaderboardWire
import com.sza.knc.core.leaderboard.NoOpLeaderboardHttpTransport
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

/**
 * Coordinates the browser DOM, canvas board, controls, Help/About/Confirm/Diagnostics dialogs,
 * locale switching, and [WebGameSession].
 */
class WebAppController(
    private val stamp: BuildStamp,
    private val log: WebSessionLog,
) {
    private enum class HelpTopic(val surface: String, val id: String) {
        GAME("web.knc-root", "web-game"),
        ABOUT("web.knc-about-dialog", "web-about"),
        DIAGNOSTICS("web.knc-diag-dialog", "web-diagnostics"),
    }

    private val store = WebStateStore(
        BrowserLocalStorageStore(window.localStorage) { message -> log.append(message) },
    )
    private val leaderboardClient = LeaderboardClient(
        config = LeaderboardClientConfig(
            enabled = WebBuildInfo.LEADERBOARD_ENABLED,
            baseUrl = WebBuildInfo.LEADERBOARD_BASE_URL,
            edition = "web",
        ),
        guestStorage = WebLeaderboardGuestStore(store),
        transport = if (WebBuildInfo.LEADERBOARD_ENABLED) {
            WebLeaderboardTransport(WebBuildInfo.LEADERBOARD_BASE_URL, log)
        } else {
            NoOpLeaderboardHttpTransport
        },
        idGenerator = { "${js("Date.now()")}-${js("Math.random().toString(36).slice(2, 10)")}" },
    )
    private var rankingsState = LeaderboardPanelState(
        enabled = leaderboardClient.config.isActive,
        rulesVersion = stamp.rulesVersion,
        status = if (leaderboardClient.config.isActive) LeaderboardPanelLoadStatus.IDLE else LeaderboardPanelLoadStatus.DISABLED,
        guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
    )
    private val leaderboardTracker = LeaderboardRunTracker(
        client = leaderboardClient,
        rulesVersion = stamp.rulesVersion,
        contentVersion = stamp.contentVersion,
        rulesContentHash = ContentBuildInfo.RULES_CONTENT_HASH,
        onFeedback = { feedback ->
            rankingsState = rankingsState.copy(
                lastSubmission = feedback,
                guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym ?: rankingsState.guestPseudonym,
            )
            if (rankingsDialog?.asDynamic()?.open as? Boolean == true) {
                renderRankingsDialog()
            }
        },
    )
    private val gameFeedback = WebGameFeedback(store.loadSoundEnabled(), log::append)
    private val session = WebGameSession(
        restore = store.load(),
        buildStamp = stamp,
        persist = store::save,
        leaderboardTracker = leaderboardTracker,
        onTurnFeedback = gameFeedback::play,
    )
    private var strings = WebStrings(
        WebStrings.supportedLocale(
            WebStrings.queryLocale(window.location.search)
                ?: store.loadLocaleOverride()
                ?: store.loadSiteLocale()
                ?: window.navigator.language,
        ),
    )

    private val rootEl = document.getElementById("knc-root") as? HTMLElement
    private val titleEl = document.getElementById("knc-title")
    private val siteLinks = document.getElementById("knc-site-links")
    private val siteHome = document.getElementById("knc-site-home") as? HTMLAnchorElement
    private val siteGuide = document.getElementById("knc-site-guide") as? HTMLAnchorElement
    private val sitePrivacy = document.getElementById("knc-site-privacy") as? HTMLAnchorElement
    private val boardLabelEl = document.getElementById("knc-board-label")
    private val boardSelect = document.getElementById("knc-board-select") as? HTMLSelectElement
    private val modeLabelEl = document.getElementById("knc-mode-label")
    private val modeSelect = document.getElementById("knc-mode-select") as? HTMLSelectElement
    private val langLabelEl = document.getElementById("knc-lang-label")
    private val langSelect = document.getElementById("knc-lang-select") as? HTMLSelectElement
    private val soundLabelEl = document.getElementById("knc-sound-label")
    private val soundToggle = document.getElementById("knc-sound-toggle") as? HTMLInputElement

    private val levelEl = document.getElementById("knc-hud-level")
    private val turnsEl = document.getElementById("knc-hud-turns")
    private val scoreEl = document.getElementById("knc-hud-score")
    private val bestEl = document.getElementById("knc-hud-best")
    private val boardTypeBadgeEl = document.getElementById("knc-hud-board-type")

    private val btnRestart = document.getElementById("knc-btn-restart") as? HTMLButtonElement
    private val btnNewGame = document.getElementById("knc-btn-new-game") as? HTMLButtonElement
    private val btnRecordsOpen = document.getElementById("knc-records-open") as? HTMLButtonElement
    private val btnRankingsOpen = document.getElementById("knc-rankings-open") as? HTMLButtonElement
    private val btnHelpOpen = document.getElementById("knc-help-open") as? HTMLButtonElement
    private val btnAboutOpen = document.getElementById("knc-about-open") as? HTMLButtonElement

    private val updateBar = document.getElementById("knc-update-bar") as? HTMLElement
    private val updateText = document.getElementById("knc-update-text")
    private val updateReload = document.getElementById("knc-update-reload") as? HTMLButtonElement
    private val updateDismiss = document.getElementById("knc-update-dismiss") as? HTMLButtonElement

    private val noticeBar = document.getElementById("knc-notice-bar") as? HTMLElement
    private val noticeText = document.getElementById("knc-notice-text")
    private val noticeDismiss = document.getElementById("knc-notice-dismiss") as? HTMLButtonElement

    private val outcomeBar = document.getElementById("knc-outcome-bar") as? HTMLElement
    private val outcomeText = document.getElementById("knc-outcome-text")
    private val outcomeBadge = document.getElementById("knc-outcome-badge") as? HTMLElement
    private val outcomeDetails = document.getElementById("knc-outcome-details") as? HTMLElement
    private val outcomePrimary = document.getElementById("knc-outcome-primary") as? HTMLButtonElement
    private val outcomeSecondary = document.getElementById("knc-outcome-secondary") as? HTMLButtonElement

    private val canvas = document.getElementById("knc-board-canvas") as HTMLCanvasElement
    private val statusLine = document.getElementById("knc-status-line")

    private val btnUp = document.getElementById("knc-btn-up") as? HTMLButtonElement
    private val btnDown = document.getElementById("knc-btn-down") as? HTMLButtonElement
    private val btnLeft = document.getElementById("knc-btn-left") as? HTMLButtonElement
    private val btnRight = document.getElementById("knc-btn-right") as? HTMLButtonElement
    private val btnSkip = document.getElementById("knc-btn-skip") as? HTMLButtonElement

    private val helpDialog = document.getElementById("knc-help-dialog") as HTMLElement
    private val helpTitle = document.getElementById("knc-help-title")
    private val helpBody = document.getElementById("knc-help-body") as HTMLElement
    private val helpClose = document.getElementById("knc-help-close") as HTMLButtonElement
    private val helpOverview = document.getElementById("knc-help-overview") as HTMLButtonElement
    private val helpAnswer = document.getElementById("knc-help-answer") as HTMLElement
    private val helpAnswerTitle = document.getElementById("knc-help-answer-title")
    private val helpAnswerText = document.getElementById("knc-help-answer-text")
    private val helpLayer = WebHelpLayer(
        dialog = helpDialog,
        panel = document.getElementById("knc-help-panel") as HTMLElement,
        markers = document.getElementById("knc-help-markers") as HTMLElement,
        closeButton = helpClose,
        helpToggle = document.getElementById("knc-help-toggle") as HTMLButtonElement,
        showAnswer = ::showHelpAnswer,
    )
    private var helpTopic = HelpTopic.GAME

    private val aboutDialog = document.getElementById("knc-about-dialog")
    private val diagnosticDialog = document.getElementById("knc-diag-dialog")
    private val diagnosticHelpOpen = document.getElementById("knc-diag-help-open") as? HTMLButtonElement
    private val aboutTitle = document.getElementById("knc-about-title")
    private val aboutAppName = document.getElementById("knc-about-app-name")
    private val aboutDescription = document.getElementById("knc-about-description")
    private val aboutVersion = document.getElementById("knc-about-version")
    private val aboutAuthor = document.getElementById("knc-about-author")
    private val aboutCompanionsHeading = document.getElementById("knc-about-companions-heading")
    private val aboutCompanionsText = document.getElementById("knc-about-companions-text")
    private val aboutSupportHeading = document.getElementById("knc-about-support-heading")
    private val aboutPrivacySummary = document.getElementById("knc-about-privacy-summary")
    private val aboutSupportContact = document.getElementById("knc-about-support-contact")
    private val aboutSupportResponse = document.getElementById("knc-about-support-response")
    private val aboutSupportRetention = document.getElementById("knc-about-support-retention")
    private val aboutLiveLinks = document.getElementById("knc-about-live-links") as? HTMLElement
    private val aboutPrivacyLink = document.getElementById("knc-about-privacy-link") as? HTMLAnchorElement
    private val aboutIssuesLink = document.getElementById("knc-about-issues-link") as? HTMLAnchorElement
    private val aboutDiagOpen = document.getElementById("knc-diag-open") as? HTMLButtonElement
    private val aboutHelpOpen = document.getElementById("knc-about-help-open") as? HTMLButtonElement
    private val aboutClose = document.getElementById("knc-about-close") as? HTMLButtonElement

    private val confirmDialog = document.getElementById("knc-confirm-dialog")
    private val confirmTitle = document.getElementById("knc-confirm-title")
    private val confirmMessage = document.getElementById("knc-confirm-message")
    private val confirmAccept = document.getElementById("knc-confirm-accept") as? HTMLButtonElement
    private val confirmCancel = document.getElementById("knc-confirm-cancel") as? HTMLButtonElement

    private val rankingsDialog = document.getElementById("knc-rankings-dialog")
    private val rankingsTitle = document.getElementById("knc-rankings-title")
    private val rankingsScope = document.getElementById("knc-rankings-scope")
    private val rankingsSeason = document.getElementById("knc-rankings-season") as? HTMLElement
    private val rankingsGuest = document.getElementById("knc-rankings-guest") as? HTMLElement
    private val rankingsSubmission = document.getElementById("knc-rankings-submission") as? HTMLElement
    private val rankingsStatus = document.getElementById("knc-rankings-status")
    private val rankingsList = document.getElementById("knc-rankings-list") as? HTMLElement
    private val rankingsRetry = document.getElementById("knc-rankings-retry") as? HTMLButtonElement
    private val rankingsDelete = document.getElementById("knc-rankings-delete") as? HTMLButtonElement
    private val rankingsClose = document.getElementById("knc-rankings-close") as? HTMLButtonElement

    private val recordsDialog = document.getElementById("knc-records-dialog")
    private val recordsTitle = document.getElementById("knc-records-title")
    private val recordsTabSquare = document.getElementById("knc-records-tab-square") as? HTMLButtonElement
    private val recordsTabRound = document.getElementById("knc-records-tab-round") as? HTMLButtonElement
    private val recordsEmpty = document.getElementById("knc-records-empty") as? HTMLElement
    private val recordsLifetimeHeading = document.getElementById("knc-records-lifetime-heading") as? HTMLElement
    private val recordsLifetimeList = document.getElementById("knc-records-lifetime-list") as? HTMLElement
    private val recordsRunsHeading = document.getElementById("knc-records-runs-heading") as? HTMLElement
    private val recordsRunsList = document.getElementById("knc-records-runs-list") as? HTMLElement
    private val recordsReset = document.getElementById("knc-records-reset") as? HTMLButtonElement
    private val recordsClose = document.getElementById("knc-records-close") as? HTMLButtonElement
    private var recordsSelectedType: GameType = GameType.SQUARE_GROWING

    private lateinit var renderer: WebCanvasRenderer
    private var artworkNoticeTimer: Int? = null
    private var offlineLinkNoticeTimer: Int? = null
    private var autoAdvanceTimer: Int? = null
    private var scheduledAutoAdvanceBoardKey: String? = null
    private var updateReady: Boolean = false
    private var updateDismissed: Boolean = false
    private val offlineSupport = WebOfflineSupport(
        onUpdateReady = {
            updateReady = true
            updateDismissed = false
            refreshUpdateBar()
        },
        log = { message -> log.append(message) },
    )
    private val diagnostics = WebDiagnostics(
        stamp = stamp,
        stateProvider = { session.state },
        stringsProvider = { strings },
        store = store,
        log = log,
    )

    private var pendingConfirmAction: (() -> Unit)? = null
    private var pendingCancelAction: (() -> Unit)? = null
    private var pointerDownX: Double? = null
    private var pointerDownY: Double? = null
    private var activePointerId: Int? = null

    fun start() {
        val sprites = WebSpriteCache {
            val before = renderer.visibleHistoricalArtwork
            renderer.redrawLatest()
            if (before != renderer.visibleHistoricalArtwork && !helpDialog.hidden) populateHelpContent()
        }
        renderer = WebCanvasRenderer(canvas, sprites, onArtworkFailure = ::showArtworkNotice)
        GameMode.entries.forEach { mode ->
            HistoricalArtwork.forMode(mode.name)?.paths?.forEach { sprites.imageFor(it) }
        }
        populateSelectors()
        bindEvents()
        diagnostics.attach()
        offlineSupport.attach()
        refreshAll()
        log.append("Session started: type=${session.state.gameType.name}, mode=${session.state.mode.name}, locale=${strings.locale}")
    }

    private fun populateSelectors() {
        boardSelect?.let { select ->
            select.innerHTML = ""
            listOf(GameType.SQUARE_GROWING, GameType.ROUND_FIXED).forEach { gameType ->
                val option = document.createElement("option")
                option.setAttribute("value", gameType.name)
                select.appendChild(option)
            }
        }
        modeSelect?.let { select ->
            select.innerHTML = ""
            GameMode.entries.forEach { mode ->
                val option = document.createElement("option")
                option.setAttribute("value", mode.name)
                select.appendChild(option)
            }
        }
        langSelect?.let { select ->
            select.innerHTML = ""
            ContentCatalog.LOCALES.forEach { localeDesc ->
                val option = document.createElement("option")
                option.setAttribute("value", localeDesc.code)
                option.textContent = WebStrings.LOCALE_DISPLAY_NAMES[localeDesc.code] ?: localeDesc.code
                select.appendChild(option)
            }
        }
    }

    private fun bindEvents() {
        boardSelect?.addEventListener("change", {
            val chosenName = boardSelect.value
            val chosen = GameType.entries.firstOrNull { it.name == chosenName } ?: return@addEventListener
            if (chosen == session.state.gameType) return@addEventListener
            requestBoardTypeChange(chosen)
        })

        modeSelect?.addEventListener("change", {
            switchMode(GameMode.fromStorageName(modeSelect.value))
        })

        langSelect?.addEventListener("change", {
            val nextLocale = WebStrings.supportedLocale(langSelect.value)
            strings = WebStrings(nextLocale)
            store.saveLocaleOverride(nextLocale)
            val localeUrl = WebStrings.urlWithLocale(window.location.href, nextLocale)
            window.history.replaceState(window.history.state, "", localeUrl)
            refreshAll()
        })

        soundToggle?.addEventListener("change", {
            gameFeedback.enableSound(soundToggle.checked)
            store.saveSoundEnabled(soundToggle.checked)
            canvas.focus()
        })

        btnRestart?.addEventListener("click", {
            session.restartLevel()
            refreshAll()
            canvas.focus()
        })
        btnNewGame?.addEventListener("click", {
            requestNewGame()
        })
        btnRecordsOpen?.addEventListener("click", {
            openRecordsDialog()
        })
        recordsTabSquare?.addEventListener("click", {
            recordsSelectedType = GameType.SQUARE_GROWING
            renderRecordsDialog()
        })
        recordsTabRound?.addEventListener("click", {
            recordsSelectedType = GameType.ROUND_FIXED
            renderRecordsDialog()
        })
        recordsReset?.addEventListener("click", {
            requestResetPersonalRecords()
        })
        recordsClose?.addEventListener("click", {
            recordsDialog?.asDynamic()?.close()
        })
        btnRankingsOpen?.addEventListener("click", {
            openRankingsDialog()
        })
        rankingsRetry?.addEventListener("click", {
            refreshRankings()
        })
        rankingsDelete?.addEventListener("click", {
            requestDeleteRankingsData()
        })
        rankingsClose?.addEventListener("click", {
            rankingsDialog?.asDynamic()?.close()
        })
        btnHelpOpen?.addEventListener("click", {
            openHelpDialog(HelpTopic.GAME)
        })
        btnAboutOpen?.addEventListener("click", {
            openAboutDialog()
        })
        aboutHelpOpen?.addEventListener("click", {
            openHelpDialog(HelpTopic.ABOUT)
        })
        diagnosticHelpOpen?.addEventListener("click", {
            openHelpDialog(HelpTopic.DIAGNOSTICS)
        })

        updateReload?.addEventListener("click", {
            offlineSupport.applyUpdate()
        })
        updateDismiss?.addEventListener("click", {
            updateDismissed = true
            refreshUpdateBar()
        })

        noticeDismiss?.addEventListener("click", {
            when {
                offlineLinkNoticeTimer != null -> clearOfflineLinkNotice()
                artworkNoticeTimer != null -> clearArtworkNotice()
                else -> session.dismissNotice()
            }
            refreshAll()
        })

        bindOfflineExternalLinkGuard(siteHome)
        bindOfflineExternalLinkGuard(siteGuide)
        bindOfflineExternalLinkGuard(sitePrivacy)
        bindOfflineExternalLinkGuard(aboutPrivacyLink)
        bindOfflineExternalLinkGuard(aboutIssuesLink)
        bindOfflineExternalLinkGuard(aboutAuthor?.querySelector("a") as? HTMLAnchorElement)

        outcomePrimary?.addEventListener("click", {
            session.continueAfterOutcome()
            refreshAll()
            canvas.focus()
        })
        outcomeSecondary?.addEventListener("click", {
            requestNewGame()
        })

        btnUp?.addEventListener("click", { performMove(GameDirection.UP) })
        btnDown?.addEventListener("click", { performMove(GameDirection.DOWN) })
        btnLeft?.addEventListener("click", { performMove(GameDirection.LEFT) })
        btnRight?.addEventListener("click", { performMove(GameDirection.RIGHT) })
        btnSkip?.addEventListener("click", { performSkip() })

        helpOverview.addEventListener("click", {
            showHelpAnswer(null)
            helpBody.focus()
        })
        aboutClose?.addEventListener("click", {
            aboutDialog?.asDynamic()?.close()
        })

        confirmAccept?.addEventListener("click", {
            val action = pendingConfirmAction
            pendingConfirmAction = null
            pendingCancelAction = null
            confirmDialog?.asDynamic()?.close()
            action?.invoke()
            refreshAll()
            canvas.focus()
        })
        confirmCancel?.addEventListener("click", {
            val cancelAction = pendingCancelAction
            pendingConfirmAction = null
            pendingCancelAction = null
            confirmDialog?.asDynamic()?.close()
            cancelAction?.invoke()
            refreshAll()
            canvas.focus()
        })
        confirmDialog?.addEventListener("cancel", {
            val cancelAction = pendingCancelAction
            pendingConfirmAction = null
            pendingCancelAction = null
            cancelAction?.invoke()
            refreshAll()
        })

        bindCanvasPointer()
        bindKeyboard()
        window.addEventListener("resize", {
            renderer.redrawLatest()
        })
    }

    private fun bindCanvasPointer() {
        canvas.addEventListener("pointerdown", { event: Event ->
            val dyn = event.asDynamic()
            activePointerId = dyn.pointerId as? Int
            pointerDownX = (dyn.clientX as? Number)?.toDouble()
            pointerDownY = (dyn.clientY as? Number)?.toDouble()
            canvas.focus()
        })

        canvas.addEventListener("pointerup", { event: Event ->
            val dyn = event.asDynamic()
            val pointerId = dyn.pointerId as? Int
            if (activePointerId != null && pointerId != null && activePointerId != pointerId) return@addEventListener
            val startX = pointerDownX
            val startY = pointerDownY
            pointerDownX = null
            pointerDownY = null
            activePointerId = null

            val upX = (dyn.clientX as? Number)?.toDouble() ?: return@addEventListener
            val upY = (dyn.clientY as? Number)?.toDouble() ?: return@addEventListener
            if (startX != null && startY != null) {
                val dx = upX - startX
                val dy = upY - startY
                val swipe = WebBoardGeometry.directionForSwipe(dx, dy)
                if (swipe != null) {
                    performMove(swipe)
                    return@addEventListener
                }
            }

            val metrics = renderer.lastMetrics ?: return@addEventListener
            val rect = canvas.getBoundingClientRect()
            val localX = upX - rect.left
            val localY = upY - rect.top
            val level = session.state.levelState
            val dir = WebBoardGeometry.directionToward(
                x = localX,
                y = localY,
                metrics = metrics,
                board = level.board,
                player = level.player.position,
            ) ?: return@addEventListener
            performMove(dir)
        })

        canvas.addEventListener("pointercancel", {
            pointerDownX = null
            pointerDownY = null
            activePointerId = null
        })
    }

    private fun bindKeyboard() {
        window.addEventListener("keydown", { event: Event ->
            val keyEvent = event as? KeyboardEvent ?: return@addEventListener
            val code = keyEvent.asDynamic().code as? String ?: ""
            val command = WebKeyMap.commandFor(
                key = keyEvent.key,
                code = code,
                ctrl = keyEvent.ctrlKey,
                alt = keyEvent.altKey,
                meta = keyEvent.metaKey,
                shift = keyEvent.shiftKey,
            ) ?: return@addEventListener

            if (command == WebKeyCommand.HELP) {
                if (keyEvent.key != "F1" && isTextInputTarget(event.target)) return@addEventListener
                if (helpLayer.isOpen) {
                    keyEvent.preventDefault()
                    if (!keyEvent.repeat) helpLayer.close()
                    return@addEventListener
                }
                val focus = document.activeElement
                val (topic, surfaceEl) = when {
                    diagnosticDialog?.asDynamic()?.open as? Boolean == true ->
                        HelpTopic.DIAGNOSTICS to diagnosticDialog
                    aboutDialog?.asDynamic()?.open as? Boolean == true ->
                        HelpTopic.ABOUT to aboutDialog
                    confirmDialog?.asDynamic()?.open as? Boolean == true ->
                        return@addEventListener
                    focus == null || rootEl?.contains(focus) == true || focus == document.body ->
                        HelpTopic.GAME to rootEl
                    else -> return@addEventListener
                }
                keyEvent.preventDefault()
                if (!keyEvent.repeat) {
                    val anchor = if (focus != null && surfaceEl?.contains(focus) == true) {
                        focus.closest("[data-help-anchor]")?.getAttribute("data-help-anchor")
                    } else {
                        null
                    }
                    openHelpDialog(topic, anchor)
                }
                return@addEventListener
            }
            if (isAnyDialogOpen() || isTextInputTarget(event.target)) return@addEventListener
            if ((command == WebKeyCommand.CONTINUE || command == WebKeyCommand.SKIP_TURN) &&
                (event.target is HTMLButtonElement || event.target is HTMLAnchorElement)
            ) return@addEventListener
            if (command.isOneShot && keyEvent.repeat) return@addEventListener
            keyEvent.preventDefault()

            when (command) {
                WebKeyCommand.MOVE_UP,
                WebKeyCommand.MOVE_DOWN,
                WebKeyCommand.MOVE_LEFT,
                WebKeyCommand.MOVE_RIGHT -> command.direction?.let(::performMove)
                WebKeyCommand.SKIP_TURN -> performSkip()
                WebKeyCommand.CONTINUE -> {
                    if (session.state.status != GameStatus.PLAYING) {
                        session.continueAfterOutcome()
                        refreshAll()
                    }
                }
                WebKeyCommand.RESTART_LEVEL -> {
                    session.restartLevel()
                    refreshAll()
                }
                WebKeyCommand.NEW_GAME -> requestNewGame()
                WebKeyCommand.MODE_CLASSIC -> switchMode(GameMode.CLASSIC)
                WebKeyCommand.MODE_KRYVAVITSA -> switchMode(GameMode.KRYVAVITSA)
                WebKeyCommand.MODE_CONTRAST -> switchMode(GameMode.CONTRAST)
                WebKeyCommand.HELP -> Unit
            }
        })
    }

    private fun performMove(direction: GameDirection) {
        if (!session.state.canMove) return
        session.move(direction)
        refreshAll()
    }

    private fun performSkip() {
        if (!session.state.canMove) return
        session.skipTurn()
        refreshAll()
    }

    private fun switchMode(mode: GameMode) {
        if (mode != session.state.mode) clearArtworkNotice()
        session.selectMode(mode)
        refreshAll()
    }

    private fun showArtworkNotice() {
        clearArtworkNotice()
        artworkNoticeTimer = window.setTimeout({
            artworkNoticeTimer = null
            refreshNotice()
        }, 3_500)
        refreshNotice()
    }

    private fun clearArtworkNotice() {
        artworkNoticeTimer?.let(window::clearTimeout)
        artworkNoticeTimer = null
    }

    private fun bindOfflineExternalLinkGuard(anchor: HTMLAnchorElement?) {
        anchor?.addEventListener("click", { event ->
            if (offlineSupport.isOfflineLinkBlocked(anchor.href)) {
                event.preventDefault()
                if (aboutDialog?.asDynamic()?.open as? Boolean == true) {
                    aboutDialog.asDynamic().close()
                }
                showOfflineLinkNotice()
            }
        })
    }

    private fun showOfflineLinkNotice() {
        clearOfflineLinkNotice()
        offlineLinkNoticeTimer = window.setTimeout({
            offlineLinkNoticeTimer = null
            refreshNotice()
        }, 4_000)
        refreshNotice()
    }

    private fun clearOfflineLinkNotice() {
        offlineLinkNoticeTimer?.let(window::clearTimeout)
        offlineLinkNoticeTimer = null
    }

    private fun refreshUpdateBar() {
        updateText?.textContent = strings["update_ready_notice"]
        updateReload?.textContent = strings["action_reload"]
        updateDismiss?.textContent = strings["dismiss_notice"]
        updateBar?.hidden = !(updateReady && !updateDismissed)
    }

    private fun refreshNotice() {
        noticeDismiss?.textContent = strings["dismiss_notice"]
        if (offlineLinkNoticeTimer != null) {
            noticeBar?.hidden = false
            noticeText?.textContent = strings["status_offline_link"]
            return
        }
        if (artworkNoticeTimer != null) {
            noticeBar?.hidden = false
            noticeText?.textContent = strings.content("game_mode_artwork_unavailable")
            return
        }
        when (val notice = session.state.notice) {
            WebNotice.None -> noticeBar?.hidden = true
            is WebNotice.StorageReset -> {
                noticeBar?.hidden = false
                noticeText?.textContent = strings.format("status_storage_reset", notice.backupKey)
            }
            WebNotice.StorageBackupFailed -> {
                noticeBar?.hidden = false
                noticeText?.textContent = strings["status_storage_backup_failed"]
            }
            WebNotice.RecordsReset -> {
                noticeBar?.hidden = false
                noticeText?.textContent = strings.content("records_corrupted_reset")
            }
        }
    }

    private fun requestNewGame() {
        val state = session.state
        if (state.turns == 0 && state.levelNumber == 1) {
            session.newRun(state.gameType)
            refreshAll()
            return
        }
        openConfirmDialog(
            title = strings["confirm_new_game_title"],
            message = strings["confirm_new_game_message"],
            onConfirm = { session.newRun(session.state.gameType) },
            onCancel = {},
        )
    }

    private fun requestBoardTypeChange(targetType: GameType) {
        val state = session.state
        if (state.turns == 0 && state.levelNumber == 1) {
            session.newRun(targetType)
            refreshAll()
            return
        }
        openConfirmDialog(
            title = strings["confirm_board_title"],
            message = strings["confirm_board_message"],
            onConfirm = { session.newRun(targetType) },
            onCancel = { boardSelect?.value = session.state.gameType.name },
        )
    }

    private fun openConfirmDialog(
        title: String,
        message: String,
        onConfirm: () -> Unit,
        onCancel: () -> Unit,
    ) {
        pendingConfirmAction = onConfirm
        pendingCancelAction = onCancel
        confirmTitle?.textContent = title
        confirmMessage?.textContent = message
        confirmAccept?.textContent = strings["action_confirm"]
        confirmCancel?.textContent = strings["action_cancel"]
        confirmDialog?.asDynamic()?.showModal()
    }

    private fun openHelpDialog(topic: HelpTopic, anchor: String? = null) {
        if (helpLayer.isOpen) return
        val target = ContentHelp.resolve(topic.surface, anchor) ?: return
        if (target.id != topic.id) return
        val surface = when (topic) {
            HelpTopic.GAME -> rootEl
            HelpTopic.ABOUT -> aboutDialog
            HelpTopic.DIAGNOSTICS -> diagnosticDialog
        } as? HTMLElement ?: return
        helpTopic = topic
        populateHelpContent()
        helpLayer.open(surface, target.anchor, ::helpElementLabel)
    }

    private fun helpElementLabel(element: HTMLElement): String =
        element.getAttribute("data-help-label")?.let(::helpText)
            ?: element.getAttribute("aria-label")
            ?: element.textContent.orEmpty().trim()

    private fun helpText(key: String): String =
        if (key.startsWith("game_")) strings.content(key) else strings[key]

    private fun showHelpAnswer(element: HTMLElement?) {
        helpAnswer.hidden = element == null
        helpOverview.hidden = element == null
        helpBody.hidden = element != null
        if (element == null) return
        val disabledKey = element.getAttribute("data-help-disabled")
            ?.takeIf { element.matches(":disabled, [aria-disabled='true']") }
        val explanation = element.getAttribute("data-help-text")?.let(::helpText).orEmpty()
        helpAnswerTitle?.textContent = helpElementLabel(element)
        helpAnswerText?.textContent =
            if (disabledKey == null) explanation else "$explanation ${helpText(disabledKey)}"
    }

    private fun openAboutDialog() {
        refreshAboutContent()
        aboutDialog?.asDynamic()?.showModal()
    }

    private fun refreshAll() {
        val state = session.state
        document.documentElement?.setAttribute("lang", strings.locale)
        document.documentElement?.setAttribute("dir", if (strings.isRightToLeft) "rtl" else "ltr")
        rootEl?.setAttribute("dir", if (strings.isRightToLeft) "rtl" else "ltr")

        val gameTitle = strings.content("game_title")
        val brandedTitle = "KnC: $gameTitle"
        document.title = brandedTitle
        titleEl?.textContent = brandedTitle
        refreshSiteLinks()
        refreshUpdateBar()
        helpDialog.querySelector(".knc-help-heading img")?.setAttribute("alt", gameTitle)

        boardLabelEl?.textContent = strings["board_label"]
        boardSelect?.let { select ->
            updateSelectOptionText(select, GameType.SQUARE_GROWING.name, strings["board_square"])
            updateSelectOptionText(select, GameType.ROUND_FIXED.name, strings["board_round"])
            select.value = state.gameType.name
        }

        modeLabelEl?.textContent = strings["mode_label"]
        modeSelect?.let { select ->
            GameMode.entries.forEach { mode -> updateSelectOptionText(select, mode.name, modeDescription(mode)) }
            select.value = state.mode.name
        }

        langLabelEl?.textContent = strings["language_label"]
        langSelect?.value = strings.locale

        soundLabelEl?.textContent = strings.content("game_feedback_sound")
        soundToggle?.checked = gameFeedback.soundEnabled

        levelEl?.textContent = strings.contentFormat("game_level", state.levelNumber)
        turnsEl?.textContent = strings.contentFormat("game_turns", state.turns)
        scoreEl?.textContent = strings.contentFormat("game_score", state.score)
        bestEl?.textContent = strings.contentFormat("game_best_score", state.bestScore)
        boardTypeBadgeEl?.textContent = if (state.gameType == GameType.SQUARE_GROWING) {
            strings["board_square_short"]
        } else {
            strings["board_round_short"]
        }

        btnRestart?.textContent = strings.content("game_restart_level")
        btnNewGame?.textContent = strings.content("game_new_game")
        btnRecordsOpen?.textContent = strings.content("records_title")
        if (recordsDialog?.asDynamic()?.open as? Boolean == true) {
            renderRecordsDialog()
        }
        btnRankingsOpen?.hidden = !leaderboardClient.config.isActive
        btnRankingsOpen?.textContent = strings.content("leaderboard_menu_rankings")
        if (rankingsDialog?.asDynamic()?.open as? Boolean == true) {
            renderRankingsDialog()
        }
        val helpLabel = "${strings.content("game_context_help")} (F1)"
        listOf(btnHelpOpen, aboutHelpOpen, diagnosticHelpOpen).filterNotNull().forEach { button ->
            button.title = helpLabel
            button.setAttribute("aria-label", helpLabel)
        }
        btnAboutOpen?.textContent = strings["action_about"]

        btnUp?.setAttribute("aria-label", strings.content("game_move_up"))
        btnUp?.title = strings.content("game_move_up")
        btnDown?.setAttribute("aria-label", strings.content("game_move_down"))
        btnDown?.title = strings.content("game_move_down")
        btnLeft?.setAttribute("aria-label", strings.content("game_move_left"))
        btnLeft?.title = strings.content("game_move_left")
        btnRight?.setAttribute("aria-label", strings.content("game_move_right"))
        btnRight?.title = strings.content("game_move_right")
        btnSkip?.textContent = strings.content("game_skip_turn")

        val canMove = state.canMove
        btnUp?.disabled = !canMove
        btnDown?.disabled = !canMove
        btnLeft?.disabled = !canMove
        btnRight?.disabled = !canMove
        btnSkip?.disabled = !canMove
        btnRestart?.disabled = state.status == GameStatus.LEVEL_WON

        refreshNotice()

        when (state.status) {
            GameStatus.PLAYING -> {
                outcomeBar?.hidden = true
                outcomeBadge?.hidden = true
                outcomeDetails?.hidden = true
                statusLine?.textContent = strings["status_play_hint"]
            }
            GameStatus.LEVEL_WON -> {
                outcomeBar?.hidden = false
                outcomeBar?.setAttribute("data-outcome", "won")
                outcomeText?.textContent = strings.contentFormat("game_level_complete_toast", state.levelNumber)
                outcomeBadge?.hidden = true
                outcomeDetails?.hidden = true
                outcomePrimary?.textContent = strings.content("game_next_level")
                outcomeSecondary?.hidden = true
                statusLine?.textContent = strings["status_won_hint"]
            }
            GameStatus.GAME_OVER -> {
                outcomeBar?.hidden = false
                outcomeBar?.setAttribute("data-outcome", "lost")
                val summary = state.runSummary
                if (summary != null) {
                    outcomeText?.textContent = strings.content("run_summary_title")
                    outcomeBadge?.hidden = !summary.isNewPersonalBest
                    outcomeBadge?.textContent = if (summary.isNewPersonalBest) strings.content("run_summary_new_best") else ""
                    outcomeDetails?.hidden = false
                    outcomeDetails?.textContent = listOf(
                        strings.contentFormat("run_summary_score", summary.score),
                        strings.contentFormat("run_summary_level", summary.levelReached),
                        strings.contentFormat("run_summary_turns", summary.turns),
                        strings.contentFormat("run_summary_walls", summary.wallPushes),
                        strings.contentFormat("run_summary_shadows", summary.shadowsCrushed),
                    ).joinToString(" | ")
                } else {
                    outcomeText?.textContent = strings.content("game_status_game_over")
                    outcomeBadge?.hidden = true
                    outcomeDetails?.hidden = true
                }
                outcomePrimary?.textContent = strings.content("game_restart_level")
                outcomeSecondary?.hidden = false
                outcomeSecondary?.textContent = strings.content("game_new_game")
                statusLine?.textContent = strings["status_lost_hint"]
            }
        }

        val playerPos = state.levelState.player.position
        val boardSummary = strings.contentFormat(
            "game_board_accessibility_summary",
            strings.content("game_cell_player"),
            playerPos.row + 1,
            playerPos.col + 1,
            state.levelState.board.width,
            state.levelState.board.height,
        )
        canvas.setAttribute("aria-label", "${strings.content("game_board_content_description")}. $boardSummary")

        refreshAboutContent()
        diagnostics.applyStrings(strings)
        renderer.render(state)
        syncAutoAdvance(state)
    }

    private fun syncAutoAdvance(state: WebGameState) {
        if (state.status != GameStatus.LEVEL_WON) {
            cancelAutoAdvance()
            return
        }
        val targetBoardKey = state.boardKey
        if (autoAdvanceTimer != null && scheduledAutoAdvanceBoardKey == targetBoardKey) return
        cancelAutoAdvance()
        scheduledAutoAdvanceBoardKey = targetBoardKey
        autoAdvanceTimer = window.setTimeout({
            autoAdvanceTimer = null
            scheduledAutoAdvanceBoardKey = null
            val before = session.state
            val after = session.autoAdvanceIfUnchanged(targetBoardKey)
            if (after != before) {
                refreshAll()
            }
        }, AUTO_ADVANCE_DELAY_MS)
    }

    private fun cancelAutoAdvance() {
        autoAdvanceTimer?.let(window::clearTimeout)
        autoAdvanceTimer = null
        scheduledAutoAdvanceBoardKey = null
    }

    private fun refreshSiteLinks() {
        val prefix = strings.sitePathPrefix
        val labels = strings.siteNavigation
        siteLinks?.setAttribute("aria-label", labels.label)
        siteHome?.apply {
            href = "$prefix/"
            textContent = labels.home
        }
        siteGuide?.apply {
            href = "$prefix/guide/"
            textContent = strings.content("game_help_title")
        }
        sitePrivacy?.apply {
            href = "$prefix/privacy/"
            textContent = labels.privacy
        }
    }

    private fun refreshAboutContent() {
        aboutTitle?.textContent = strings["about_title"]
        aboutAppName?.textContent = strings.content("game_title")
        aboutDescription?.textContent = strings["about_description"]
        aboutVersion?.textContent = strings.format(
            "about_version",
            stamp.appVersion,
            stamp.rulesVersion,
            stamp.contentVersion,
            stamp.contentManifestHash.take(SHORT_HASH_LEN),
        )
        aboutAuthor?.innerHTML = ""
        aboutAuthor?.let { el ->
            val label = document.createTextNode("${strings["about_author_label"]}: ${WebStrings.AUTHOR_NAME} - ")
            val link = document.createElement("a") as HTMLAnchorElement
            link.href = WebStrings.AUTHOR_SITE
            link.target = "_blank"
            link.rel = "noopener noreferrer"
            link.textContent = WebStrings.AUTHOR_SITE
            el.appendChild(label)
            el.appendChild(link)
        }
        aboutCompanionsHeading?.textContent = strings["about_companions_label"]
        aboutCompanionsText?.textContent = strings["about_companions_text"]
        aboutSupportHeading?.textContent = strings["about_support_label"]
        aboutPrivacySummary?.textContent = strings["about_privacy_summary"]
        aboutSupportContact?.textContent = strings.format("about_support_contact", SupportConfig.SUPPORT_EMAIL)
        aboutSupportResponse?.textContent = strings["about_support_response"]
        aboutSupportRetention?.textContent = strings["about_support_retention"]
        aboutPrivacyLink?.textContent = strings.siteNavigation.privacy
        aboutIssuesLink?.textContent = strings["about_issues_link"]
        if (WebBuildInfo.PUBLIC_SURFACES_LIVE) {
            aboutLiveLinks?.hidden = false
            aboutPrivacyLink?.href = "${SupportConfig.WEB_ORIGIN}${strings.sitePathPrefix}/privacy/"
            aboutIssuesLink?.href = SupportConfig.ISSUE_TRACKER_URL
        } else {
            aboutLiveLinks?.hidden = true
        }
        aboutDiagOpen?.textContent = strings["action_export_diagnostics"]
        aboutClose?.textContent = strings["action_close"]
    }

    private fun populateHelpContent() {
        helpClose.textContent = strings["action_close"]
        helpOverview.textContent = strings["help_overview"]
        val body = helpBody
        body.innerHTML = ""
        if (helpTopic != HelpTopic.GAME) {
            val label = when (helpTopic) {
                HelpTopic.ABOUT -> "about_title"
                HelpTopic.DIAGNOSTICS -> "diag_title"
                HelpTopic.GAME -> error("The game has its own help content.")
            }
            helpTitle?.textContent = strings[label]
            val entries = if (helpTopic == HelpTopic.ABOUT) {
                listOf("about_companions_label", "about_companions_text", "about_support_label",
                    "about_privacy_summary", "action_export_diagnostics", "diag_privacy_notice")
            } else {
                listOf("diag_privacy_notice", "diag_entries_label", "diag_preview_label",
                    "diag_share_btn", "diag_copy_btn", "diag_mailto_btn")
            }
            entries.forEach { key ->
                val paragraph = document.createElement("p")
                paragraph.textContent = strings[key]
                body.appendChild(paragraph)
            }
            return
        }
        helpTitle?.textContent = strings.content("game_help_title")
        val mod = ContentMods.byGameMode(session.state.mode.name)
            ?: ContentMods.byGameMode(GameMode.CLASSIC.name)
        if (mod != null) {
            val intro = document.createElement("p")
            intro.textContent = strings.content(mod.helpStringKeys.intro)
            body.appendChild(intro)

            val rulesHeading = document.createElement("h3")
            rulesHeading.textContent = strings.content("game_help_rules_title")
            body.appendChild(rulesHeading)

            val rules = strings.content(mod.helpStringKeys.rules).lines() +
                strings.content("game_help_notes").lines() +
                GameMode.entries.map(::modeDescription)
            rules.filter { it.isNotBlank() }
                .forEach { line ->
                    val p = document.createElement("p")
                    p.textContent = line
                    body.appendChild(p)
                }

            val legendHeading = document.createElement("h3")
            legendHeading.textContent = strings.content("game_help_legend_title")
            body.appendChild(legendHeading)

            val legendList = document.createElement("ul")
            legendList.className = "knc-legend-list"
            val entries = listOf(
                mod.assets.legendPlayer to mod.helpStringKeys.legendPlayer,
                mod.assets.legendKryvavitsa to mod.helpStringKeys.legendKryvavitsa,
                mod.assets.legendShadow to mod.helpStringKeys.legendShadow,
                mod.assets.legendExit to mod.helpStringKeys.legendExit,
                mod.assets.legendWall to mod.helpStringKeys.legendWall,
            )
            val artwork = renderer.visibleHistoricalArtwork
            val historicalPaths = artwork?.let {
                listOf(listOf(it.player), listOf(it.kryvavitsa), it.shadows, listOf(it.exit), listOf(it.wall))
            }
            entries.forEachIndexed { index, (assetId, textKey) ->
                val li = document.createElement("li")
                li.className = "knc-legend-item"
                val paths = historicalPaths?.get(index) ?: listOfNotNull(ContentCatalog.assetById(assetId)?.svgPath)
                val icons = document.createElement("span")
                icons.className = "knc-legend-icons"
                paths.forEach { path ->
                    val img = document.createElement("img")
                    img.setAttribute("src", "knc-content/$path")
                    img.setAttribute("alt", "")
                    img.setAttribute("width", "24")
                    img.setAttribute("height", "24")
                    if (historicalPaths != null) img.className = "knc-pixel-art"
                    icons.appendChild(img)
                }
                li.appendChild(icons)
                val span = document.createElement("span")
                span.textContent = strings.content(textKey)
                li.appendChild(span)
                legendList.appendChild(li)
            }
            body.appendChild(legendList)
        }

        val keysHeading = document.createElement("h3")
        keysHeading.textContent = strings["help_keys_title"]
        body.appendChild(keysHeading)

        val keysList = document.createElement("ul")
        keysList.className = "knc-keys-list"
        HELP_KEY_LINES.forEach { key ->
            val li = document.createElement("li")
            li.textContent = strings[key]
            keysList.appendChild(li)
        }
        body.appendChild(keysList)
    }

    /** "Name - what it changes", shared by the mode choice and the help. */
    private fun modeDescription(mode: GameMode): String {
        val nameKey = "game_mode_${mode.name.lowercase()}"
        return "${strings.content(nameKey)} - ${strings.content("${nameKey}_hint")}"
    }

    private fun updateSelectOptionText(select: HTMLSelectElement, value: String, label: String) {
        val options = select.options
        for (i in 0 until options.length) {
            val opt = options.item(i) ?: continue
            if (opt.getAttribute("value") == value) {
                opt.textContent = label
                break
            }
        }
    }

    private fun openRankingsDialog() {
        if (!leaderboardClient.config.isActive) return
        refreshRankings()
        rankingsDialog?.asDynamic()?.showModal()
    }

    private fun refreshRankings(preserveDeletionNotice: Boolean = false) {
        val levelConfig = session.state.levelState.config
        val boardConfiguration = levelConfig.boardConfigurationId()
        if (!leaderboardClient.config.isActive) {
            rankingsState = rankingsState.copy(status = LeaderboardPanelLoadStatus.DISABLED)
            renderRankingsDialog()
            return
        }
        val preservedDeletionCount = if (preserveDeletionNotice) rankingsState.deletionRemovedCount else null
        if (!LeaderboardWire.isRankedBoardConfiguration(boardConfiguration)) {
            rankingsState = rankingsState.copy(
                gameType = levelConfig.gameType,
                boardConfiguration = boardConfiguration,
                status = LeaderboardPanelLoadStatus.UNRANKED_BOARD,
                entries = emptyList(),
                deletionRemovedCount = preservedDeletionCount,
            )
            renderRankingsDialog()
            return
        }
        rankingsState = rankingsState.copy(
            gameType = levelConfig.gameType,
            boardConfiguration = boardConfiguration,
            status = LeaderboardPanelLoadStatus.LOADING,
            guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
            deletionRemovedCount = preservedDeletionCount,
            updateHint = null,
        )
        renderRankingsDialog()
        leaderboardClient.fetchBoard(
            gameType = levelConfig.gameType,
            boardConfiguration = boardConfiguration,
            rulesVersion = stamp.rulesVersion,
        ) { outcome ->
            rankingsState = when (outcome) {
                is LeaderboardClientOutcome.Ok -> rankingsState.copy(
                    status = LeaderboardPanelLoadStatus.READY,
                    seasonId = outcome.value.seasonId,
                    entries = outcome.value.entries,
                    guestPseudonym = leaderboardClient.cachedGuest()?.pseudonym,
                )
                is LeaderboardClientOutcome.InactiveRulesVersion -> rankingsState.copy(
                    status = LeaderboardPanelLoadStatus.UPDATE_REQUIRED,
                    activeRulesVersions = outcome.activeRulesVersions,
                    updateHint = outcome.updateHint,
                )
                is LeaderboardClientOutcome.Refused,
                is LeaderboardClientOutcome.Unavailable -> rankingsState.copy(
                    status = LeaderboardPanelLoadStatus.UNAVAILABLE,
                )
                LeaderboardClientOutcome.Disabled -> rankingsState.copy(
                    status = LeaderboardPanelLoadStatus.DISABLED,
                )
            }
            renderRankingsDialog()
        }
    }

    private fun requestDeleteRankingsData() {
        openConfirmDialog(
            title = strings.content("leaderboard_delete_data"),
            message = strings.content("leaderboard_delete_confirm"),
            onConfirm = {
                leaderboardClient.deleteMyData { outcome ->
                    when (outcome) {
                        is LeaderboardClientOutcome.Ok -> {
                            rankingsState = rankingsState.copy(
                                guestPseudonym = null,
                                deletionRemovedCount = outcome.value.entriesRemoved,
                                lastSubmission = LeaderboardSubmissionFeedback.None,
                            )
                            refreshRankings(preserveDeletionNotice = true)
                        }
                        is LeaderboardClientOutcome.Unavailable -> {
                            rankingsState = rankingsState.copy(status = LeaderboardPanelLoadStatus.UNAVAILABLE)
                            renderRankingsDialog()
                        }
                        else -> Unit
                    }
                }
            },
            onCancel = {},
        )
    }

    private fun renderRankingsDialog() {
        val boardLabel = if (rankingsState.gameType == GameType.SQUARE_GROWING) {
            strings["board_square_short"]
        } else {
            strings["board_round_short"]
        }
        rankingsTitle?.textContent = strings.content("leaderboard_title")
        rankingsScope?.textContent = strings.contentFormat(
            "leaderboard_board_scope",
            "$boardLabel (${rankingsState.boardConfiguration}, r${rankingsState.rulesVersion})",
        )
        rankingsSeason?.hidden = rankingsState.seasonId.isBlank()
        rankingsSeason?.textContent = strings.contentFormat("leaderboard_season_label", rankingsState.seasonId)

        val pseudonym = rankingsState.guestPseudonym
        rankingsGuest?.hidden = pseudonym.isNullOrBlank()
        if (!pseudonym.isNullOrBlank()) {
            rankingsGuest?.textContent = strings.contentFormat("leaderboard_guest_label", pseudonym)
        }

        val removed = rankingsState.deletionRemovedCount
        val sub = rankingsState.lastSubmission
        val subText = when {
            removed != null -> strings.contentFormat("leaderboard_delete_done", removed)
            sub is LeaderboardSubmissionFeedback.Accepted ->
                strings.contentFormat("leaderboard_submission_accepted", sub.entry.pseudonym, sub.entry.score)
            sub is LeaderboardSubmissionFeedback.UpdateRequired ->
                sub.updateHint.ifBlank { strings.content("leaderboard_update_required") }
            else -> null
        }
        rankingsSubmission?.hidden = subText == null
        rankingsSubmission?.textContent = subText.orEmpty()

        rankingsRetry?.textContent = strings.content("leaderboard_retry")
        rankingsDelete?.textContent = strings.content("leaderboard_delete_data")
        rankingsClose?.textContent = strings["action_close"]

        rankingsList?.innerHTML = ""
        rankingsStatus?.textContent = when (rankingsState.status) {
            LeaderboardPanelLoadStatus.LOADING,
            LeaderboardPanelLoadStatus.IDLE -> strings.content("leaderboard_loading")
            LeaderboardPanelLoadStatus.UNAVAILABLE -> strings.content("leaderboard_unavailable")
            LeaderboardPanelLoadStatus.UPDATE_REQUIRED ->
                rankingsState.updateHint?.takeIf { it.isNotBlank() }
                    ?: strings.content("leaderboard_update_required")
            LeaderboardPanelLoadStatus.UNRANKED_BOARD -> strings.content("leaderboard_unranked_board")
            LeaderboardPanelLoadStatus.DISABLED -> strings.content("leaderboard_unavailable")
            LeaderboardPanelLoadStatus.READY -> {
                if (rankingsState.entries.isEmpty()) {
                    strings.content("leaderboard_empty")
                } else {
                    rankingsState.entries.forEachIndexed { index, entry ->
                        val li = document.createElement("li")
                        li.textContent = strings.contentFormat(
                            "leaderboard_entry_row",
                            index + 1,
                            entry.pseudonym,
                            entry.score,
                            entry.moves,
                        )
                        rankingsList?.appendChild(li)
                    }
                    ""
                }
            }
        }
    }

    private fun openRecordsDialog() {
        recordsSelectedType = session.state.gameType
        renderRecordsDialog()
        recordsDialog?.asDynamic()?.showModal()
    }

    private fun requestResetPersonalRecords() {
        recordsDialog?.asDynamic()?.close()
        openConfirmDialog(
            title = strings.content("records_reset"),
            message = strings.content("records_reset_confirm"),
            onConfirm = {
                session.resetPersonalRecords()
                refreshAll()
                openRecordsDialog()
            },
            onCancel = {
                openRecordsDialog()
            },
        )
    }

    private fun renderRecordsDialog() {
        recordsTitle?.textContent = strings.content("records_title")
        recordsTabSquare?.textContent = strings["board_square_short"]
        recordsTabRound?.textContent = strings["board_round_short"]
        recordsTabSquare?.classList?.toggle("knc-btn-primary", recordsSelectedType == GameType.SQUARE_GROWING)
        recordsTabRound?.classList?.toggle("knc-btn-primary", recordsSelectedType == GameType.ROUND_FIXED)
        recordsReset?.textContent = strings.content("records_reset")
        recordsClose?.textContent = strings["action_close"]

        val section = session.state.personalRecords.forGameType(recordsSelectedType)
        recordsLifetimeList?.innerHTML = ""
        recordsRunsList?.innerHTML = ""

        if (section.isEmpty) {
            recordsEmpty?.hidden = false
            recordsEmpty?.textContent = strings.content("records_empty")
            recordsLifetimeHeading?.hidden = true
            recordsRunsHeading?.hidden = true
            return
        }

        recordsEmpty?.hidden = true
        recordsLifetimeHeading?.hidden = false
        recordsLifetimeHeading?.textContent = strings.content("records_lifetime_heading")

        val lifetimeLines = buildList {
            add(strings.contentFormat("records_best_score", section.bestScore))
            if (section.hasFinishedRuns) {
                add(strings.contentFormat("records_deepest_level", section.deepestLevel))
                add(strings.contentFormat("records_longest_streak", section.longestStreak))
                add(strings.contentFormat("records_total_games", section.totalGames))
                add(strings.contentFormat("records_total_shadows", section.totalShadowsCrushed))
            }
        }
        lifetimeLines.forEach { line ->
            val li = document.createElement("li")
            li.textContent = line
            recordsLifetimeList?.appendChild(li)
        }

        if (section.topRuns.isNotEmpty()) {
            recordsRunsHeading?.hidden = false
            recordsRunsHeading?.textContent = strings.content("records_top_runs_heading")
            section.topRuns.forEachIndexed { index, run ->
                val li = document.createElement("li")
                li.textContent = strings.contentFormat(
                    "records_run_row",
                    index + 1,
                    PersonalRecordsStore.formatEpochDate(run.completedAtEpochMillis),
                    run.score,
                    run.levelReached,
                    run.turns,
                )
                recordsRunsList?.appendChild(li)
            }
        } else {
            recordsRunsHeading?.hidden = true
        }
    }

    private fun isAnyDialogOpen(): Boolean =
        listOf(helpDialog, aboutDialog, confirmDialog, diagnosticDialog, rankingsDialog, recordsDialog)
            .any { it?.asDynamic()?.open as? Boolean == true }

    private fun isTextInputTarget(target: Any?): Boolean {
        val tagName = (target?.asDynamic()?.tagName as? String)?.uppercase() ?: return false
        return tagName in INPUT_TAG_NAMES
    }

    private companion object {
        const val SHORT_HASH_LEN = 8
        const val AUTO_ADVANCE_DELAY_MS = 1_000
        val INPUT_TAG_NAMES = setOf("INPUT", "TEXTAREA", "SELECT", "OPTION")
        val HELP_KEY_LINES = listOf(
            "help_keys_move",
            "help_keys_skip",
            "help_keys_continue",
            "help_keys_restart",
            "help_keys_new_game",
            "help_keys_modes",
            "help_keys_help",
        )
    }
}
