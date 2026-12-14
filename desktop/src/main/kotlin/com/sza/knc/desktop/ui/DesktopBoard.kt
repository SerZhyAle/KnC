package com.sza.knc.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameCell
import com.sza.knc.core.game.GameDirection
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameGuideArrow
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.desktop.game.DesktopActorMove
import com.sza.knc.desktop.game.DesktopDefeatLink
import com.sza.knc.desktop.game.DesktopGameState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val ACTOR_ANIMATION_MS = 200
private const val INTRO_HIGHLIGHT_MS = 1_000L
private const val FOCUS_RING_DP = 3
private const val GRID_STROKE_DP = 1
private const val BORDER_MIN_DP = 3
private const val BORDER_WIDTH_FACTOR = 0.08f
private const val DEFEAT_MIN_DP = 3
private const val DEFEAT_WIDTH_FACTOR = 0.10f
private const val DEFEAT_RING_FACTOR = 0.46f
private const val HIGHLIGHT_MIN_DP = 2
private const val HIGHLIGHT_WIDTH_FACTOR = 0.07f
private const val HIGHLIGHT_CORNER_FACTOR = 0.12f
private const val ARROW_MIN_DP = 3
private const val ARROW_WIDTH_FACTOR = 0.12f
private const val ARROW_HEAD_FACTOR = 0.45f
private const val ARROW_HEAD_ANGLE = 0.5f
private const val EXIT_MIN_STROKE_DP = 2
private const val EXIT_STROKE_FACTOR = 0.07f
private const val EXIT_INSET_FACTOR = 0.12f
private const val STAR_POINTS = 5
private const val STAR_INNER_RADIUS_FACTOR = 0.4f
private const val POLYGON_RADIUS_FACTOR = 0.5f
private const val CIRCLE_RADIUS_FACTOR = 0.34f
private const val SPRITE_INSET_FACTOR = 0.06f
private const val FILLED_ACTOR_INSET = 0.1f
private const val STOMP_BOB_FACTOR = 0.16f
private const val STEP_FRAMES = 4f
private const val GHOST_UNTIL = 0.5f
private const val GHOST_ALPHA = 0.35f
private const val TRIANGLE_VERTICES = 3

private enum class BoardActor {
    PLAYER,
    KRYVAVITSA,
    SHADOW,
}

/**
 * The game board: cells, figures, the start highlight with the guide arrow, the capture line and the
 * move animation. A click asks for a move toward the clicked cell; keys are routed by the window.
 */
@Composable
fun DesktopBoard(
    game: DesktopGameState,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
    description: String,
    focusRequester: FocusRequester,
    onDirection: (GameDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var introVisible by remember(game.boardKey) { mutableStateOf(true) }
    LaunchedEffect(game.boardKey) {
        delay(INTRO_HIGHLIGHT_MS)
        introVisible = false
    }
    val progress = remember(game.turnSerial) { Animatable(if (game.turnMoves.isEmpty()) 1f else 0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(durationMillis = ACTOR_ANIMATION_MS, easing = LinearEasing))
    }
    val currentGame by rememberUpdatedState(game)
    val currentOnDirection by rememberUpdatedState(onDirection)
    Canvas(
        modifier = modifier
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = tap@{ offset ->
                        focusRequester.requestFocus()
                        val level = currentGame.levelState
                        val metrics = boardMetrics(size.width.toFloat(), size.height.toFloat(), level.board)
                            ?: return@tap
                        val direction = DesktopBoardGeometry.directionToward(
                            x = offset.x,
                            y = offset.y,
                            metrics = metrics,
                            board = level.board,
                            player = level.player.position,
                        ) ?: return@tap
                        currentOnDirection(direction)
                    },
                )
            },
    ) {
        val level = game.levelState
        val metrics = boardMetrics(size.width, size.height, level.board) ?: return@Canvas
        drawBoardBorder(level.board, metrics, colors)
        drawCells(level.board, metrics, colors, sprites)
        drawActors(level, game.turnMoves, progress.value, metrics, colors, sprites)
        if (introVisible) {
            drawCellHighlights(
                cells = (level.board.exitPositions() + level.player.position).distinct(),
                metrics = metrics,
                fill = colors.startHighlightFill,
                stroke = colors.startHighlightStroke,
            )
            drawGuideArrow(level, metrics, colors)
        }
        val defeat = game.defeatLink?.takeIf { game.status == GameStatus.GAME_OVER }
        if (defeat != null) {
            drawCellHighlights(
                cells = listOf(defeat.player, defeat.enemy).distinct(),
                metrics = metrics,
                fill = colors.defeatHighlightFill,
                stroke = colors.defeatHighlightStroke,
            )
        }
        if (defeat != null) drawDefeatLine(defeat, metrics, colors)
        if (focused) {
            val ring = FOCUS_RING_DP.dp.toPx()
            drawRect(
                color = colors.focusRing,
                topLeft = Offset(ring / 2f, ring / 2f),
                size = Size(size.width - ring, size.height - ring),
                style = Stroke(width = ring),
            )
        }
    }
}

