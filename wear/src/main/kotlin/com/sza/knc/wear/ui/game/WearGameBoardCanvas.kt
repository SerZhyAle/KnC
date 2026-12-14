package com.sza.knc.wear.ui.game

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.content.R as ContentR
import com.sza.knc.content.loadBitmaps
import com.sza.knc.core.game.GameBoard
import com.sza.knc.core.game.GameCell
import com.sza.knc.core.game.GameEnemyType
import com.sza.knc.core.game.GameGuideArrow
import com.sza.knc.core.game.GameLevelState
import com.sza.knc.core.game.GameMode
import com.sza.knc.core.game.GamePosition
import com.sza.knc.core.game.GameStatus
import com.sza.knc.wear.ui.theme.WearBoardPalette
import com.sza.knc.wear.ui.theme.WearBoardThemeResolver
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val CELL_GAP_FRACTION = 0.08f
private const val ACTOR_RADIUS_FRACTION = 0.34f
private const val SHADOW_RADIUS_FRACTION = 0.26f
private const val HALF = 0.5f
private const val EXIT_FILL_FRACTION = 0.36f
private const val EXIT_RING_FRACTION = 0.46f
private const val EXIT_STROKE_WIDTH_FRACTION = 0.06f
private const val CAPTURE_BAR_FRACTION = 0.16f
private const val CROSSHAIR_ARM_FRACTION = 0.22f
private const val ARROW_HEAD_ANGLE = 0.5f
private const val ARROW_HEAD_FACTOR = 0.45f
private const val ARROW_WIDTH_FACTOR = 0.12f
private const val CONTRAST_INSET_FRACTION = 0.12f
private const val CONTRAST_STROKE_FRACTION = 0.10f
private const val CONTRAST_PLAYER_DOT_FRACTION = 0.16f
private const val CONTRAST_CROSS_ARM_FRACTION = 0.22f
private const val CONTRAST_SHADOW_RING_FRACTION = 0.18f
private const val SPRITE_INSET_FRACTION = 0.08f

private class BoardMetrics(val cell: Float, val originX: Float, val originY: Float)

private data class BoardPainters(
    val player: Painter,
    val kryvavitsa: Painter,
    val shadow: Painter,
    val exit: Painter,
    val wall: Painter? = null,
    val historical: HistoricalArtwork? = null,
    val shadowVariants: List<Painter> = emptyList(),
)

@Composable
internal fun rememberHistoricalPainters(artwork: HistoricalArtwork?): Map<String, Painter>? {
    val resources = LocalContext.current.resources
    return remember(artwork, resources) {
        artwork?.loadBitmaps(resources)?.mapValues {
            BitmapPainter(it.value.asImageBitmap(), filterQuality = FilterQuality.None)
        }
    }
}

