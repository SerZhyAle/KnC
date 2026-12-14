package com.sza.knc.web

import com.sza.knc.content.ContentCatalog
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameCell
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameGuideArrow
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import kotlin.js.Date
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.Image

/** Loads packaged board sprites and notifies when an image finishes loading or fails. */
class WebSpriteCache(
    private val onImageReady: () -> Unit,
) {
    private val cache = mutableMapOf<String, Image>()
    private val failed = mutableSetOf<String>()

    fun spriteFor(assetId: String?): Image? = assetId?.let(ContentCatalog::assetById)?.svgPath?.let(::imageFor)

    fun hasFailure(paths: List<String>): Boolean = paths.any { it in failed }

    fun imageFor(path: String): Image? {
        val existing = cache[path]
        if (existing != null) {
            return existing.takeIf { it.complete && it.naturalWidth > 0 }
        }
        val image = Image()
        image.onload = {
            onImageReady()
            Unit
        }
        image.onerror = { _, _, _, _, _ ->
            failed.add(path)
            onImageReady()
            Unit
        }
        cache[path] = image
        image.src = "knc-content/$path"
        return null
    }
}

private enum class CanvasActor {
    PLAYER,
    KRYVAVITSA,
    SHADOW,
}

private data class ModeSpriteSet(
    val player: Image?,
    val kryvavitsa: Image?,
    val shadow: Image?,
    val exit: Image?,
    val wall: Image? = null,
    val artwork: HistoricalArtwork? = null,
    val shadowVariants: List<Image> = emptyList(),
)