/** Cells laid out with room for the focus ring and the whole frame around them. */
private fun Density.boardMetrics(width: Float, height: Float, board: GameBoard): DesktopBoardMetrics? {
    // Sized from the unframed cell, which is never smaller than the drawn one, so the frame always fits.
    val frame = borderWidth(minOf(width / board.width, height / board.height))
    return DesktopBoardGeometry.metrics(
        width = width,
        height = height,
        columns = board.width,
        rows = board.height,
        inset = FOCUS_RING_DP.dp.toPx() + frame,
    )
}

private fun Density.borderWidth(cell: Float): Float = max(BORDER_MIN_DP.dp.toPx(), cell * BORDER_WIDTH_FACTOR)

private fun DrawScope.drawCells(
    board: GameBoard,
    metrics: DesktopBoardMetrics,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
) {
    val cellSize = Size(metrics.cell, metrics.cell)
    val gridStroke = Stroke(width = GRID_STROKE_DP.dp.toPx())
    for (row in 0 until board.height) {
        for (column in 0 until board.width) {
            val cell = board.cellAt(GamePosition(row, column))
            if (cell == GameCell.VOID) continue
            val topLeft = Offset(metrics.cellLeft(column), metrics.cellTop(row))
            when (cell) {
                GameCell.WALL -> drawWallCell(topLeft, metrics.cell, colors, sprites)
                GameCell.EXIT -> drawExitCell(topLeft, metrics.cell, colors, sprites)
                else -> drawRect(color = colors.floor, topLeft = topLeft, size = cellSize)
            }
            drawRect(color = colors.grid, topLeft = topLeft, size = cellSize, style = gridStroke)
        }
    }
}

private fun DrawScope.drawWallCell(topLeft: Offset, cell: Float, colors: DesktopBoardColors, sprites: DesktopSprites?) {
    val wall = sprites?.wall
    drawRect(color = if (wall == null) colors.wall else colors.floor, topLeft = topLeft, size = Size(cell, cell))
    if (wall != null) drawSprite(wall, topLeft, cell, 1f)
}

private fun DrawScope.drawExitCell(topLeft: Offset, cell: Float, colors: DesktopBoardColors, sprites: DesktopSprites?) {
    val cellSize = Size(cell, cell)
    if (colors.filledActors) {
        drawRect(color = colors.exit, topLeft = topLeft, size = cellSize)
        return
    }
    drawRect(color = colors.floor, topLeft = topLeft, size = cellSize)
    if (sprites != null) {
        drawSprite(sprites.exit, topLeft, cell, alpha = 1f)
        return
    }
    val stroke = max(EXIT_MIN_STROKE_DP.dp.toPx(), cell * EXIT_STROKE_FACTOR)
    val inset = stroke / 2f + cell * EXIT_INSET_FACTOR
    val left = topLeft.x + inset
    val top = topLeft.y + inset
    val right = topLeft.x + cell - inset
    val bottom = topLeft.y + cell - inset
    if (right <= left || bottom <= top) return
    drawRect(
        color = colors.exit,
        topLeft = Offset(left, top),
        size = Size(right - left, bottom - top),
        style = Stroke(width = stroke),
    )
    drawLine(color = colors.exit, start = Offset(left, top), end = Offset(right, bottom), strokeWidth = stroke)
    drawLine(color = colors.exit, start = Offset(right, top), end = Offset(left, bottom), strokeWidth = stroke)
}

