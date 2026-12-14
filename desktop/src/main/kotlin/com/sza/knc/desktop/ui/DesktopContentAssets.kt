package com.sza.knc.desktop.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadSvgPainter
import androidx.compose.ui.unit.Density
import com.sza.knc.content.ContentCatalog
import com.sza.knc.content.ContentMods
import com.sza.knc.content.HistoricalArtwork
import com.sza.knc.core.game.GameMode
import com.sza.knc.desktop.DesktopLog
import java.io.IOException
import org.jetbrains.skia.Image

/** The figure set of a visual mode that draws sprites instead of shapes. */
class DesktopSprites(
    val player: Painter,
    val kryvavitsa: Painter,
    val shadow: Painter,
    val exit: Painter,
    val wall: Painter? = null,
    val historical: HistoricalArtwork? = null,
    val shadowVariants: List<Painter> = emptyList(),
) {
    fun shadowFor(enemyId: String): Painter = historical?.let { shadowVariants[it.shadowIndex(enemyId)] } ?: shadow
}

/**
 * Every picture the window shows, read once at start-up on the launching thread so the UI thread
 * never reads a resource. Painters draw at the size they are given, so one density serves all.
 */
class DesktopArtwork private constructor(
    val appIcon: Painter?,
    val helpIcon: Painter?,
    private val spritesByMode: Map<GameMode, DesktopSprites?>,
    private val legendById: Map<String, Painter?>,
) {
    fun sprites(mode: GameMode): DesktopSprites? = spritesByMode[mode]

    fun legend(assetId: String): Painter? = legendById[assetId]

    companion object {
        fun load(density: Density = Density(1f)): DesktopArtwork {
            val legendIds = GameMode.entries.flatMap { mode ->
                val assets = ContentMods.byGameMode(mode.name)?.assets
                listOfNotNull(
                    assets?.legendPlayer,
                    assets?.legendKryvavitsa,
                    assets?.legendShadow,
                    assets?.legendExit,
                    assets?.legendWall,
                )
            }.distinct()
            return DesktopArtwork(
                appIcon = DesktopContentAssets.painter(DesktopContentAssets.APP_ICON_ID, density)
                    ?.let { DesktopIdentityIcon(it) },
                helpIcon = DesktopContentAssets.painter("ic_app_help", density),
                spritesByMode = GameMode.entries.associateWith { DesktopContentAssets.sprites(it, density) },
                legendById = legendIds.associateWith { DesktopContentAssets.painter(it, density) },
            )
        }
    }
}

/**
 * The app icon: the white glyph on its identity plate. The bare glyph would vanish on a light
 * caption bar and on the About surface.
 */
private class DesktopIdentityIcon(private val glyph: Painter) : Painter() {
    override val intrinsicSize: Size get() = glyph.intrinsicSize

    override fun DrawScope.onDraw() {
        drawRect(color = DesktopPalette.IDENTITY_PLATE)
        with(glyph) { draw(size) }
    }
}

/** Loads the canonical SVG assets that the content module ships as JVM resources. */
object DesktopContentAssets {
    const val APP_ICON_ID = "ic_app_game"
    private const val RESOURCE_ROOT = "knc-content/"

    fun painter(assetId: String, density: Density): Painter? {
        val descriptor = ContentCatalog.assetById(assetId) ?: return null
        val stream = javaClass.classLoader.getResourceAsStream(RESOURCE_ROOT + descriptor.svgPath)
        if (stream == null) {
            DesktopLog.warn("Content asset $assetId is missing from the classpath")
            return null
        }
        return try {
            stream.use { loadSvgPainter(it, density) }
        } catch (exception: IOException) {
            DesktopLog.warn("Content asset $assetId could not be read", exception)
            null
        } catch (exception: IllegalArgumentException) {
            DesktopLog.warn("Content asset $assetId is not a readable SVG", exception)
            null
        }
    }

    /** Null when the mode draws shapes, or when a sprite is missing and shapes stand in for it. */
    fun sprites(mode: GameMode, density: Density): DesktopSprites? {
        val historical = HistoricalArtwork.forMode(mode.name)
        if (historical != null) {
            val frames = mutableMapOf<String, Painter>()
            for (path in historical.paths) {
                frames[path] = historicalPainter(path) ?: return null
            }
            return DesktopSprites(
                player = frames.getValue(historical.player),
                kryvavitsa = frames.getValue(historical.kryvavitsa),
                shadow = frames.getValue(historical.shadows.first()),
                exit = frames.getValue(historical.exit),
                wall = frames.getValue(historical.wall),
                historical = historical,
                shadowVariants = historical.shadows.map(frames::getValue),
            )
        }
        val assets = ContentMods.byGameMode(mode.name)?.assets ?: return null
        val player = assets.player?.let { painter(it, density) } ?: return null
        val kryvavitsa = assets.kryvavitsa?.let { painter(it, density) } ?: return null
        val shadow = assets.shadow?.let { painter(it, density) } ?: return null
        val exit = assets.exit?.let { painter(it, density) } ?: return null
        return DesktopSprites(player = player, kryvavitsa = kryvavitsa, shadow = shadow, exit = exit)
    }

    private fun historicalPainter(path: String): Painter? = try {
        val bytes = javaClass.classLoader.getResourceAsStream(RESOURCE_ROOT + path)?.use { it.readBytes() }
            ?: throw IOException("Missing classpath resource")
        BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap(), filterQuality = FilterQuality.None)
    } catch (exception: Exception) {
        DesktopLog.warn("Historical artwork $path could not be decoded", exception)
        null
    }
}
