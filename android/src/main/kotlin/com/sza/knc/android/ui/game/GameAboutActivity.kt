package com.sza.knc.android.ui.game

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sza.knc.android.BuildConfig
import com.sza.knc.android.R
import com.sza.knc.android.databinding.ActivityGameAboutBinding
import com.sza.knc.android.diagnostics.AndroidDiagnosticsExporter
import com.sza.knc.android.diagnostics.PreparedAndroidDiagnostics
import com.sza.knc.android.ui.game.helpers.HelpLayerController
import com.sza.knc.android.ui.game.helpers.HelpLayerItem
import com.sza.knc.android.util.applySystemBarAndCutoutInsets
import com.sza.knc.android.util.applySystemBarIconContrast
import com.sza.knc.android.util.handleHelpShortcut
import com.sza.knc.android.util.setHelpTitle
import com.sza.knc.android.util.setHelpTooltip
import com.sza.knc.content.ContentHelp
import com.sza.knc.core.diagnostics.SupportConfig
import com.sza.knc.core.game.GameMode

class GameAboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameAboutBinding
    private lateinit var helpLayer: HelpLayerController
    private var pendingDiagnostics: PreparedAndroidDiagnostics? = null
    private var keepPendingForDocumentPicker = false

    private val saveDiagnosticsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        keepPendingForDocumentPicker = false
        val prepared = pendingDiagnostics
        if (uri != null && prepared != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(prepared.bundle.zipBytes)
                }
                Toast.makeText(this, R.string.diag_saved_status, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, R.string.diag_error_status, Toast.LENGTH_SHORT).show()
            }
        }
        AndroidDiagnosticsExporter.discardTemp(prepared)
        pendingDiagnostics = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarAndCutoutInsets(binding.root)
        applySystemBarIconContrast()

        val mode = GameMode.fromStorageName(intent.getStringExtra(EXTRA_MODE))
        binding.txtGameAboutVersion.text = getString(R.string.about_version_format, BuildConfig.VERSION_NAME)
        binding.txtGameAboutAuthorSite.setOnClickListener {
            openExternalUrl(getString(R.string.about_author_site))
        }
        val companionWatchUrl = getString(R.string.about_companion_watch_url).trim()
        if (companionWatchUrl.isNotEmpty()) {
            binding.txtGameAboutCompanionWatchLink.text = companionWatchUrl
            binding.txtGameAboutCompanionWatchLink.visibility = View.VISIBLE
            binding.txtGameAboutCompanionWatchLink.setOnClickListener {
                openExternalUrl(companionWatchUrl)
            }
        } else {
            binding.txtGameAboutCompanionWatchLink.visibility = View.GONE
        }
        binding.txtGameAboutSupportContact.text = getString(R.string.about_support_contact, SupportConfig.SUPPORT_EMAIL)
        if (BuildConfig.PUBLIC_SURFACES_LIVE) {
            binding.txtGameAboutPrivacyLink.visibility = View.VISIBLE
            binding.txtGameAboutPrivacyLink.setOnClickListener {
                openExternalUrl(SupportConfig.PRIVACY_POLICY_URL)
            }
            binding.txtGameAboutIssuesLink.visibility = View.VISIBLE
            binding.txtGameAboutIssuesLink.setOnClickListener {
                openExternalUrl(SupportConfig.ISSUE_TRACKER_URL)
            }
        } else {
            binding.txtGameAboutPrivacyLink.visibility = View.GONE
            binding.txtGameAboutIssuesLink.visibility = View.GONE
        }
        binding.btnGameAboutDiagnostics.setOnClickListener {
            openDiagnosticsPreview(mode)
        }
        helpLayer = HelpLayerController(findViewById(android.R.id.content), binding.btnGameAboutHelp)
        binding.btnGameAboutHelp.setHelpTooltip()
        binding.btnGameAboutHelp.setOnClickListener {
            openAboutHelpLayer()
        }
        binding.btnGameAboutBack.setOnClickListener { finish() }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (::helpLayer.isInitialized && helpLayer.isOpen) {
                        helpLayer.dismiss()
                    } else {
                        finish()
                    }
                }
            },
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!keepPendingForDocumentPicker) {
            AndroidDiagnosticsExporter.discardTemp(pendingDiagnostics)
            pendingDiagnostics = null
        }
    }

    private fun openDiagnosticsPreview(mode: GameMode) {
        AndroidDiagnosticsExporter.discardTemp(pendingDiagnostics)
        val prepared = try {
            AndroidDiagnosticsExporter.prepare(this, mode)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.diag_error_status, Toast.LENGTH_SHORT).show()
            return
        }
        pendingDiagnostics = prepared
        val entryLines = prepared.bundle.entries.joinToString("\n") { entry ->
            val noteSuffix = entry.note?.let { " ($it)" }.orEmpty()
            "- ${entry.name} [${entry.byteSize} B]$noteSuffix"
        }
        val body = buildString {
            appendLine(getString(R.string.diag_privacy_notice))
            appendLine()
            appendLine(getString(R.string.diag_file_info, prepared.bundle.fileName, prepared.bundle.totalBytes))
            if (prepared.bundle.exceedsMailCeiling) {
                appendLine(getString(R.string.diag_ceiling_notice))
            }
            appendLine()
            appendLine(entryLines)
            appendLine()
            append(prepared.bundle.previewText)
        }

        var dialogRef: AlertDialog? = null
        var diagHelpLayer: HelpLayerController? = null
        fun showDiagHelp(anchor: String? = null) {
            val dialog = dialogRef ?: return
            val decor = dialog.window?.decorView as? ViewGroup ?: return
            val controller = diagHelpLayer ?: HelpLayerController(decor, dialog.findViewById(R.id.dialogHelp)).also {
                diagHelpLayer = it
            }
            if (controller.isOpen) {
                controller.dismiss()
                return
            }
            val target = ContentHelp.resolve("android.diag_title", anchor) ?: return
            val items = buildList {
                dialog.findViewById<View>(android.R.id.message)?.let {
                    add(
                        HelpLayerItem(
                            anchor = "preview",
                            view = it,
                            label = getString(R.string.help_diag_preview_label),
                            explanation = getString(R.string.help_diag_preview_desc),
                        ),
                    )
                }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.let {
                    add(
                        HelpLayerItem(
                            anchor = "save",
                            view = it,
                            label = getString(R.string.diag_action_save),
                            explanation = getString(R.string.diag_help_save),
                        ),
                    )
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.let {
                    add(
                        HelpLayerItem(
                            anchor = "share",
                            view = it,
                            label = getString(R.string.diag_action_share),
                            explanation = getString(R.string.diag_help_share),
                        ),
                    )
                }
            }
            controller.show(
                title = getString(R.string.diag_title),
                overviewText = getString(R.string.diag_privacy_notice),
                items = items,
                initialAnchor = target.anchor,
            )
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setHelpTitle(
                R.string.diag_title,
                openFocusedHelp = { focused ->
                    val anchor = when (focused?.id) {
                        android.R.id.button1 -> "share"
                        android.R.id.button3 -> "save"
                        android.R.id.message -> "preview"
                        else -> null
                    }
                    showDiagHelp(anchor)
                },
                onKeyIntercept = { _, event -> diagHelpLayer?.handleKeyEvent(event) == true },
            ) {
                showDiagHelp()
            }
            .setMessage(body)
            .setNegativeButton(R.string.action_cancel) { dialog, _ ->
                dialog.dismiss()
            }
            .setNeutralButton(R.string.diag_action_save) { _, _ ->
                keepPendingForDocumentPicker = true
                saveDiagnosticsLauncher.launch(prepared.bundle.fileName)
            }
            .setOnDismissListener {
                diagHelpLayer = null
                if (!keepPendingForDocumentPicker) {
                    AndroidDiagnosticsExporter.discardTemp(pendingDiagnostics)
                    pendingDiagnostics = null
                }
            }

        if (!prepared.bundle.exceedsMailCeiling) {
            builder.setPositiveButton(R.string.diag_action_share) { _, _ ->
                val shareIntent = AndroidDiagnosticsExporter.createShareOrEmailIntent(
                    context = this,
                    prepared = prepared,
                    chooserTitle = getString(R.string.diag_action_share),
                )
                try {
                    startActivity(shareIntent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.diag_no_share_app, Toast.LENGTH_SHORT).show()
                    AndroidDiagnosticsExporter.discardTemp(pendingDiagnostics)
                    pendingDiagnostics = null
                }
            }
        }
        dialogRef = builder.show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.btnGameAboutHelp.setHelpTooltip()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::helpLayer.isInitialized && helpLayer.handleKeyEvent(event)) return true
        return binding.btnGameAboutHelp.handleHelpShortcut(event) {
            val anchor = when (currentFocus) {
                binding.btnGameAboutBack -> "back"
                binding.txtGameAboutVersion -> "version"
                binding.txtGameAboutAuthorSite -> "author"
                binding.txtGameAboutCompanionWatch, binding.txtGameAboutCompanionWatchLink -> "watch"
                binding.txtGameAboutPrivacySummary -> "support"
                binding.txtGameAboutPrivacyLink -> "privacy"
                binding.txtGameAboutIssuesLink -> "issues"
                binding.btnGameAboutDiagnostics -> "diagnostics"
                else -> null
            }
            openAboutHelpLayer(anchor)
        } || super.dispatchKeyEvent(event)
    }

    private fun openAboutHelpLayer(anchor: String? = null) {
        val target = ContentHelp.resolve("android.GameAboutActivity", anchor) ?: return
        val items = listOf(
            HelpLayerItem(
                anchor = "back",
                view = binding.btnGameAboutBack,
                label = getString(R.string.action_back),
                explanation = getString(R.string.help_back_desc),
            ),
            HelpLayerItem(
                anchor = "version",
                view = binding.txtGameAboutVersion,
                label = getString(R.string.about_version_format, BuildConfig.VERSION_NAME),
                explanation = getString(R.string.help_about_version_desc),
            ),
            HelpLayerItem(
                anchor = "author",
                view = binding.txtGameAboutAuthorSite,
                label = getString(R.string.about_author_label),
                explanation = getString(R.string.help_about_author_desc),
            ),
            HelpLayerItem(
                anchor = "watch",
                view = binding.txtGameAboutCompanionWatch,
                label = getString(R.string.about_companion_label),
                explanation = getString(R.string.about_companion_watch_text),
            ),
            HelpLayerItem(
                anchor = "support",
                view = binding.txtGameAboutPrivacySummary,
                label = getString(R.string.about_support_label),
                explanation = getString(R.string.about_privacy_summary),
            ),
            HelpLayerItem(
                anchor = "privacy",
                view = binding.txtGameAboutPrivacyLink,
                label = getString(R.string.about_privacy_link),
                explanation = getString(R.string.help_about_privacy_desc),
            ),
            HelpLayerItem(
                anchor = "issues",
                view = binding.txtGameAboutIssuesLink,
                label = getString(R.string.about_issues_link),
                explanation = getString(R.string.help_about_issues_desc),
            ),
            HelpLayerItem(
                anchor = "diagnostics",
                view = binding.btnGameAboutDiagnostics,
                label = getString(R.string.action_export_diagnostics),
                explanation = getString(R.string.diag_privacy_notice),
            ),
        )
        helpLayer.show(
            title = getString(R.string.about_title),
            overviewText = getString(R.string.about_description),
            items = items,
            initialAnchor = target.anchor,
        )
    }

    private fun openExternalUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // Devices without a browser still display the readable URL text (ABOUT-PAGE rule 4).
        }
    }

    companion object {
        const val EXTRA_MODE = "extra_game_mode"
    }
}
