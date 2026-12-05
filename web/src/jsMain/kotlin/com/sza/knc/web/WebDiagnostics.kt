package com.sza.knc.web

import com.sza.knc.core.BuildStamp
import com.sza.knc.core.diagnostics.DiagnosticBundle
import com.sza.knc.core.diagnostics.DiagnosticBundleBuilder
import com.sza.knc.core.diagnostics.DiagnosticEnvironment
import com.sza.knc.core.diagnostics.DiagnosticVolumeMetrics
import com.sza.knc.core.diagnostics.SupportConfig
import kotlin.js.Date
import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Uint8Array
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag
import org.w3c.files.File
import org.w3c.files.FilePropertyBag

/**
 * Wires the pre-send diagnostic bundle dialog (`knc-diag-dialog`) using live session metrics,
 * redacted preview, clipboard copy, browser share sheet, and ZIP download fallback.
 */
class WebDiagnostics(
    private val stamp: BuildStamp,
    private val stateProvider: () -> WebGameState,
    private val stringsProvider: () -> WebStrings,
    private val store: WebStateStore,
    private val log: WebSessionLog,
) {
    private val diagDialog = document.getElementById("knc-diag-dialog")
    private val titleEl = document.getElementById("knc-diag-title")
    private val noticeEl = document.getElementById("knc-diag-notice")
    private val fileInfoEl = document.getElementById("knc-diag-file-info")
    private val entriesLabelEl = document.getElementById("knc-diag-entries-label")
    private val entriesEl = document.getElementById("knc-diag-entries")
    private val previewLabelEl = document.getElementById("knc-diag-preview-label")
    private val previewEl = document.getElementById("knc-diag-preview")
    private val statusEl = document.getElementById("knc-diag-status")
    private val mailtoEl = document.getElementById("knc-diag-mailto") as? HTMLAnchorElement
    private val shareBtn = document.getElementById("knc-diag-share") as? HTMLButtonElement
    private val copyBtn = document.getElementById("knc-diag-copy") as? HTMLButtonElement
    private val cancelBtn = document.getElementById("knc-diag-cancel") as? HTMLButtonElement

    private var activeBundle: DiagnosticBundle? = null
    private var activeObjectUrl: String? = null

    fun attach() {
        document.getElementById("knc-diag-open")?.addEventListener("click", {
            open()
        })

        copyBtn?.addEventListener("click", {
            val bundle = activeBundle ?: return@addEventListener
            val strings = stringsProvider()
            val clipboard = window.navigator.asDynamic().clipboard
            if (clipboard != null) {
                clipboard.writeText(bundle.envelopeJson)
                statusEl?.textContent = strings["diag_copied_status"]
            } else {
                statusEl?.textContent = strings["diag_no_clipboard_status"]
            }
        })

        shareBtn?.addEventListener("click", {
            val bundle = activeBundle ?: return@addEventListener
            val strings = stringsProvider()
            val blob = byteArrayToZipBlob(bundle.zipBytes)
            val file = File(arrayOf(blob), bundle.fileName, FilePropertyBag(type = "application/zip"))
            val nav = window.navigator.asDynamic()
            val sharePayload = js("({})")
            sharePayload.files = arrayOf(file)
            sharePayload.title = SupportConfig.diagnosticSubject("Web", stamp.appVersion)

            val canShare = try {
                nav.canShare != null && (nav.canShare(sharePayload) as? Boolean == true)
            } catch (_: Throwable) {
                false
            }

            if (canShare && !bundle.exceedsMailCeiling) {
                nav.share(sharePayload)
                statusEl?.textContent = strings.format("diag_shared_status", bundle.fileName)
                return@addEventListener
            }

            activeObjectUrl?.let { URL.revokeObjectURL(it) }
            val url = URL.createObjectURL(blob)
            activeObjectUrl = url
            val downloadAnchor = document.createElement("a") as HTMLAnchorElement
            downloadAnchor.href = url
            downloadAnchor.download = bundle.fileName
            document.body?.appendChild(downloadAnchor)
            downloadAnchor.click()
            document.body?.removeChild(downloadAnchor)

            mailtoEl?.href = SupportConfig.mailtoUri(
                edition = "Web",
                version = stamp.appVersion,
                bodyHint = "Please attach ${bundle.fileName} downloaded from KnC.",
            )
            mailtoEl?.hidden = bundle.exceedsMailCeiling
            statusEl?.textContent = if (bundle.exceedsMailCeiling) {
                strings.format("diag_downloaded_ceiling_status", bundle.fileName)
            } else {
                strings.format("diag_downloaded_mail_status", bundle.fileName, SupportConfig.SUPPORT_EMAIL)
            }
        })

        cancelBtn?.addEventListener("click", {
            cleanupTemp()
            diagDialog?.asDynamic()?.close()
        })

        diagDialog?.addEventListener("close", {
            cleanupTemp()
        })
    }

    fun applyStrings(strings: WebStrings) {
        titleEl?.textContent = strings["diag_title"]
        noticeEl?.textContent = strings["diag_privacy_notice"]
        entriesLabelEl?.textContent = strings["diag_entries_label"]
        previewLabelEl?.textContent = strings["diag_preview_label"]
        shareBtn?.textContent = strings["diag_share_btn"]
        copyBtn?.textContent = strings["diag_copy_btn"]
        mailtoEl?.textContent = strings["diag_mailto_btn"]
        cancelBtn?.textContent = strings["action_cancel"]
    }

    private fun open() {
        cleanupTemp()
        val strings = stringsProvider()
        applyStrings(strings)
        val bundle = buildBundle(strings)
        activeBundle = bundle
        fileInfoEl?.textContent = strings.format("diag_file_info", bundle.fileName, bundle.totalBytes)
        entriesEl?.innerHTML = ""
        bundle.entries.forEach { entry ->
            val li = document.createElement("li")
            val noteSuffix = entry.note?.let { " ($it)" }.orEmpty()
            li.textContent = "${entry.name} (${entry.byteSize} B)$noteSuffix"
            entriesEl?.appendChild(li)
        }
        previewEl?.textContent = bundle.previewText
        statusEl?.textContent = ""
        shareBtn?.disabled = false
        diagDialog?.asDynamic()?.showModal()
    }

    private fun cleanupTemp() {
        activeObjectUrl?.let { URL.revokeObjectURL(it) }
        activeObjectUrl = null
        activeBundle = null
        mailtoEl?.hidden = true
    }

    private fun buildBundle(strings: WebStrings): DiagnosticBundle {
        val now = Date()
        val state = stateProvider()
        val env = DiagnosticEnvironment(
            appId = "${SupportConfig.WEB_ORIGIN}/play/",
            appVersion = stamp.appVersion,
            build = "r${stamp.rulesVersion}/c${stamp.contentVersion}",
            edition = "web",
            rulesVersion = stamp.rulesVersion,
            contentVersion = stamp.contentVersion,
            contentManifestHash = stamp.contentManifestHash,
            os = window.navigator.platform.ifBlank { "Browser" },
            arch = "js",
            dpiScale = window.devicePixelRatio,
            locale = strings.locale,
            generatedUtc = now.toISOString(),
        )
        val metrics = DiagnosticVolumeMetrics(
            savedGamesCount = store.savedGamesCount(),
            activeLevel = state.levelNumber,
            activeGameType = state.gameType.name,
            activeMode = state.mode.name,
            logEntriesCount = log.count(),
            unreadableBackupsCount = store.unreadableBackupsCount(),
        )
        val rawLogText = (listOf("ua=${window.navigator.userAgent}") + log.entries()).joinToString("\n")
        return DiagnosticBundleBuilder.build(
            environment = env,
            metrics = metrics,
            rawLogs = listOf("web-session.log" to rawLogText),
            stampForFileName = formatUtcStamp(now),
        )
    }

    private fun formatUtcStamp(now: Date): String {
        fun pad2(n: Int): String = n.toString().padStart(2, '0')
        return "${now.getUTCFullYear()}${pad2(now.getUTCMonth() + 1)}${pad2(now.getUTCDate())}-" +
            "${pad2(now.getUTCHours())}${pad2(now.getUTCMinutes())}${pad2(now.getUTCSeconds())}"
    }

    private fun byteArrayToZipBlob(bytes: ByteArray): Blob {
        val uint8 = Uint8Array(bytes.size)
        val dyn = uint8.asDynamic()
        for (i in bytes.indices) {
            dyn[i] = bytes[i].toInt() and 0xFF
        }
        return Blob(arrayOf(uint8), BlobPropertyBag(type = "application/zip"))
    }
}
