package com.sza.knc.wear

import com.sza.knc.wear.tile.WearTileLayoutSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WearTileLayoutSpecTest {

    @Test
    fun singleDestinationTileTargetsWearMainActivity() {
        val model = WearTileLayoutSpec.buildModel(
            packageName = "com.sza.knc.wear.dev",
            title = "Kryvavitsa",
            actionLabel = "Play",
        )
        assertEquals("com.sza.knc.wear.dev", model.packageName)
        assertEquals("com.sza.knc.wear.WearMainActivity", model.activityClassName)
        assertEquals(WearTileLayoutSpec.ICON_RESOURCE_ID, model.iconResourceId)
        assertEquals("Kryvavitsa", model.title)
        assertEquals("Play", model.actionLabel)
        assertFalse(model.title.contains("FMS", ignoreCase = true))
    }
}