/** HTML5 Canvas renderer over [WebBoardGeometry], [WebPalette], and [GameGuideArrow]. */
class WebCanvasRenderer(
    private val canvas: HTMLCanvasElement,
    private val sprites: WebSpriteCache,
    private val onArtworkFailure: () -> Unit = {},
) {
    var lastMetrics: WebBoardMetrics? = null
        private set

    private var lastBoardKey: String? = null
    private var introVisible: Boolean = true
    private var introTimerId: Int? = null
    private var lastTurnSerial: Long = -1L
    private var animStartMs: Double = 0.0
    private var animFrameId: Int? = null
    private var latestState: WebGameState? = null
    private var reportedFailure = false
    var visibleHistoricalArtwork: HistoricalArtwork? = null
        private set

    fun render(state: WebGameState) {
        if (latestState?.mode != state.mode) reportedFailure = false
        latestState = state
        if (lastBoardKey != state.boardKey) {
            lastBoardKey = state.boardKey
            scheduleIntroTimeout()
        }
        if (lastTurnSerial != state.turnSerial) {
            lastTurnSerial = state.turnSerial
            if (state.turnMoves.isNotEmpty() && !prefersReducedMotion()) {
                animStartMs = Date.now()
                scheduleNextFrame()
            } else {
                cancelAnimFrame()
            }
        }
        drawFrame(state)
    }

    fun redrawLatest() {
        latestState?.let(::drawFrame)
    }

    private fun scheduleIntroTimeout() {
        introTimerId?.let { window.clearTimeout(it) }
        introVisible = true
        introTimerId = window.setTimeout({
            introVisible = false
            redrawLatest()
            Unit
        }, INTRO_HIGHLIGHT_MS)
    }

    private fun scheduleNextFrame() {
        cancelAnimFrame()
        animFrameId = window.requestAnimationFrame {
            animFrameId = null
            redrawLatest()
        }
    }

    private fun cancelAnimFrame() {
        animFrameId?.let { window.cancelAnimationFrame(it) }
        animFrameId = null
    }

    private fun drawFrame(state: WebGameState) {
        val rect = canvas.getBoundingClientRect()
        val cssWidth = rect.width.takeIf { it > 0.0 } ?: DEFAULT_CANVAS_SIDE
        val cssHeight = rect.height.takeIf { it > 0.0 } ?: DEFAULT_CANVAS_SIDE
        val dpr = window.devicePixelRatio.takeIf { it > 0.0 } ?: 1.0
        val pixelWidth = (cssWidth * dpr).toInt().coerceAtLeast(1)
        val pixelHeight = (cssHeight * dpr).toInt().coerceAtLeast(1)
        if (canvas.width != pixelWidth || canvas.height != pixelHeight) {
            canvas.width = pixelWidth
            canvas.height = pixelHeight
        }

        val ctx = canvas.getContext("2d") as? CanvasRenderingContext2D ?: return
        ctx.save()
        ctx.setTransform(dpr, 0.0, 0.0, dpr, 0.0, 0.0)
        ctx.clearRect(0.0, 0.0, cssWidth, cssHeight)

        val level = state.levelState
        val metrics = WebBoardGeometry.metrics(
            width = cssWidth,
            height = cssHeight,
            columns = level.board.width,
            rows = level.board.height,
            inset = BOARD_INSET_PX,
        )
        lastMetrics = metrics
        if (metrics == null) {
            ctx.restore()
            return
        }

        val modSprites = resolveSprites(state.mode)
        visibleHistoricalArtwork = modSprites.artwork
        val baseColors = WebPalette.board(state.mode)
        val colors = modSprites.artwork?.let { baseColors.copy(floor = it.floorColor) } ?: baseColors
        if (modSprites.artwork != null) ctx.asDynamic().imageSmoothingEnabled = false
        val elapsed = Date.now() - animStartMs
        val progress = if (state.turnMoves.isEmpty() || prefersReducedMotion()) {
            1.0
        } else {
            (elapsed / ACTOR_ANIMATION_MS).coerceIn(0.0, 1.0)
        }

        drawBoardBorder(ctx, level.board, metrics, colors)
        drawCells(ctx, level.board, metrics, colors, modSprites)
        drawActors(ctx, level, state.turnMoves, progress, metrics, colors, modSprites)

        if (introVisible) {
            drawCellHighlights(
                ctx = ctx,
                cells = (level.board.exitPositions() + level.player.position).distinct(),
                metrics = metrics,
                fill = colors.startHighlightFill,
                stroke = colors.startHighlightStroke,
            )
            drawGuideArrow(ctx, level, metrics, colors)
        }

        val defeat = state.defeatLink?.takeIf { state.status == GameStatus.GAME_OVER }
        if (defeat != null) {
            drawCellHighlights(
                ctx = ctx,
                cells = listOf(defeat.player, defeat.enemy).distinct(),
                metrics = metrics,
                fill = colors.defeatHighlightFill,
                stroke = colors.defeatHighlightStroke,
            )
        }

        if (defeat != null) {
            drawDefeatLine(ctx, defeat, metrics, colors)
        }
        ctx.restore()

        if (progress < 1.0) {
            scheduleNextFrame()
        }
    }

    private fun resolveSprites(mode: GameMode): ModeSpriteSet {
        val artwork = HistoricalArtwork.forMode(mode.name)
        if (artwork != null) {
            val frames = artwork.paths.associateWith(sprites::imageFor)
            if (sprites.hasFailure(artwork.paths) && !reportedFailure) {
                reportedFailure = true
                onArtworkFailure()
            }
            if (frames.values.any { it == null }) return ModeSpriteSet(null, null, null, null)
            return ModeSpriteSet(
                player = frames.getValue(artwork.player),
                kryvavitsa = frames.getValue(artwork.kryvavitsa),
                shadow = frames.getValue(artwork.shadows.first()),
                exit = frames.getValue(artwork.exit),
                wall = frames.getValue(artwork.wall),
                artwork = artwork,
                shadowVariants = artwork.shadows.map { checkNotNull(frames.getValue(it)) },
            )
        }
        val mod = ContentMods.byGameMode(mode.name) ?: return ModeSpriteSet(null, null, null, null)
        return ModeSpriteSet(
            player = sprites.spriteFor(mod.assets.player),
            kryvavitsa = sprites.spriteFor(mod.assets.kryvavitsa),
            shadow = sprites.spriteFor(mod.assets.shadow),
            exit = sprites.spriteFor(mod.assets.exit),
        )
    }

    private fun drawCells(
        ctx: CanvasRenderingContext2D,
        board: GameBoard,
        metrics: WebBoardMetrics,
        colors: WebBoardColors,
        modSprites: ModeSpriteSet,
    ) {
        val cell = metrics.cell
        for (row in 0 until board.height) {
            for (col in 0 until board.width) {
                val cellKind = board.cellAt(GamePosition(row, col))
                if (cellKind == GameCell.VOID) continue
                val left = metrics.cellLeft(col)
                val top = metrics.cellTop(row)
                when (cellKind) {
                    GameCell.WALL -> {
                        val wall = modSprites.wall
                        ctx.fillStyle = if (wall == null) colors.wall else colors.floor
                        ctx.fillRect(left, top, cell, cell)
                        if (wall != null) drawSprite(ctx, wall, left, top, cell, 1.0, pixelArt = true)
                    }
                    GameCell.EXIT -> drawExitCell(ctx, left, top, cell, colors, modSprites)
                    else -> {
                        ctx.fillStyle = colors.floor
                        ctx.fillRect(left, top, cell, cell)
                    }
                }
                ctx.strokeStyle = colors.grid
                ctx.lineWidth = GRID_STROKE_PX
                ctx.strokeRect(left, top, cell, cell)
            }
        }
    }

    private fun drawExitCell(
        ctx: CanvasRenderingContext2D,
        left: Double,
        top: Double,
        cell: Double,
        colors: WebBoardColors,
        modSprites: ModeSpriteSet,
    ) {
        if (colors.filledActors) {
            ctx.fillStyle = colors.exit
            ctx.fillRect(left, top, cell, cell)
            return
        }
        ctx.fillStyle = colors.floor
        ctx.fillRect(left, top, cell, cell)
        val sprite = modSprites.exit
        if (sprite != null) {
            drawSprite(ctx, sprite, left, top, cell, alpha = 1.0, pixelArt = modSprites.artwork != null)
            return
        }
        val stroke = max(EXIT_MIN_STROKE_PX, cell * EXIT_STROKE_FACTOR)
        val inset = stroke / 2.0 + cell * EXIT_INSET_FACTOR
        val innerSide = cell - inset * 2.0
        if (innerSide <= 0.0) return
        ctx.strokeStyle = colors.exit
        ctx.lineWidth = stroke
        ctx.strokeRect(left + inset, top + inset, innerSide, innerSide)
        ctx.beginPath()
        ctx.moveTo(left + inset, top + inset)
        ctx.lineTo(left + cell - inset, top + cell - inset)
        ctx.moveTo(left + cell - inset, top + inset)
        ctx.lineTo(left + inset, top + cell - inset)
        ctx.stroke()
    }

    private fun drawActors(
        ctx: CanvasRenderingContext2D,
        level: GameLevelState,
        moves: List<WebActorMove>,
        progress: Double,
        metrics: WebBoardMetrics,
        colors: WebBoardColors,
        modSprites: ModeSpriteSet,
    ) {
        val animating = progress < 1.0 && moves.isNotEmpty()
        val movingTargets = if (animating) moves.map { it.to }.toSet() else emptySet()
        val player = level.player.position
        if (player !in movingTargets) {
            drawActor(ctx, CanvasActor.PLAYER, metrics.cellLeft(player.col), metrics.cellTop(player.row), metrics.cell, colors, modSprites, 1.0)
        }
        level.enemies.forEach { enemy ->
            if (enemy.position !in movingTargets) {
                drawActor(
                    ctx,
                    enemy.type.toActor(),
                    metrics.cellLeft(enemy.position.col),
                    metrics.cellTop(enemy.position.row),
                    metrics.cell,
                    colors,
                    modSprites,
                    1.0,
                    enemy.id,
                )
            }
        }
        if (!animating) return
        val shown = if (colors.steppedMove) floor(progress * STEP_FRAMES) / STEP_FRAMES else progress
        val bob = if (colors.stomp) -sin(shown * PI) * metrics.cell * STOMP_BOB_FACTOR else 0.0
        moves.forEach { move ->
            val actor = move.enemyType.toActor()
            if (colors.steppedMove && progress < GHOST_UNTIL) {
                drawActor(ctx, actor, metrics.cellLeft(move.from.col), metrics.cellTop(move.from.row), metrics.cell, colors, modSprites, GHOST_ALPHA)
            }
            val col = move.from.col + (move.to.col - move.from.col) * shown
            val row = move.from.row + (move.to.row - move.from.row) * shown
            drawActor(
                ctx,
                actor,
                metrics.originX + col * metrics.cell,
                metrics.originY + row * metrics.cell + bob,
                metrics.cell,
                colors,
                modSprites,
                1.0,
                level.enemies.firstOrNull { it.position == move.to }?.id.orEmpty(),
            )
        }
    }

    private fun drawActor(
        ctx: CanvasRenderingContext2D,
        actor: CanvasActor,
        left: Double,
        top: Double,
        cell: Double,
        colors: WebBoardColors,
        modSprites: ModeSpriteSet,
        alpha: Double,
        enemyId: String = "",
    ) {
        val color = when (actor) {
            CanvasActor.PLAYER -> colors.player
            CanvasActor.KRYVAVITSA -> colors.kryvavitsa
            CanvasActor.SHADOW -> colors.shadow
        }
        ctx.save()
        ctx.globalAlpha = alpha
        if (colors.filledActors) {
            val inset = cell * FILLED_ACTOR_INSET
            ctx.fillStyle = color
            ctx.fillRect(left + inset, top + inset, cell - inset * 2.0, cell - inset * 2.0)
            ctx.restore()
            return
        }
        val sprite = when (actor) {
            CanvasActor.PLAYER -> modSprites.player
            CanvasActor.KRYVAVITSA -> modSprites.kryvavitsa
            CanvasActor.SHADOW -> modSprites.artwork?.let {
                modSprites.shadowVariants[it.shadowIndex(enemyId)]
            } ?: modSprites.shadow
        }
        if (sprite != null) {
            drawSprite(ctx, sprite, left, top, cell, alpha, pixelArt = modSprites.artwork != null)
            ctx.restore()
            return
        }
        val cx = left + cell / 2.0
        val cy = top + cell / 2.0
        ctx.fillStyle = color
        when (actor) {
            CanvasActor.PLAYER -> fillStar(ctx, cx, cy, cell * POLYGON_RADIUS_FACTOR)
            CanvasActor.KRYVAVITSA -> fillTriangle(ctx, cx, cy, cell * POLYGON_RADIUS_FACTOR)
            CanvasActor.SHADOW -> {
                ctx.beginPath()
                ctx.arc(cx, cy, cell * CIRCLE_RADIUS_FACTOR, 0.0, PI * 2.0)
                ctx.fill()
            }
        }
        ctx.restore()
    }

    private fun drawSprite(
        ctx: CanvasRenderingContext2D,
        image: Image,
        left: Double,
        top: Double,
        cell: Double,
        alpha: Double,
        pixelArt: Boolean,
    ) {
        val inset = cell * SPRITE_INSET_FACTOR
        val side = (cell - inset * 2.0).coerceAtLeast(1.0)
        ctx.save()
        ctx.globalAlpha = alpha
        val longest = maxOf(image.naturalWidth, image.naturalHeight)
        val width = if (pixelArt) side * image.naturalWidth / longest else side
        val height = if (pixelArt) side * image.naturalHeight / longest else side
        ctx.drawImage(image, left + (cell - width) / 2, top + (cell - height) / 2, width, height)
        ctx.restore()
    }

    private fun fillStar(ctx: CanvasRenderingContext2D, cx: Double, cy: Double, radius: Double) {
        val inner = radius * STAR_INNER_RADIUS_FACTOR
        ctx.beginPath()
        for (point in 0 until STAR_POINTS * 2) {
            val r = if (point % 2 == 0) radius else inner
            val angle = -PI / 2.0 + point * (PI / STAR_POINTS)
            val x = cx + r * cos(angle)
            val y = cy + r * sin(angle)
            if (point == 0) ctx.moveTo(x, y) else ctx.lineTo(x, y)
        }
        ctx.closePath()
        ctx.fill()
    }

    private fun fillTriangle(ctx: CanvasRenderingContext2D, cx: Double, cy: Double, radius: Double) {
        ctx.beginPath()
        for (vertex in 0 until TRIANGLE_VERTICES) {
            val angle = -PI / 2.0 + vertex * (2.0 * PI / TRIANGLE_VERTICES)
            val x = cx + radius * cos(angle)
            val y = cy + radius * sin(angle)
            if (vertex == 0) ctx.moveTo(x, y) else ctx.lineTo(x, y)
        }
        ctx.closePath()
        ctx.fill()
    }

    private fun drawCellHighlights(
        ctx: CanvasRenderingContext2D,
        cells: List<GamePosition>,
        metrics: WebBoardMetrics,
        fill: String,
        stroke: String,
    ) {
        val strokeWidth = max(HIGHLIGHT_MIN_PX, metrics.cell * HIGHLIGHT_WIDTH_FACTOR)
        val cell = metrics.cell
        cells.forEach { pos ->
            val left = metrics.cellLeft(pos.col)
            val top = metrics.cellTop(pos.row)
            ctx.fillStyle = fill
            ctx.fillRect(left, top, cell, cell)
            ctx.strokeStyle = stroke
            ctx.lineWidth = strokeWidth
            ctx.strokeRect(left, top, cell, cell)
        }
    }

    private fun drawGuideArrow(
        ctx: CanvasRenderingContext2D,
        level: GameLevelState,
        metrics: WebBoardMetrics,
        colors: WebBoardColors,
    ) {
        val target = GameGuideArrow.targetFor(level) ?: return
        val player = level.player.position
        val startX = metrics.centreX(player.col.toDouble())
        val startY = metrics.centreY(player.row.toDouble())
        val endX = metrics.centreX(target.col.toDouble())
        val endY = metrics.centreY(target.row.toDouble())
        if (startX == endX && startY == endY) return
        val width = max(ARROW_MIN_PX, metrics.cell * ARROW_WIDTH_FACTOR)
        ctx.save()
        ctx.strokeStyle = colors.guideArrow
        ctx.lineWidth = width
        ctx.asDynamic().lineCap = "round"
        ctx.beginPath()
        ctx.moveTo(startX, startY)
        ctx.lineTo(endX, endY)
        val back = atan2(endY - startY, endX - startX) + PI
        val head = metrics.cell * ARROW_HEAD_FACTOR
        listOf(back - ARROW_HEAD_ANGLE, back + ARROW_HEAD_ANGLE).forEach { angle ->
            ctx.moveTo(endX, endY)
            ctx.lineTo(endX + head * cos(angle), endY + head * sin(angle))
        }
        ctx.stroke()
        ctx.restore()
    }

    /**
     * Drawn before the cells, which cover the inner half of its lines: the whole frame stays outside them,
     * in the board inset, so the outer row and column are not narrower.
     */
    private fun drawBoardBorder(
        ctx: CanvasRenderingContext2D,
        board: GameBoard,
        metrics: WebBoardMetrics,
        colors: WebBoardColors,
    ) {
        val width = (metrics.cell * BORDER_WIDTH_FACTOR).coerceIn(BORDER_MIN_PX, BOARD_INSET_PX)
        ctx.save()
        ctx.strokeStyle = colors.border
        ctx.lineWidth = width * 2.0
        ctx.asDynamic().lineCap = "square"
        ctx.beginPath()
        for (row in 0 until board.height) {
            for (col in 0 until board.width) {
                if (!board.contains(GamePosition(row, col))) continue
                val left = metrics.cellLeft(col)
                val top = metrics.cellTop(row)
                val right = left + metrics.cell
                val bottom = top + metrics.cell
                if (!board.contains(GamePosition(row - 1, col))) {
                    ctx.moveTo(left, top)
                    ctx.lineTo(right, top)
                }
                if (!board.contains(GamePosition(row + 1, col))) {
                    ctx.moveTo(left, bottom)
                    ctx.lineTo(right, bottom)
                }
                if (!board.contains(GamePosition(row, col - 1))) {
                    ctx.moveTo(left, top)
                    ctx.lineTo(left, bottom)
                }
                if (!board.contains(GamePosition(row, col + 1))) {
                    ctx.moveTo(right, top)
                    ctx.lineTo(right, bottom)
                }
            }
        }
        ctx.stroke()
        ctx.restore()
    }

    private fun drawDefeatLine(
        ctx: CanvasRenderingContext2D,
        link: WebDefeatLink,
        metrics: WebBoardMetrics,
        colors: WebBoardColors,
    ) {
        val width = max(DEFEAT_MIN_PX, metrics.cell * DEFEAT_WIDTH_FACTOR)
        val fromX = metrics.centreX(link.player.col.toDouble())
        val fromY = metrics.centreY(link.player.row.toDouble())
        val toX = metrics.centreX(link.enemy.col.toDouble())
        val toY = metrics.centreY(link.enemy.row.toDouble())
        ctx.save()
        ctx.strokeStyle = colors.defeatLine
        ctx.lineWidth = width
        ctx.asDynamic().lineCap = "round"
        ctx.beginPath()
        if (fromX == toX && fromY == toY) {
            ctx.arc(fromX, fromY, metrics.cell * DEFEAT_RING_FACTOR, 0.0, PI * 2.0)
        } else {
            ctx.moveTo(fromX, fromY)
            ctx.lineTo(toX, toY)
        }
        ctx.stroke()
        ctx.restore()
    }

    private fun GameEnemyType?.toActor(): CanvasActor = when (this) {
        null -> CanvasActor.PLAYER
        GameEnemyType.KRYVAVITSA -> CanvasActor.KRYVAVITSA
        GameEnemyType.SHADOW -> CanvasActor.SHADOW
    }

    private fun prefersReducedMotion(): Boolean = try {
        window.matchMedia("(prefers-reduced-motion: reduce)").matches
    } catch (_: Throwable) {
        false
    }

    private companion object {
        const val DEFAULT_CANVAS_SIDE = 480.0
        const val ACTOR_ANIMATION_MS = 200.0
        const val INTRO_HIGHLIGHT_MS = 1_000
        const val BOARD_INSET_PX = 6.0
        const val GRID_STROKE_PX = 1.0
        const val BORDER_MIN_PX = 3.0
        const val BORDER_WIDTH_FACTOR = 0.08
        const val DEFEAT_MIN_PX = 3.0
        const val DEFEAT_WIDTH_FACTOR = 0.10
        const val DEFEAT_RING_FACTOR = 0.46
        const val HIGHLIGHT_MIN_PX = 2.0
        const val HIGHLIGHT_WIDTH_FACTOR = 0.07
        const val ARROW_MIN_PX = 3.0
        const val ARROW_WIDTH_FACTOR = 0.12
        const val ARROW_HEAD_FACTOR = 0.45
        const val ARROW_HEAD_ANGLE = 0.5
        const val EXIT_MIN_STROKE_PX = 2.0
        const val EXIT_STROKE_FACTOR = 0.07
        const val EXIT_INSET_FACTOR = 0.12
        const val STAR_POINTS = 5
        const val STAR_INNER_RADIUS_FACTOR = 0.4
        const val POLYGON_RADIUS_FACTOR = 0.5
        const val CIRCLE_RADIUS_FACTOR = 0.34
        const val SPRITE_INSET_FACTOR = 0.06
        const val FILLED_ACTOR_INSET = 0.1
        const val STOMP_BOB_FACTOR = 0.16
        const val STEP_FRAMES = 4.0
        const val GHOST_UNTIL = 0.5
        const val GHOST_ALPHA = 0.35
        const val TRIANGLE_VERTICES = 3
    }
}
