package com.sza.knc.content

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Load the packaged, density-independent frames as one set for atomic fallback. */
fun HistoricalArtwork.loadBitmaps(resources: Resources): Map<String, Bitmap>? {
    val resourcePackage = resources.getResourcePackageName(R.drawable.ic_game_fig_monster)
    val options = BitmapFactory.Options().apply { inScaled = false }
    val bitmaps = mutableMapOf<String, Bitmap>()
    for (path in paths) {
        val name = path.removePrefix("knc26/assets/").substringBeforeLast('.').replace('/', '_').replace('-', '_')
        val id = resources.getIdentifier("knc_$name", "drawable", resourcePackage)
        val bitmap = if (id == 0) null else BitmapFactory.decodeResource(resources, id, options)
        bitmaps[path] = bitmap ?: return null
    }
    return bitmaps
}
