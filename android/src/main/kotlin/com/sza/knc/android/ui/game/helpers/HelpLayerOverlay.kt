package com.sza.knc.android.ui.game.helpers

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.ImageViewCompat
import com.google.android.material.color.MaterialColors
import com.sza.knc.android.R
import com.sza.knc.content.R as ContentR

internal data class HelpLayerItem(
    val anchor: String,
    val view: View,
    val label: String,
    val explanation: String,
    val disabledReason: String? = null,
)

internal class HelpLayerController(
    private val hostRoot: ViewGroup,
    private val helpButton: View?,
) {
    private var overlayRoot: FrameLayout? = null
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var previousFocus: View? = null
    private var savedAccessibility: List<Pair<View, Int>> = emptyList()

    val isOpen: Boolean get() = overlayRoot != null

    fun show(
        title: String,
        overviewText: String,
        items: List<HelpLayerItem>,
        initialAnchor: String?,
        fullHelpLabel: String? = null,
        onFullHelp: (() -> Unit)? = null,
    ) {
        dismiss()
        val context = hostRoot.context
        previousFocus = hostRoot.findFocus()
        savedAccessibility = (0 until hostRoot.childCount).map { idx ->
            val child = hostRoot.getChildAt(idx)
            val prev = child.importantForAccessibility
            child.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            child to prev
        }

        val surfaceColor = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            ContextCompat.getColor(context, R.color.knc_surface),
        )
        val onSurfaceColor = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurface,
            ContextCompat.getColor(context, R.color.knc_on_surface),
        )
        val primaryColor = MaterialColors.getColor(
            context,
            androidx.appcompat.R.attr.colorPrimary,
            ContextCompat.getColor(context, R.color.knc_primary),
        )
        val onPrimaryColor = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnPrimary,
            ContextCompat.getColor(context, R.color.knc_on_primary),
        )
        val scrimColor = ColorUtils.setAlphaComponent(
            ContextCompat.getColor(context, R.color.knc_widget_shadow),
            SCRIM_ALPHA,
        )

        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(scrimColor)
            isClickable = true
            isFocusable = false
            setOnClickListener { dismiss() }
        }

        val markerTargetPx = dp(context, MARKER_TARGET_DP)
        val markerInsetPx = dp(context, MARKER_INSET_DP)
        val strokePx = dp(context, 1)
        val selectedStrokePx = dp(context, 2)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val bg = GradientDrawable().apply {
                setColor(surfaceColor)
                setStroke(strokePx, onSurfaceColor)
                cornerRadius = dp(context, CARD_RADIUS_DP).toFloat()
            }
            background = bg
            val pad = dp(context, CARD_PADDING_DP)
            setPadding(pad, pad, pad, pad)
            elevation = dp(context, CARD_ELEVATION_DP).toFloat()
            isClickable = true
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(context).apply {
            text = title
            setTextColor(onSurfaceColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_TEXT_SP)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        ViewCompat.setAccessibilityHeading(titleView, true)
        headerRow.addView(titleView)

        val overviewBtn = createActionButton(context, context.getString(R.string.help_overview), surfaceColor, onSurfaceColor, primaryColor).apply {
            isVisible = false
        }
        headerRow.addView(overviewBtn)

        if (!fullHelpLabel.isNullOrBlank() && onFullHelp != null) {
            val fullBtn = createActionButton(context, fullHelpLabel, surfaceColor, onSurfaceColor, primaryColor).apply {
                setOnClickListener {
                    dismiss()
                    onFullHelp()
                }
            }
            headerRow.addView(fullBtn)
        }

        val closeBtn = createActionButton(context, context.getString(R.string.action_close), primaryColor, onPrimaryColor, primaryColor).apply {
            setOnClickListener { dismiss() }
        }
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        val scrollView = ScrollView(context).apply {
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.topMargin = dp(context, 8)
            layoutParams = lp
        }
        val bodyContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val answerTitleView = TextView(context).apply {
            setTextColor(onSurfaceColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, SUBTITLE_TEXT_SP)
            setTypeface(typeface, Typeface.BOLD)
            isVisible = false
        }
        val answerBodyView = TextView(context).apply {
            text = overviewText
            setTextColor(onSurfaceColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, BODY_TEXT_SP)
            setPadding(0, dp(context, 4), 0, 0)
        }
        bodyContainer.addView(answerTitleView)
        bodyContainer.addView(answerBodyView)
        scrollView.addView(bodyContainer)
        card.addView(scrollView)

        val cardMargin = dp(context, CARD_MARGIN_DP)
        val cardLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            setMargins(cardMargin, cardMargin, cardMargin, cardMargin)
        }

        val visibleItems = items.filter { it.view.isShown && it.view.width > 0 && it.view.height > 0 }
        val markerPairs = mutableListOf<Pair<HelpLayerItem, Button>>()
        var selectedAnchor: String? = null

        fun updateCardGravity(targetView: View?) {
            val rootHeight = root.height
            if (targetView == null || rootHeight <= 0) {
                if (cardLp.gravity != Gravity.BOTTOM) {
                    cardLp.gravity = Gravity.BOTTOM
                    card.layoutParams = cardLp
                }
                return
            }
            val rootLoc = IntArray(2)
            val targetLoc = IntArray(2)
            root.getLocationInWindow(rootLoc)
            targetView.getLocationInWindow(targetLoc)
            val relativeTop = targetLoc[1] - rootLoc[1]
            val targetGravity = if (relativeTop > rootHeight / 2) Gravity.TOP else Gravity.BOTTOM
            if (cardLp.gravity != targetGravity) {
                cardLp.gravity = targetGravity
                card.layoutParams = cardLp
            }
        }

        fun styleMarkers() {
            for ((item, btn) in markerPairs) {
                val active = item.anchor == selectedAnchor
                val circle = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) primaryColor else surfaceColor)
                    setStroke(if (active) selectedStrokePx else strokePx, if (active) primaryColor else onSurfaceColor)
                }
                btn.background = InsetDrawable(circle, markerInsetPx)
                btn.setTextColor(if (active) onPrimaryColor else onSurfaceColor)
            }
        }

        fun selectItem(item: HelpLayerItem?) {
            selectedAnchor = item?.anchor
            if (item == null) {
                answerTitleView.isVisible = false
                answerBodyView.text = overviewText
                overviewBtn.isVisible = false
                updateCardGravity(null)
            } else {
                answerTitleView.text = item.label
                answerTitleView.isVisible = true
                val disabledSuffix = if (!item.view.isEnabled && !item.disabledReason.isNullOrBlank()) {
                    "\n\n${item.disabledReason}"
                } else {
                    ""
                }
                answerBodyView.text = item.explanation + disabledSuffix
                overviewBtn.isVisible = true
                updateCardGravity(item.view)
            }
            styleMarkers()
        }

        overviewBtn.setOnClickListener {
            selectItem(null)
            closeBtn.requestFocus()
        }

        visibleItems.forEachIndexed { index, item ->
            val number = (index + 1).toString()
            val marker = Button(context, null, 0).apply {
                text = number
                setTextSize(TypedValue.COMPLEX_UNIT_SP, MARKER_TEXT_SP)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minWidth = 0
                minHeight = 0
                minimumWidth = 0
                minimumHeight = 0
                setPadding(0, 0, 0, 0)
                isFocusable = true
                isClickable = true
                contentDescription = "$number. ${item.label}"
                setOnClickListener { selectItem(item) }
                setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) selectItem(item)
                }
            }
            val lp = FrameLayout.LayoutParams(markerTargetPx, markerTargetPx, Gravity.TOP or Gravity.LEFT)
            root.addView(marker, lp)
            markerPairs += item to marker
        }

        val toggleBtn = if (helpButton != null && helpButton.isShown && helpButton.width > 0 && helpButton.height > 0) {
            ImageButton(context).apply {
                setImageResource(ContentR.drawable.ic_app_help)
                scaleType = ImageView.ScaleType.CENTER
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(onSurfaceColor))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(surfaceColor)
                    setStroke(strokePx, primaryColor)
                }
                contentDescription = context.getString(R.string.action_close)
                isFocusable = true
                setOnClickListener { dismiss() }
            }.also { btn ->
                val lp = FrameLayout.LayoutParams(helpButton.width, helpButton.height, Gravity.TOP or Gravity.LEFT)
                root.addView(btn, lp)
            }
        } else {
            null
        }

        root.addView(card, cardLp)

        fun updatePositions() {
            val overlayW = root.width
            val overlayH = root.height
            if (overlayW <= 0 || overlayH <= 0) return
            val overlayLoc = IntArray(2)
            val itemLoc = IntArray(2)
            root.getLocationInWindow(overlayLoc)
            val rtl = ViewCompat.getLayoutDirection(root) == ViewCompat.LAYOUT_DIRECTION_RTL
            val half = markerTargetPx / 2
            for ((item, marker) in markerPairs) {
                item.view.getLocationInWindow(itemLoc)
                val left = itemLoc[0] - overlayLoc[0]
                val top = itemLoc[1] - overlayLoc[1]
                val right = left + item.view.width
                val x = ((if (rtl) left else right) - half).coerceIn(0, (overlayW - markerTargetPx).coerceAtLeast(0))
                val y = (top - half).coerceIn(0, (overlayH - markerTargetPx).coerceAtLeast(0))
                val lp = marker.layoutParams as FrameLayout.LayoutParams
                if (lp.leftMargin != x || lp.topMargin != y) {
                    lp.leftMargin = x
                    lp.topMargin = y
                    marker.layoutParams = lp
                }
            }
            if (toggleBtn != null && helpButton != null) {
                helpButton.getLocationInWindow(itemLoc)
                val tx = (itemLoc[0] - overlayLoc[0]).coerceIn(0, (overlayW - helpButton.width).coerceAtLeast(0))
                val ty = (itemLoc[1] - overlayLoc[1]).coerceIn(0, (overlayH - helpButton.height).coerceAtLeast(0))
                val lp = toggleBtn.layoutParams as FrameLayout.LayoutParams
                if (lp.leftMargin != tx || lp.topMargin != ty) {
                    lp.leftMargin = tx
                    lp.topMargin = ty
                    toggleBtn.layoutParams = lp
                }
            }
            // The overlay fills an edge-to-edge window, so the card keeps clear of the system bars and the cutout.
            val safe = ViewCompat.getRootWindowInsets(root)?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            if (safe != null) {
                val window = root.rootView
                val left = cardMargin + (safe.left - overlayLoc[0]).coerceAtLeast(0)
                val top = cardMargin + (safe.top - overlayLoc[1]).coerceAtLeast(0)
                val right = cardMargin + (safe.right - (window.width - overlayLoc[0] - overlayW)).coerceAtLeast(0)
                val bottom = cardMargin + (safe.bottom - (window.height - overlayLoc[1] - overlayH)).coerceAtLeast(0)
                if (cardLp.leftMargin != left || cardLp.topMargin != top ||
                    cardLp.rightMargin != right || cardLp.bottomMargin != bottom
                ) {
                    cardLp.setMargins(left, top, right, bottom)
                    card.layoutParams = cardLp
                }
            }
            val cardMaxH = (overlayH * 0.45f).toInt().coerceAtLeast(dp(context, MIN_SCROLL_HEIGHT_DP))
            if (scrollView.height > cardMaxH && scrollView.layoutParams.height != cardMaxH) {
                scrollView.layoutParams.height = cardMaxH
                scrollView.requestLayout()
            }
        }

        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            updatePositions()
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        layoutListener = listener

        hostRoot.addView(root)
        overlayRoot = root

        val initialMatch = initialAnchor?.let { target -> markerPairs.firstOrNull { it.first.anchor == target } }
        selectItem(initialMatch?.first)
        root.post {
            updatePositions()
            (initialMatch?.second ?: closeBtn).requestFocus()
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isOpen) return false
        val dismissKey = event.keyCode == KeyEvent.KEYCODE_ESCAPE ||
            event.keyCode == KeyEvent.KEYCODE_BUTTON_B ||
            event.keyCode == KeyEvent.KEYCODE_F1 ||
            event.keyCode == KeyEvent.KEYCODE_BACK
        if (dismissKey && event.hasNoModifiers()) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                dismiss()
            }
            return true
        }
        return false
    }

    fun dismiss() {
        val root = overlayRoot ?: return
        val listener = layoutListener
        if (listener != null && root.viewTreeObserver.isAlive) {
            root.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
        layoutListener = null
        overlayRoot = null
        hostRoot.removeView(root)
        for ((child, prevImportance) in savedAccessibility) {
            if (child.parent === hostRoot) {
                child.importantForAccessibility = prevImportance
            }
        }
        savedAccessibility = emptyList()
        previousFocus?.requestFocus()
        previousFocus = null
    }

    private fun createActionButton(
        context: Context,
        label: String,
        fillColor: Int,
        textColor: Int,
        strokeColor: Int,
    ): Button = Button(context, null, 0).apply {
        text = label
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, ACTION_TEXT_SP)
        isAllCaps = false
        gravity = Gravity.CENTER
        val hPad = dp(context, 10)
        val vPad = dp(context, 6)
        setPadding(hPad, vPad, hPad, vPad)
        minHeight = dp(context, 40)
        minWidth = dp(context, 48)
        minimumHeight = dp(context, 40)
        minimumWidth = dp(context, 48)
        background = GradientDrawable().apply {
            setColor(fillColor)
            setStroke(dp(context, 1), strokeColor)
            cornerRadius = dp(context, 6).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(context, 6)
        }
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()

    private companion object {
        const val SCRIM_ALPHA = 96
        const val MARKER_TARGET_DP = 48
        const val MARKER_INSET_DP = 10
        const val CARD_RADIUS_DP = 10
        const val CARD_PADDING_DP = 12
        const val CARD_MARGIN_DP = 12
        const val CARD_ELEVATION_DP = 6
        const val MIN_SCROLL_HEIGHT_DP = 140
        const val TITLE_TEXT_SP = 16f
        const val SUBTITLE_TEXT_SP = 15f
        const val BODY_TEXT_SP = 14f
        const val ACTION_TEXT_SP = 13f
        const val MARKER_TEXT_SP = 13f
    }
}