@Composable
fun WearGameBoardCanvas(
    level: GameLevelState,
    mode: GameMode,
    contentDescription: String,
    modifier: Modifier = Modifier,
    showGuideArrow: Boolean = false,
    capturedBy: GameEnemyType? = null,
    capturedByPosition: GamePosition? = null,
) {
    val artwork = HistoricalArtwork.forMode(mode.name)
    val frames = rememberHistoricalPainters(artwork)
    val basePalette = WearBoardThemeResolver.paletteFor(mode)
    val palette = if (artwork != null && frames != null) {
        basePalette.copy(floor = WearBoardThemeResolver.parseHexColorOrDefault(artwork.floorColor, 0xFFFFFFFFL))
    } else basePalette
    val context = LocalContext.current
    LaunchedEffect(mode, frames) {
        if (artwork != null && frames == null) {
            Toast.makeText(context, ContentR.string.game_mode_artwork_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    val descriptor = ContentMods.byGameMode(mode.name)
    val spritePainters = if (artwork != null && frames != null) {
        BoardPainters(
            player = frames.getValue(artwork.player),
            kryvavitsa = frames.getValue(artwork.kryvavitsa),
            shadow = frames.getValue(artwork.shadows.first()),
            exit = frames.getValue(artwork.exit),
            wall = frames.getValue(artwork.wall),
            historical = artwork,
            shadowVariants = artwork.shadows.map(frames::getValue),
        )
    } else if (palette.usesSprites && descriptor != null) {
        val assets = descriptor.assets
        val p = assets.player?.let { painterResource(WearContentResolver.drawableForAssetId(it)) }
        val k = assets.kryvavitsa?.let { painterResource(WearContentResolver.drawableForAssetId(it)) }
        val s = assets.shadow?.let { painterResource(WearContentResolver.drawableForAssetId(it)) }
        val e = assets.exit?.let { painterResource(WearContentResolver.drawableForAssetId(it)) }
        if (p != null && k != null && s != null && e != null) {
            BoardPainters(player = p, kryvavitsa = k, shadow = s, exit = e)
        } else {
            null
        }
    } else {
        null
    }

    Canvas(
        modifier = modifier.semantics { this.contentDescription = contentDescription },
    ) {
        val metrics = metricsFor(level.board, size)
        drawCells(level.board, metrics, palette, spritePainters)
        if (showGuideArrow) {
            drawGuideArrow(level, metrics, palette)
        }
        drawActors(level, metrics, palette, spritePainters)
        if (level.status == GameStatus.GAME_OVER && capturedBy != null && capturedByPosition != null) {
            drawCaptureBar(level, metrics, palette, capturedBy, capturedByPosition)
        }
    }
}

private fun metricsFor(board: GameBoard, size: Size): BoardMetrics {
    val cell = minOf(size.width / board.width, size.height / board.height)
    return BoardMetrics(
        cell = cell,
        originX = (size.width - cell * board.width) * HALF,
        originY = (size.height - cell * board.height) * HALF,
    )
}

private fun DrawScope.drawCells(
    board: GameBoard,
    metrics: BoardMetrics,
    palette: WearBoardPalette,
    sprites: BoardPainters?,
) {
    val gap = metrics.cell * CELL_GAP_FRACTION
    val tile = metrics.cell - gap
    for (row in 0 until board.height) {
        for (col in 0 until board.width) {
            val cell = board.cellAt(GamePosition(row, col))
            val topLeft = Offset(
                x = metrics.originX + col * metrics.cell + gap * HALF,
                y = metrics.originY + row * metrics.cell + gap * HALF,
            )
            when (cell) {
                GameCell.FLOOR -> drawRect(palette.floor, topLeft, Size(tile, tile))
                GameCell.WALL -> {
                    val wall = sprites?.wall
                    drawRect(if (wall == null) palette.wall else palette.floor, topLeft, Size(tile, tile))
                    if (wall != null) drawPainterInCell(wall, topLeft, tile)
                    if (palette.filledActors) {
                        val inset = tile * CONTRAST_INSET_FRACTION
                        drawRect(
                            color = palette.contrastEmblem,
                            topLeft = Offset(topLeft.x + inset, topLeft.y + inset),
                            size = Size(tile - inset * 2f, tile - inset * 2f),
                            style = Stroke(width = (tile * EXIT_STROKE_WIDTH_FRACTION).coerceAtLeast(1f)),
                        )
                    }
                }
                GameCell.EXIT -> {
                    drawRect(palette.floor, topLeft, Size(tile, tile))
                    if (sprites != null) {
                        drawPainterInCell(sprites.exit, topLeft, tile)
                    } else {
                        drawExitCell(palette, topLeft, tile)
                    }
                }
                GameCell.VOID -> Unit
            }
        }
    }
}

private fun DrawScope.drawExitCell(palette: WearBoardPalette, topLeft: Offset, tile: Float) {
    val centre = Offset(topLeft.x + tile * HALF, topLeft.y + tile * HALF)
    drawPath(
        path = diamondPath(centre, tile * EXIT_FILL_FRACTION),
        color = palette.exit,
    )
    drawPath(
        path = diamondPath(centre, tile * EXIT_RING_FRACTION),
        color = if (palette.filledActors) palette.contrastEmblem else palette.exit,
        style = Stroke(width = (tile * EXIT_STROKE_WIDTH_FRACTION).coerceAtLeast(1f)),
    )
}

private fun diamondPath(centre: Offset, radius: Float): Path = Path().apply {
    moveTo(centre.x, centre.y - radius)
    lineTo(centre.x + radius, centre.y)
    lineTo(centre.x, centre.y + radius)
    lineTo(centre.x - radius, centre.y)
    close()
}

private fun DrawScope.drawGuideArrow(
    level: GameLevelState,
    metrics: BoardMetrics,
    palette: WearBoardPalette,
) {
    val target = GameGuideArrow.targetFor(level) ?: return
    val start = centreOf(level.player.position, metrics)
    val end = centreOf(target, metrics)
    if (start == end) return
    val width = (metrics.cell * ARROW_WIDTH_FACTOR).coerceAtLeast(1.5f)
    drawLine(
        color = palette.guideArrow,
        start = start,
        end = end,
        strokeWidth = width,
        cap = StrokeCap.Round,
    )
    val backAngle = atan2(end.y - start.y, end.x - start.x) + PI.toFloat()
    val headLength = metrics.cell * ARROW_HEAD_FACTOR
    listOf(backAngle - ARROW_HEAD_ANGLE, backAngle + ARROW_HEAD_ANGLE).forEach { angle ->
        drawLine(
            color = palette.guideArrow,
            start = end,
            end = Offset(
                x = end.x + headLength * cos(angle),
                y = end.y + headLength * sin(angle),
            ),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.drawActors(
    level: GameLevelState,
    metrics: BoardMetrics,
    palette: WearBoardPalette,
    sprites: BoardPainters?,
) {
    val gap = metrics.cell * CELL_GAP_FRACTION
    val tile = metrics.cell - gap
    level.enemies.forEach { enemy ->
        val isKryvavitsa = enemy.type == GameEnemyType.KRYVAVITSA
        val topLeft = cellTopLeft(enemy.position, metrics, gap)
        val centre = centreOf(enemy.position, metrics)
        when {
            sprites != null -> drawPainterInCell(
                painter = if (isKryvavitsa) sprites.kryvavitsa else sprites.historical?.let {
                    sprites.shadowVariants[it.shadowIndex(enemy.id)]
                } ?: sprites.shadow,
                topLeft = topLeft,
                tile = tile,
            )
            palette.filledActors -> drawContrastEnemy(palette, topLeft, tile, centre, isKryvavitsa)
            else -> drawCircle(
                color = if (isKryvavitsa) palette.kryvavitsa else palette.shadow,
                radius = metrics.cell * if (isKryvavitsa) ACTOR_RADIUS_FRACTION else SHADOW_RADIUS_FRACTION,
                center = centre,
            )
        }
    }

    val playerTopLeft = cellTopLeft(level.player.position, metrics, gap)
    val playerCentre = centreOf(level.player.position, metrics)
    when {
        sprites != null -> drawPainterInCell(sprites.player, playerTopLeft, tile)
        palette.filledActors -> drawContrastPlayer(palette, playerTopLeft, tile, playerCentre)
        else -> drawCircle(
            color = palette.player,
            radius = metrics.cell * ACTOR_RADIUS_FRACTION,
            center = playerCentre,
        )
    }
}

private fun DrawScope.drawContrastEnemy(
    palette: WearBoardPalette,
    topLeft: Offset,
    tile: Float,
    centre: Offset,
    isKryvavitsa: Boolean,
) {
    val strokeWidth = (tile * CONTRAST_STROKE_FRACTION).coerceAtLeast(1.5f)
    if (isKryvavitsa) {
        drawRect(palette.kryvavitsa, topLeft, Size(tile, tile))
        val arm = tile * CONTRAST_CROSS_ARM_FRACTION
        drawLine(
            color = palette.contrastEmblem,
            start = Offset(centre.x - arm, centre.y - arm),
            end = Offset(centre.x + arm, centre.y + arm),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = palette.contrastEmblem,
            start = Offset(centre.x + arm, centre.y - arm),
            end = Offset(centre.x - arm, centre.y + arm),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    } else {
        val inset = tile * CONTRAST_INSET_FRACTION
        drawRect(
            color = palette.shadow,
            topLeft = Offset(topLeft.x + inset, topLeft.y + inset),
            size = Size(tile - inset * 2f, tile - inset * 2f),
        )
        drawCircle(
            color = palette.contrastEmblem,
            radius = tile * CONTRAST_SHADOW_RING_FRACTION,
            center = centre,
            style = Stroke(width = strokeWidth),
        )
    }
}

private fun DrawScope.drawContrastPlayer(
    palette: WearBoardPalette,
    topLeft: Offset,
    tile: Float,
    centre: Offset,
) {
    drawRect(palette.player, topLeft, Size(tile, tile))
    drawCircle(
        color = palette.contrastEmblem,
        radius = tile * CONTRAST_PLAYER_DOT_FRACTION,
        center = centre,
    )
}

private fun DrawScope.drawPainterInCell(
    painter: Painter,
    topLeft: Offset,
    tile: Float,
) {
    val inset = tile * SPRITE_INSET_FRACTION
    val iconSize = (tile - inset * 2f).coerceAtLeast(1f)
    val intrinsic = painter.intrinsicSize
    val longest = maxOf(intrinsic.width, intrinsic.height)
    val drawn = if (painter is BitmapPainter && longest > 0) intrinsic * (iconSize / longest) else Size(iconSize, iconSize)
    translate(left = topLeft.x + (tile - drawn.width) / 2f, top = topLeft.y + (tile - drawn.height) / 2f) {
        with(painter) {
            draw(size = drawn)
        }
    }
}

private fun DrawScope.drawCaptureBar(
    level: GameLevelState,
    metrics: BoardMetrics,
    palette: WearBoardPalette,
    capturedBy: GameEnemyType,
    capturedByPosition: GamePosition,
) {
    val from = centreOf(capturedByPosition, metrics)
    val to = centreOf(level.player.position, metrics)
    val color = if (capturedBy == GameEnemyType.KRYVAVITSA) palette.kryvavitsa else palette.shadow
    val width = (metrics.cell * CAPTURE_BAR_FRACTION).coerceAtLeast(2f)
    if (from == to) {
        val arm = metrics.cell * CROSSHAIR_ARM_FRACTION
        drawLine(
            color = color,
            start = Offset(from.x - arm, from.y),
            end = Offset(from.x + arm, from.y),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(from.x, from.y - arm),
            end = Offset(from.x, from.y + arm),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    } else {
        drawLine(
            color = color,
            start = from,
            end = to,
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    }
}

private fun cellTopLeft(position: GamePosition, metrics: BoardMetrics, gap: Float): Offset = Offset(
    x = metrics.originX + position.col * metrics.cell + gap * HALF,
    y = metrics.originY + position.row * metrics.cell + gap * HALF,
)

private fun centreOf(position: GamePosition, metrics: BoardMetrics): Offset = Offset(
    x = metrics.originX + (position.col + HALF) * metrics.cell,
    y = metrics.originY + (position.row + HALF) * metrics.cell,
)