private fun DrawScope.drawActors(
    level: GameLevelState,
    moves: List<DesktopActorMove>,
    progress: Float,
    metrics: DesktopBoardMetrics,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
) {
    val animating = progress < 1f && moves.isNotEmpty()
    val moving = if (animating) moves.map { it.to }.toSet() else emptySet()
    val player = level.player.position
    if (player !in moving) {
        drawActor(BoardActor.PLAYER, cellTopLeft(player, metrics), metrics.cell, colors, sprites, alpha = 1f)
    }
    level.enemies.forEach { enemy ->
        if (enemy.position !in moving) {
            drawActor(enemy.type.toActor(), cellTopLeft(enemy.position, metrics), metrics.cell, colors, sprites, 1f, enemy.id)
        }
    }
    if (!animating) return
    val shown = if (colors.steppedMove) floor(progress * STEP_FRAMES) / STEP_FRAMES else progress
    val bob = if (colors.stomp) -sin(shown * PI.toFloat()) * metrics.cell * STOMP_BOB_FACTOR else 0f
    moves.forEach { move ->
        val actor = move.enemyType.toActor()
        val enemyId = level.enemies.firstOrNull { it.position == move.to }?.id.orEmpty()
        if (colors.steppedMove && progress < GHOST_UNTIL) {
            drawActor(actor, cellTopLeft(move.from, metrics), metrics.cell, colors, sprites, alpha = GHOST_ALPHA)
        }
        val column = move.from.col + (move.to.col - move.from.col) * shown
        val row = move.from.row + (move.to.row - move.from.row) * shown
        val topLeft = Offset(metrics.originX + column * metrics.cell, metrics.originY + row * metrics.cell + bob)
        drawActor(actor, topLeft, metrics.cell, colors, sprites, alpha = 1f, enemyId = enemyId)
    }
}

private fun cellTopLeft(position: GamePosition, metrics: DesktopBoardMetrics): Offset =
    Offset(metrics.cellLeft(position.col), metrics.cellTop(position.row))

private fun GameEnemyType?.toActor(): BoardActor = when (this) {
    null -> BoardActor.PLAYER
    GameEnemyType.KRYVAVITSA -> BoardActor.KRYVAVITSA
    GameEnemyType.SHADOW -> BoardActor.SHADOW
}

private fun DrawScope.drawActor(
    actor: BoardActor,
    topLeft: Offset,
    cell: Float,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
    alpha: Float,
    enemyId: String = "",
) {
    val color = when (actor) {
        BoardActor.PLAYER -> colors.player
        BoardActor.KRYVAVITSA -> colors.kryvavitsa
        BoardActor.SHADOW -> colors.shadow
    }
    if (colors.filledActors) {
        val inset = cell * FILLED_ACTOR_INSET
        drawRect(
            color = color,
            topLeft = Offset(topLeft.x + inset, topLeft.y + inset),
            size = Size(cell - inset * 2f, cell - inset * 2f),
            alpha = alpha,
        )
        return
    }
    if (sprites != null) {
        val painter = when (actor) {
            BoardActor.PLAYER -> sprites.player
            BoardActor.KRYVAVITSA -> sprites.kryvavitsa
            BoardActor.SHADOW -> if (enemyId.isEmpty()) sprites.shadow else sprites.shadowFor(enemyId)
        }
        drawSprite(painter, topLeft, cell, alpha)
        return
    }
    val centre = Offset(topLeft.x + cell / 2f, topLeft.y + cell / 2f)
    when (actor) {
        BoardActor.PLAYER -> drawPath(path = starPath(centre, cell * POLYGON_RADIUS_FACTOR), color = color, alpha = alpha)
        BoardActor.KRYVAVITSA ->
            drawPath(path = trianglePath(centre, cell * POLYGON_RADIUS_FACTOR), color = color, alpha = alpha)
        BoardActor.SHADOW -> drawCircle(color = color, radius = cell * CIRCLE_RADIUS_FACTOR, center = centre, alpha = alpha)
    }
}

