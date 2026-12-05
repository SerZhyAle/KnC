package com.sza.knc.core

import com.sza.knc.content.ContentBuildInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class BuildStampTest {
    @Test
    fun defaultsExposeRulesAndContentVersions() {
        assertEquals(1, CoreBuildInfo.RULES_VERSION)
        assertEquals(1, ContentBuildInfo.CONTENT_VERSION)
        val stamp = BuildStamp(appVersion = "2.60.9262.322")
        assertEquals("2.60.9262.322", stamp.appVersion)
        assertEquals(1, stamp.rulesVersion)
        assertEquals(1, stamp.contentVersion)
        assertEquals(ContentBuildInfo.CONTENT_MANIFEST_HASH, stamp.contentManifestHash)
    }
}
