package com.sza.knc.android.ui.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import androidx.core.view.updateLayoutParams
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.loadBitmaps

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.sza.knc.android.R
import com.sza.knc.android.databinding.ActivityGameHelpBinding
import com.sza.knc.android.ui.game.helpers.GameHelpContentResolver
import com.sza.knc.android.ui.game.helpers.GameModeMenuManager
import com.sza.knc.android.util.applySystemBarAndCutoutInsets
import com.sza.knc.android.util.applySystemBarIconContrast
import com.sza.knc.content.ContentHelp
import com.sza.knc.content.R as ContentR
import com.sza.knc.core.game.GameMode

class GameHelpActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameHelpBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarAndCutoutInsets(binding.root)
        applySystemBarIconContrast()

        showHelp(intent)
        ViewCompat.setAccessibilityHeading(binding.txtGameHelpTitle, true)
        ViewCompat.setAccessibilityHeading(binding.txtGameHelpLegendTitle, true)
        ViewCompat.setAccessibilityHeading(binding.txtGameHelpRulesTitle, true)

        if (savedInstanceState == null) {
            binding.btnGameHelpBack.requestFocus()
        }

        binding.btnGameHelpBack.setOnClickListener { finish() }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finish()
                }
            },
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showHelp(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBarIconContrast()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((event.keyCode == KeyEvent.KEYCODE_ESCAPE || event.keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                event.keyCode == KeyEvent.KEYCODE_F1) &&
            event.hasNoModifiers()
        ) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                finish()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun showHelp(intent: Intent) {
        val target = ContentHelp.resolve(
            intent.getStringExtra(EXTRA_SURFACE) ?: "android.MainActivity",
            intent.getStringExtra(EXTRA_ANCHOR),
        )
        val topic = when (target?.id) {
            "android-about" -> when (target.anchor) {
                "watch" -> R.string.about_companion_label to listOf(R.string.about_companion_watch_text)
                "privacy" -> R.string.about_privacy_link to listOf(R.string.about_privacy_summary)
                "diagnostics" -> R.string.action_export_diagnostics to listOf(R.string.diag_privacy_notice)
                else -> R.string.about_title to listOf(
                    R.string.about_description, R.string.about_companion_watch_text,
                    R.string.about_privacy_summary, R.string.about_support_retention,
                )
            }
            "android-diagnostics" -> when (target.anchor) {
                "save" -> R.string.diag_action_save to listOf(R.string.diag_help_save)
                "share" -> R.string.diag_action_share to listOf(R.string.diag_help_share, R.string.diag_privacy_notice)
                else -> R.string.diag_title to listOf(
                    R.string.diag_privacy_notice, R.string.diag_help_save, R.string.diag_help_share,
                )
            }
            else -> when (target?.anchor) {
                "mode" -> ContentR.string.game_mode_picker_title to listOf(
                    ContentR.string.game_help_visual_mode, ContentR.string.game_help_feedback,
                )
                "board" -> R.string.game_type_picker_title to listOf(ContentR.string.game_help_board_type)
                else -> null
            }
        }
        val showRules = topic == null
        binding.gameHelpLegend.root.isVisible = showRules
        binding.txtGameHelpLegendTitle.isVisible = showRules
        binding.txtGameHelpRulesTitle.isVisible = showRules
        binding.txtGameHelpRules.isVisible = showRules
        if (topic != null) {
            binding.txtGameHelpTitle.setText(topic.first)
            binding.txtGameHelpIntro.text = topic.second.joinToString("\n\n") { getString(it) }
        } else {
            binding.txtGameHelpTitle.setText(ContentR.string.game_help_title)
            applyMode(intent.getStringExtra(EXTRA_MODE))
        }
        binding.scrollGameHelp.scrollTo(0, 0)
    }

    private fun applyMode(rawModeName: String?) {
        val content = GameHelpContentResolver.resolve(rawModeName)

        binding.txtGameHelpIntro.setText(content.introRes)
        val modes = GameMode.entries.joinToString("\n") { GameModeMenuManager.describe(this, it) }
        binding.txtGameHelpRules.text =
            listOf(getString(content.rulesRes), getString(ContentR.string.game_help_notes), modes).joinToString("\n")

        val legend = binding.gameHelpLegend
        val iconSize = resources.getDimensionPixelSize(R.dimen.icon_size_small)
        legend.icLegendShadow.updateLayoutParams { width = iconSize }
        legend.icLegendPlayer.setImageResource(content.playerIconRes)
        legend.txtLegendPlayer.setText(content.playerLabelRes)
        legend.icLegendKryvavitsa.setImageResource(content.kryvavitsaIconRes)
        legend.txtLegendKryvavitsa.setText(content.kryvavitsaLabelRes)
        legend.icLegendShadow.setImageResource(content.shadowIconRes)
        legend.txtLegendShadow.setText(content.shadowLabelRes)
        legend.icLegendExit.setImageResource(content.exitIconRes)
        legend.txtLegendExit.setText(content.exitLabelRes)
        legend.icLegendWall.setImageResource(content.wallIconRes)
        legend.txtLegendWall.setText(content.wallLabelRes)
        val artwork = HistoricalArtwork.forMode(GameMode.fromStorageName(rawModeName).name) ?: return
        val frames = artwork.loadBitmaps(resources) ?: return
        listOf(
            legend.icLegendPlayer to artwork.player,
            legend.icLegendKryvavitsa to artwork.kryvavitsa,
            legend.icLegendShadow to artwork.shadows.first(),
            legend.icLegendExit to artwork.exit,
            legend.icLegendWall to artwork.wall,
        ).forEach { (view, path) ->
            view.setImageDrawable(BitmapDrawable(resources, frames.getValue(path)).apply { isFilterBitmap = false })
        }
        if (artwork.shadows.size > 1) {
            val portraits = artwork.shadows.map(frames::getValue)
            val first = portraits.first()
            val strip = Bitmap.createBitmap(first.width * portraits.size, first.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip)
            portraits.forEachIndexed { index, bitmap -> canvas.drawBitmap(bitmap, (index * first.width).toFloat(), 0f, null) }
            legend.icLegendShadow.updateLayoutParams { width = iconSize * portraits.size }
            legend.icLegendShadow.setImageDrawable(BitmapDrawable(resources, strip).apply { isFilterBitmap = false })
        }
    }

    companion object {
        const val EXTRA_MODE = "extra_game_mode"
        const val EXTRA_SURFACE = "extra_help_surface"
        const val EXTRA_ANCHOR = "extra_help_anchor"
    }
}