private fun DrawScope.drawSprite(painter: Painter, topLeft: Offset, cell: Float, alpha: Float) {
    val inset = cell * SPRITE_INSET_FACTOR
    val side = (cell - inset * 2f).coerceAtLeast(1f)
    val intrinsic = painter.intrinsicSize
    val longest = maxOf(intrinsic.width, intrinsic.height)
    val drawn = if (painter is BitmapPainter && longest > 0) intrinsic * (side / longest) else Size(side, side)
    translate(left = topLeft.x + (cell - drawn.width) / 2f, top = topLeft.y + (cell - drawn.height) / 2f) {
        with(painter) {
            draw(size = drawn, alpha = alpha)
        }
    }
}

private fun starPath(centre: Offset, radius: Float): Path = Path().apply {
    val inner = radius * STAR_INNER_RADIUS_FACTOR
    for (point in 0 until STAR_POINTS * 2) {
        val pointRadius = if (point % 2 == 0) radius else inner
        val angle = -PI / 2 + point * (PI / STAR_POINTS)
        val x = centre.x + pointRadius * cos(angle).toFloat()
        val y = centre.y + pointRadius * sin(angle).toFloat()
        if (point == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun trianglePath(centre: Offset, radius: Float): Path = Path().apply {
    for (vertex in 0 until TRIANGLE_VERTICES) {
        val angle = -PI / 2 + vertex * (2 * PI / TRIANGLE_VERTICES)
        val x = centre.x + radius * cos(angle).toFloat()
        val y = centre.y + radius * sin(angle).toFloat()
        if (vertex == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun DrawScope.drawCellHighlights(
    cells: List<GamePosition>,
    metrics: DesktopBoardMetrics,
    fill: Color,
    stroke: Color,
) {
    val strokeWidth = max(HIGHLIGHT_MIN_DP.dp.toPx(), metrics.cell * HIGHLIGHT_WIDTH_FACTOR)
    val corner = CornerRadius(metrics.cell * HIGHLIGHT_CORNER_FACTOR, metrics.cell * HIGHLIGHT_CORNER_FACTOR)
    val cellSize = Size(metrics.cell, metrics.cell)
    cells.forEach { position ->
        val topLeft = cellTopLeft(position, metrics)
        drawRoundRect(color = fill, topLeft = topLeft, size = cellSize, cornerRadius = corner)
        drawRoundRect(
            color = stroke,
            topLeft = topLeft,
            size = cellSize,
            cornerRadius = corner,
            style = Stroke(width = strokeWidth),
        )
    }
}

private fun DrawScope.drawGuideArrow(level: GameLevelState, metrics: DesktopBoardMetrics, colors: DesktopBoardColors) {
    val target = GameGuideArrow.targetFor(level) ?: return
    val player = level.player.position
    val start = Offset(metrics.centreX(player.col.toFloat()), metrics.centreY(player.row.toFloat()))
    val end = Offset(metrics.centreX(target.col.toFloat()), metrics.centreY(target.row.toFloat()))
    if (start == end) return
    val width = max(ARROW_MIN_DP.dp.toPx(), metrics.cell * ARROW_WIDTH_FACTOR)
    drawLine(color = colors.guideArrow, start = start, end = end, strokeWidth = width, cap = StrokeCap.Round)
    val back = atan2(end.y - start.y, end.x - start.x) + PI.toFloat()
    val head = metrics.cell * ARROW_HEAD_FACTOR
    listOf(back - ARROW_HEAD_ANGLE, back + ARROW_HEAD_ANGLE).forEach { angle ->
        drawLine(
            color = colors.guideArrow,
            start = end,
            end = Offset(end.x + head * cos(angle), end.y + head * sin(angle)),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Drawn before the cells, which cover the inner half of its lines: the whole frame stays outside them,
 * so the outer row and column are not narrower.
 */
private fun DrawScope.drawBoardBorder(board: GameBoard, metrics: DesktopBoardMetrics, colors: DesktopBoardColors) {
    val width = borderWidth(metrics.cell) * 2f
    fun edge(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(colors.border, Offset(x1, y1), Offset(x2, y2), strokeWidth = width, cap = StrokeCap.Square)
    for (row in 0 until board.height) {
        for (column in 0 until board.width) {
            if (!board.contains(GamePosition(row, column))) continue
            val left = metrics.cellLeft(column)
            val top = metrics.cellTop(row)
            val right = left + metrics.cell
            val bottom = top + metrics.cell
            if (!board.contains(GamePosition(row - 1, column))) edge(left, top, right, top)
            if (!board.contains(GamePosition(row + 1, column))) edge(left, bottom, right, bottom)
            if (!board.contains(GamePosition(row, column - 1))) edge(left, top, left, bottom)
            if (!board.contains(GamePosition(row, column + 1))) edge(right, top, right, bottom)
        }
    }
}

private fun DrawScope.drawDefeatLine(link: DesktopDefeatLink, metrics: DesktopBoardMetrics, colors: DesktopBoardColors) {
    val width = max(DEFEAT_MIN_DP.dp.toPx(), metrics.cell * DEFEAT_WIDTH_FACTOR)
    val from = Offset(metrics.centreX(link.player.col.toFloat()), metrics.centreY(link.player.row.toFloat()))
    val to = Offset(metrics.centreX(link.enemy.col.toFloat()), metrics.centreY(link.enemy.row.toFloat()))
    if (from == to) {
        drawCircle(
            color = colors.defeatLine,
            radius = metrics.cell * DEFEAT_RING_FACTOR,
            center = from,
            style = Stroke(width = width),
        )
    } else {
        drawLine(color = colors.defeatLine, start = from, end = to, strokeWidth = width, cap = StrokeCap.Round)
    }
}

/** A legend row's picture: one cell drawn exactly as the board draws it in the current mode. */
enum class DesktopLegendItem {
    PLAYER,
    KRYVAVITSA,
    SHADOW,
    EXIT,
    WALL,
}

@Composable
fun DesktopLegendIcon(
    item: DesktopLegendItem,
    colors: DesktopBoardColors,
    sprites: DesktopSprites?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cell = minOf(size.width, size.height)
        val topLeft = Offset((size.width - cell) / 2f, (size.height - cell) / 2f)
        val cellSize = Size(cell, cell)
        when (item) {
            DesktopLegendItem.WALL -> drawWallCell(topLeft, cell, colors, sprites)
            DesktopLegendItem.EXIT -> drawExitCell(topLeft, cell, colors, sprites)
            DesktopLegendItem.PLAYER, DesktopLegendItem.KRYVAVITSA, DesktopLegendItem.SHADOW -> {
                drawRect(color = colors.floor, topLeft = topLeft, size = cellSize)
                val actor = when (item) {
                    DesktopLegendItem.KRYVAVITSA -> BoardActor.KRYVAVITSA
                    DesktopLegendItem.SHADOW -> BoardActor.SHADOW
                    else -> BoardActor.PLAYER
                }
                drawActor(actor, topLeft, cell, colors, sprites, alpha = 1f)
            }
        }
        drawRect(color = colors.grid, topLeft = topLeft, size = cellSize, style = Stroke(width = GRID_STROKE_DP.dp.toPx()))
    }
}
