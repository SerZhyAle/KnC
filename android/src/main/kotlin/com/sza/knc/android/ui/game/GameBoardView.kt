package com.sza.knc.android.ui.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import android.widget.Toast
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.R as ContentR
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import com.sza.knc.android.R
import com.sza.knc.android.ui.game.helpers.GameBoardActorCell
import com.sza.knc.android.ui.game.helpers.GameBoardActorTransition
import com.sza.knc.android.ui.game.helpers.GameBoardBaseCell
import com.sza.knc.android.ui.game.helpers.GameBoardDefeatConnection
import com.sza.knc.android.ui.game.helpers.GameBoardGestureMath
import com.sza.knc.android.ui.game.helpers.GameBoardHighlightCell
import com.sza.knc.android.ui.game.helpers.GameBoardRenderState
import com.sza.knc.android.ui.game.helpers.GameBoardScale
import com.sza.knc.android.ui.game.helpers.GameBoardTheme
import com.sza.knc.android.ui.game.helpers.GameBoardTouchTracker
import com.sza.knc.android.ui.game.helpers.GameScalingManager
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameMode
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class GameBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var onSwipeDirection: ((GameDirection) -> Unit)? = null
    var onTapDirection: ((GameDirection) -> Unit)? = null
    var onBoardMovementFocusChanged: ((Boolean) -> Unit)? = null

    private val scalingManager = GameScalingManager()
    private var renderState: GameBoardRenderState? = null
    private var theme: GameBoardTheme = GameBoardTheme.forMode(context, GameMode.CLASSIC)
    private var themedMode: GameMode = GameMode.CLASSIC
    private var renderedBoardIdentityKey: Int? = null
    private var renderedIntroHighlightKey: Int? = null
    private var introHighlightUntilMs: Long = 0L
    private var animatedTurnKey: Int? = null
    private var actorAnimationUntilMs: Long = 0L
    private var animatedTargets: Set<Int> = emptySet()
    private var defeatHighlights: List<GameBoardHighlightCell> = emptyList()
    private var boardMovementFocused = false
    private val touchTracker = GameBoardTouchTracker(ViewConfiguration.get(context).scaledTouchSlop.toFloat())

    private val cellRect = RectF()
    private val focusRect = RectF()
    private val actorPath = Path()
    private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.floorColor }
    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.wallColor }
    private val exitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.exitColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val exitFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.exitColor
        style = Paint.Style.FILL
    }
    private val playerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.playerColor }
    private val kryvavitsaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.kryvavitsaColor }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.shadowColor }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_border)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }
    private val defeatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_defeat)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val startHighlightFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_start_highlight_fill)
        style = Paint.Style.FILL
    }
    private val startHighlightStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_start_highlight_stroke)
        style = Paint.Style.STROKE
    }
    private val defeatHighlightFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_defeat_highlight_fill)
        style = Paint.Style.FILL
    }
    private val defeatHighlightStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_defeat_highlight_stroke)
        style = Paint.Style.STROKE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_grid)
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val guideArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_guide_arrow)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val focusRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = boardColor(R.color.game_focus_ring_idle)
        style = Paint.Style.STROKE
        strokeWidth = FOCUS_RING_WIDTH
    }

    private val scaleGestureDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val changed = scalingManager.zoomBy(detector.scaleFactor)
                if (changed) {
                    touchTracker.onViewportGesture()
                    invalidate()
                }
                return changed
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onScroll(
                firstEvent: MotionEvent?,
                currentEvent: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                val currentRenderState = renderState ?: return false
                if (!currentRenderState.isLargeBoard ||
                    scaleGestureDetector.isInProgress ||
                    touchTracker.isMultiPointer()
                ) {
                    return false
                }
                val changed = scalingManager.panBy(-distanceX, -distanceY)
                if (changed) {
                    touchTracker.onViewportGesture()
                    invalidate()
                }
                return changed
            }

            override fun onFling(
                firstEvent: MotionEvent?,
                currentEvent: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                if (firstEvent == null ||
                    !touchTracker.canDispatchFling(
                        scaleGestureDetector.isInProgress,
                        scalingManager.isViewportTransformed(),
                    )
                ) {
                    return false
                }
                val direction = GameBoardGestureMath.directionFromVelocity(velocityX, velocityY) ?: return false
                touchTracker.markDispatched()
                onSwipeDirection?.invoke(direction)
                return true
            }
        },
    )

    init {
        isFocusable = true
        isClickable = true
    }

    fun isBoardMovementFocused(): Boolean = boardMovementFocused

    fun setBoardMovementFocused(focused: Boolean) {
        if (boardMovementFocused == focused) return
        boardMovementFocused = focused
        onBoardMovementFocusChanged?.invoke(focused)
        invalidate()
    }

    fun renderedIntroHighlightKey(): Int? = renderedIntroHighlightKey

    fun animatedTurnKey(): Int? = animatedTurnKey

    fun restoreTransientViewState(
        introHighlightKey: Int?,
        animatedTurnKey: Int?,
        movementFocused: Boolean,
    ) {
        renderedIntroHighlightKey = introHighlightKey
        introHighlightUntilMs = 0L
        this.animatedTurnKey = animatedTurnKey
        actorAnimationUntilMs = 0L
        setBoardMovementFocused(movementFocused)
    }

    fun setRenderState(nextRenderState: GameBoardRenderState?) {
        val nextMode = nextRenderState?.mode
        if (nextMode != null && nextMode != themedMode) {
            applyTheme(nextMode)
        }
        if (nextRenderState?.boardIdentityKey != renderedBoardIdentityKey) {
            scalingManager.reset()
            animatedTurnKey = null
            actorAnimationUntilMs = 0L
            renderedBoardIdentityKey = nextRenderState?.boardIdentityKey
        }
        val nextIntroKey = nextRenderState?.introHighlightKey
        if (nextIntroKey != null && nextIntroKey != renderedIntroHighlightKey) {
            renderedIntroHighlightKey = nextIntroKey
            introHighlightUntilMs = SystemClock.uptimeMillis() + START_HIGHLIGHT_MS
        } else if (nextIntroKey == null) {
            renderedIntroHighlightKey = null
            introHighlightUntilMs = 0L
        }
        if (nextRenderState == null) {
            animatedTurnKey = null
            actorAnimationUntilMs = 0L
        } else if (nextRenderState.actorTransitions.isEmpty()) {
            actorAnimationUntilMs = 0L
        } else if (nextRenderState.turnKey != animatedTurnKey) {
            animatedTurnKey = nextRenderState.turnKey
            actorAnimationUntilMs = SystemClock.uptimeMillis() + ACTOR_ANIMATION_MS
        }
        animatedTargets = nextRenderState?.let { state ->
            state.actorTransitions.mapTo(HashSet()) { it.toRow * state.boardWidth + it.toColumn }
        } ?: emptySet()
        defeatHighlights = nextRenderState?.defeatConnection?.let { connection ->
            listOf(
                GameBoardHighlightCell(connection.playerRow, connection.playerColumn),
                GameBoardHighlightCell(connection.enemyRow, connection.enemyColumn),
            ).distinct()
        } ?: emptyList()
        renderState = nextRenderState
        contentDescription = nextRenderState?.contentDescription
        invalidate()
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus && boardMovementFocused) {
            setBoardMovementFocused(false)
        } else {
            invalidate()
        }
    }

    private fun computeScale(state: GameBoardRenderState): GameBoardScale {
        // Sized from the unframed cell, which is never smaller than the drawn one, so the frame always fits.
        scalingManager.framePx = borderWidth(
            min(width / state.boardWidth.toFloat(), height / state.boardHeight.toFloat())
        )
        return scalingManager.compute(width, height, state.boardWidth, state.boardHeight, state.isLargeBoard)
    }

    private fun borderWidth(cellSize: Float): Float = max(MIN_BORDER_WIDTH, cellSize * BORDER_WIDTH_FACTOR)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentRenderState = renderState ?: return
        val scale = computeScale(currentRenderState)
        if (scale == GameBoardScale.EMPTY) return

        val animating = SystemClock.uptimeMillis() < actorAnimationUntilMs &&
            currentRenderState.actorTransitions.isNotEmpty()
        val boardWidth = currentRenderState.boardWidth

        drawBoardBorder(canvas, scale, currentRenderState)
        currentRenderState.cells.forEach { cell ->
            if (cell.baseCell == GameBoardBaseCell.VOID) return@forEach
            val left = scale.offsetX + cell.column * scale.cellSize
            val top = scale.offsetY + cell.row * scale.cellSize
            cellRect.set(left, top, left + scale.cellSize, top + scale.cellSize)
            if (cell.baseCell == GameBoardBaseCell.EXIT) {
                if (theme.filledExitColor != null) {
                    canvas.drawRect(cellRect, exitFillPaint)
                } else {
                    canvas.drawRect(cellRect, floorPaint)
                    val door = theme.doorDrawable
                    if (door != null) drawActorDrawable(canvas, cellRect, door) else drawExit(canvas, cellRect)
                }
            } else if (cell.baseCell == GameBoardBaseCell.WALL && theme.historical != null) {
                canvas.drawRect(cellRect, floorPaint)
                drawActorDrawable(canvas, cellRect, theme.historicalSprites.getValue(checkNotNull(theme.historical).wall))
            } else {
                canvas.drawRect(cellRect, paintFor(cell.baseCell))
            }
            canvas.drawRect(cellRect, gridPaint)
            cell.actorCell?.let { actorCell ->
                if (!animating || (cell.row * boardWidth + cell.column) !in animatedTargets) {
                    drawActor(canvas, cellRect, actorCell, cell.enemyId)
                }
            }
        }
        if (animating) {
            drawAnimatedActors(canvas, scale, currentRenderState)
        }
        drawIntroHighlights(canvas, scale, currentRenderState)
        drawGuideArrow(canvas, scale, currentRenderState)
        if (currentRenderState.defeatConnection != null) drawDefeatHighlights(canvas, scale)
        currentRenderState.defeatConnection?.let { connection -> drawDefeatConnection(canvas, scale, connection) }
        if (isFocused || boardMovementFocused) {
            drawFocusIndicator(canvas)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touchTracker.onDown(event.x, event.y)
            MotionEvent.ACTION_POINTER_DOWN -> touchTracker.onPointerDown()
            MotionEvent.ACTION_MOVE -> touchTracker.onMove(event.x, event.y, event.pointerCount)
            MotionEvent.ACTION_CANCEL -> touchTracker.onCancel()
        }
        val scaleHandled = scaleGestureDetector.onTouchEvent(event)
        val gestureHandled = gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val tapDirection = if (touchTracker.canDispatchTapOnUp(scaleGestureDetector.isInProgress)) {
                renderState?.let { currentRenderState ->
                    val scale = computeScale(currentRenderState)
                    GameBoardGestureMath.directionFromTap(event.x, event.y, scale, currentRenderState)
                }
            } else {
                null
            }
            touchTracker.onUpComplete()
            performClick()
            tapDirection?.let { direction ->
                onTapDirection?.invoke(direction)
                return true
            }
        }
        return scaleHandled || gestureHandled || true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun boardColor(@ColorRes colorRes: Int): Int = ContextCompat.getColor(context, colorRes)

    private fun paintFor(baseCell: GameBoardBaseCell): Paint = when (baseCell) {
        GameBoardBaseCell.FLOOR, GameBoardBaseCell.VOID -> floorPaint
        GameBoardBaseCell.WALL -> wallPaint
        GameBoardBaseCell.EXIT -> exitPaint
    }

    private fun paintForActor(actorCell: GameBoardActorCell): Paint = when (actorCell) {
        GameBoardActorCell.PLAYER -> playerPaint
        GameBoardActorCell.KRYVAVITSA -> kryvavitsaPaint
        GameBoardActorCell.SHADOW -> shadowPaint
    }

    private fun drawActor(canvas: Canvas, bounds: RectF, actorCell: GameBoardActorCell, enemyId: String?) {
        if (theme.filledActors) {
            val inset = bounds.width() * FILLED_ACTOR_INSET
            cellRect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
            canvas.drawRect(cellRect, paintForActor(actorCell))
            return
        }
        val drawable = when (actorCell) {
            GameBoardActorCell.PLAYER -> theme.playerDrawable
            GameBoardActorCell.KRYVAVITSA -> theme.kryvavitsaDrawable
            GameBoardActorCell.SHADOW -> theme.historical?.let { artwork ->
                theme.historicalSprites[artwork.shadows[artwork.shadowIndex(enemyId.orEmpty())]]
            } ?: theme.shadowDrawable
        }
        if (drawable != null) {
            drawActorDrawable(canvas, bounds, drawable)
            return
        }
        val centerX = bounds.centerX()
        val centerY = bounds.centerY()
        val circleRadius = bounds.width() * CIRCLE_RADIUS_FACTOR
        val polygonRadius = bounds.width() * POLYGON_RADIUS_FACTOR
        when (actorCell) {
            GameBoardActorCell.PLAYER -> drawStar(canvas, centerX, centerY, polygonRadius, playerPaint)
            GameBoardActorCell.KRYVAVITSA -> drawTriangle(canvas, centerX, centerY, polygonRadius, kryvavitsaPaint)
            GameBoardActorCell.SHADOW -> canvas.drawCircle(centerX, centerY, circleRadius, shadowPaint)
        }
    }

    private fun drawActorDrawable(canvas: Canvas, bounds: RectF, drawable: Drawable) {
        val inset = bounds.width() * ACTOR_DRAWABLE_INSET
        val side = bounds.width() - 2 * inset
        val width = if (drawable is BitmapDrawable && theme.historical != null) {
            side * drawable.bitmap.width / maxOf(drawable.bitmap.width, drawable.bitmap.height)
        } else side
        val height = if (drawable is BitmapDrawable && theme.historical != null) {
            side * drawable.bitmap.height / maxOf(drawable.bitmap.width, drawable.bitmap.height)
        } else side
        drawable.setBounds(
            (bounds.centerX() - width / 2).toInt(),
            (bounds.centerY() - height / 2).toInt(),
            (bounds.centerX() + width / 2).toInt(),
            (bounds.centerY() + height / 2).toInt(),
        )
        drawable.draw(canvas)
    }

    private fun applyTheme(mode: GameMode) {
        theme = GameBoardTheme.forMode(context, mode)
        if (HistoricalArtwork.forMode(mode.name) != null && theme.historical == null) {
            Toast.makeText(context, ContentR.string.game_mode_artwork_unavailable, Toast.LENGTH_SHORT).show()
        }
        floorPaint.color = theme.floorColor
        wallPaint.color = theme.wallColor
        exitPaint.color = theme.exitColor
        playerPaint.color = theme.playerColor
        kryvavitsaPaint.color = theme.kryvavitsaColor
        shadowPaint.color = theme.shadowColor
        theme.filledExitColor?.let { exitFillPaint.color = it }
        themedMode = mode
    }

    private fun drawAnimatedActors(canvas: Canvas, scale: GameBoardScale, renderState: GameBoardRenderState) {
        val remaining = (actorAnimationUntilMs - SystemClock.uptimeMillis()).toFloat()
        val rawProgress = (1f - remaining / ACTOR_ANIMATION_MS.toFloat()).coerceIn(0f, 1f)
        val progress = if (theme.steppedMove) floor(rawProgress * STEP_FRAMES) / STEP_FRAMES else rawProgress
        val bob = if (theme.stomp) -(sin(progress * PI).toFloat()) * scale.cellSize * STOMP_BOB_FACTOR else 0f
        renderState.actorTransitions.forEach { transition ->
            if (theme.steppedMove && rawProgress < GHOST_UNTIL) {
                drawSourceGhost(canvas, scale, transition)
            }
            val column = transition.fromColumn + (transition.toColumn - transition.fromColumn) * progress
            val row = transition.fromRow + (transition.toRow - transition.fromRow) * progress
            val left = scale.offsetX + column * scale.cellSize
            val top = scale.offsetY + row * scale.cellSize + bob
            cellRect.set(left, top, left + scale.cellSize, top + scale.cellSize)
            drawActor(canvas, cellRect, transition.actorCell, transition.enemyId)
        }
        postInvalidateOnAnimation()
    }

    private fun drawSourceGhost(canvas: Canvas, scale: GameBoardScale, transition: GameBoardActorTransition) {
        val left = scale.offsetX + transition.fromColumn * scale.cellSize
        val top = scale.offsetY + transition.fromRow * scale.cellSize
        cellRect.set(left, top, left + scale.cellSize, top + scale.cellSize)
        val paint = paintForActor(transition.actorCell)
        val fullAlpha = paint.alpha
        paint.alpha = GHOST_ALPHA
        drawActor(canvas, cellRect, transition.actorCell, transition.enemyId)
        paint.alpha = fullAlpha
    }

    private fun drawExit(canvas: Canvas, bounds: RectF) {
        val wallWidth = max(MIN_EXIT_WALL_WIDTH, bounds.width() * EXIT_WALL_WIDTH_FACTOR) + 2f
        exitPaint.strokeWidth = wallWidth
        val inset = wallWidth / 2f + bounds.width() * EXIT_INSET_FACTOR
        val left = bounds.left + inset
        val top = bounds.top + inset
        val right = bounds.right - inset
        val bottom = bounds.bottom - inset
        canvas.drawRect(left, top, right, bottom, exitPaint)
        canvas.drawLine(left, top, right, bottom, exitPaint)
        canvas.drawLine(right, top, left, bottom, exitPaint)
    }

    private fun drawTriangle(canvas: Canvas, centerX: Float, centerY: Float, radius: Float, paint: Paint) {
        actorPath.reset()
        for (vertex in 0 until 3) {
            val angle = -PI / 2 + vertex * (2 * PI / 3)
            val x = centerX + radius * cos(angle).toFloat()
            val y = centerY + radius * sin(angle).toFloat()
            if (vertex == 0) actorPath.moveTo(x, y) else actorPath.lineTo(x, y)
        }
        actorPath.close()
        canvas.drawPath(actorPath, paint)
    }

    private fun drawStar(canvas: Canvas, centerX: Float, centerY: Float, radius: Float, paint: Paint) {
        val innerRadius = radius * STAR_INNER_RADIUS_FACTOR
        actorPath.reset()
        for (point in 0 until 10) {
            val pointRadius = if (point % 2 == 0) radius else innerRadius
            val angle = -PI / 2 + point * (PI / 5)
            val x = centerX + pointRadius * cos(angle).toFloat()
            val y = centerY + pointRadius * sin(angle).toFloat()
            if (point == 0) actorPath.moveTo(x, y) else actorPath.lineTo(x, y)
        }
        actorPath.close()
        canvas.drawPath(actorPath, paint)
    }

    private fun drawIntroHighlights(canvas: Canvas, scale: GameBoardScale, renderState: GameBoardRenderState) {
        if (SystemClock.uptimeMillis() >= introHighlightUntilMs) return
        drawCellHighlights(
            canvas,
            scale,
            renderState.startHighlights,
            startHighlightFillPaint,
            startHighlightStrokePaint,
        )
        postInvalidateOnAnimation()
    }

    private fun drawDefeatHighlights(canvas: Canvas, scale: GameBoardScale) {
        drawCellHighlights(
            canvas,
            scale,
            defeatHighlights,
            defeatHighlightFillPaint,
            defeatHighlightStrokePaint,
        )
    }

    private fun drawCellHighlights(
        canvas: Canvas,
        scale: GameBoardScale,
        highlights: List<GameBoardHighlightCell>,
        fillPaint: Paint,
        strokePaint: Paint,
    ) {
        strokePaint.strokeWidth = max(MIN_HIGHLIGHT_WIDTH, scale.cellSize * HIGHLIGHT_WIDTH_FACTOR)
        highlights.forEach { highlight ->
            val left = scale.offsetX + highlight.column * scale.cellSize
            val top = scale.offsetY + highlight.row * scale.cellSize
            cellRect.set(left, top, left + scale.cellSize, top + scale.cellSize)
            canvas.drawRoundRect(cellRect, scale.cellSize * 0.12f, scale.cellSize * 0.12f, fillPaint)
            canvas.drawRoundRect(cellRect, scale.cellSize * 0.12f, scale.cellSize * 0.12f, strokePaint)
        }
    }

    /**
     * Drawn before the cells, which cover the inner half of its lines: the whole frame stays outside them,
     * so the outer row and column are not narrower.
     */
    private fun drawBoardBorder(canvas: Canvas, scale: GameBoardScale, renderState: GameBoardRenderState) {
        borderPaint.strokeWidth = borderWidth(scale.cellSize) * 2f
        for (row in 0 until renderState.boardHeight) {
            for (col in 0 until renderState.boardWidth) {
                if (!renderState.isPlayableCell(row, col)) continue
                val left = scale.offsetX + col * scale.cellSize
                val top = scale.offsetY + row * scale.cellSize
                val right = left + scale.cellSize
                val bottom = top + scale.cellSize
                if (!renderState.isPlayableCell(row - 1, col)) canvas.drawLine(left, top, right, top, borderPaint)
                if (!renderState.isPlayableCell(row + 1, col)) canvas.drawLine(left, bottom, right, bottom, borderPaint)
                if (!renderState.isPlayableCell(row, col - 1)) canvas.drawLine(left, top, left, bottom, borderPaint)
                if (!renderState.isPlayableCell(row, col + 1)) canvas.drawLine(right, top, right, bottom, borderPaint)
            }
        }
    }

    private fun drawFocusIndicator(canvas: Canvas) {
        focusRingPaint.color = boardColor(
            if (boardMovementFocused) R.color.game_focus_ring_active else R.color.game_focus_ring_idle
        )
        val inset = FOCUS_RING_WIDTH / 2f
        focusRect.set(inset, inset, width - inset, height - inset)
        canvas.drawRect(focusRect, focusRingPaint)
    }

    private fun drawGuideArrow(canvas: Canvas, scale: GameBoardScale, renderState: GameBoardRenderState) {
        if (SystemClock.uptimeMillis() >= introHighlightUntilMs) return
        val arrow = renderState.guideArrow ?: return
        val startX = scale.offsetX + (arrow.fromColumn + CELL_CENTER) * scale.cellSize
        val startY = scale.offsetY + (arrow.fromRow + CELL_CENTER) * scale.cellSize
        val endX = scale.offsetX + (arrow.toColumn + CELL_CENTER) * scale.cellSize
        val endY = scale.offsetY + (arrow.toRow + CELL_CENTER) * scale.cellSize
        val dx = endX - startX
        val dy = endY - startY
        if (dx == 0f && dy == 0f) return
        guideArrowPaint.strokeWidth = max(MIN_ARROW_WIDTH, scale.cellSize * ARROW_WIDTH_FACTOR)
        canvas.drawLine(startX, startY, endX, endY, guideArrowPaint)
        val angle = atan2(dy, dx)
        val headLength = scale.cellSize * ARROW_HEAD_FACTOR
        val backAngle = angle + PI.toFloat()
        val leftAngle = backAngle - ARROW_HEAD_ANGLE
        val rightAngle = backAngle + ARROW_HEAD_ANGLE
        val leftX = endX + headLength * cos(leftAngle)
        val leftY = endY + headLength * sin(leftAngle)
        val rightX = endX + headLength * cos(rightAngle)
        val rightY = endY + headLength * sin(rightAngle)
        canvas.drawLine(endX, endY, leftX, leftY, guideArrowPaint)
        canvas.drawLine(endX, endY, rightX, rightY, guideArrowPaint)
        postInvalidateOnAnimation()
    }

    private fun drawDefeatConnection(canvas: Canvas, scale: GameBoardScale, connection: GameBoardDefeatConnection) {
        defeatPaint.strokeWidth = max(MIN_DEFEAT_WIDTH, scale.cellSize * DEFEAT_WIDTH_FACTOR)
        val playerCenterX = scale.offsetX + (connection.playerColumn + CELL_CENTER) * scale.cellSize
        val playerCenterY = scale.offsetY + (connection.playerRow + CELL_CENTER) * scale.cellSize
        val enemyCenterX = scale.offsetX + (connection.enemyColumn + CELL_CENTER) * scale.cellSize
        val enemyCenterY = scale.offsetY + (connection.enemyRow + CELL_CENTER) * scale.cellSize
        if (playerCenterX == enemyCenterX && playerCenterY == enemyCenterY) {
            canvas.drawCircle(playerCenterX, playerCenterY, scale.cellSize * 0.46f, defeatPaint)
        } else {
            canvas.drawLine(playerCenterX, playerCenterY, enemyCenterX, enemyCenterY, defeatPaint)
        }
    }

    companion object {
        private const val MIN_BORDER_WIDTH = 6f
        private const val BORDER_WIDTH_FACTOR = 0.08f
        private const val MIN_DEFEAT_WIDTH = 5f
        private const val DEFEAT_WIDTH_FACTOR = 0.10f
        private const val MIN_HIGHLIGHT_WIDTH = 4f
        private const val HIGHLIGHT_WIDTH_FACTOR = 0.07f
        private const val START_HIGHLIGHT_MS = 1_000L
        private const val ACTOR_ANIMATION_MS = 200L
        private const val MIN_EXIT_WALL_WIDTH = 3f
        private const val EXIT_WALL_WIDTH_FACTOR = 0.07f
        private const val EXIT_INSET_FACTOR = 0.12f
        private const val STAR_INNER_RADIUS_FACTOR = 0.4f
        private const val CIRCLE_RADIUS_FACTOR = 0.34f
        private const val POLYGON_RADIUS_FACTOR = 0.5f
        private const val ACTOR_DRAWABLE_INSET = 0.06f
        private const val STOMP_BOB_FACTOR = 0.16f
        private const val FILLED_ACTOR_INSET = 0.1f
        private const val STEP_FRAMES = 4f
        private const val GHOST_UNTIL = 0.5f
        private const val GHOST_ALPHA = 90
        private const val ARROW_HEAD_ANGLE = 0.5f
        private const val ARROW_HEAD_FACTOR = 0.45f
        private const val ARROW_WIDTH_FACTOR = 0.12f
        private const val MIN_ARROW_WIDTH = 5f
        private const val CELL_CENTER = 0.5f
        private const val FOCUS_RING_WIDTH = 6f
    }
}
