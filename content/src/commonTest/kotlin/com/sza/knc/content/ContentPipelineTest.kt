package com.sza.knc.content

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ContentPipelineTest {
    @Test
    fun buildInfoExposesValidManifestAndRulesHashes() {
        val sha256Regex = Regex("^[0-9a-f]{64}$")
        assertEquals(1, ContentBuildInfo.CONTENT_VERSION)
        assertTrue(sha256Regex.matches(ContentBuildInfo.CONTENT_MANIFEST_HASH))
        assertTrue(sha256Regex.matches(ContentBuildInfo.RULES_CONTENT_HASH))
    }

    @Test
    fun catalogHasAllCanonicalAssetsAndThirteenLocales() {
        assertEquals(18, ContentCatalog.ASSETS.size)
        assertEquals("en", ContentCatalog.DEFAULT_LOCALE)
        assertEquals(13, ContentCatalog.LOCALES.size)
        val byCode = ContentCatalog.LOCALES.associateBy { it.code }
        assertEquals("en_US", byCode["en"]?.ogLocale)
        assertEquals("ru_RU", byCode["ru"]?.ogLocale)
        assertEquals("uk_UA", byCode["uk"]?.ogLocale)
        assertEquals("zh_CN", byCode["zh"]?.ogLocale)
        assertNotNull(ContentCatalog.assetById("ic_game_door"))
        assertNotNull(ContentCatalog.assetById("ic_app_game"))
        assertNotNull(ContentCatalog.assetById("ic_app_help"))
    }

    @Test
    fun stringsCoverAllOneHundredTwoKeysWithFullLocaleParityAndFormatting() {
        assertEquals(102, ContentStrings.KEYS.size)
        for (loc in ContentCatalog.LOCALES) {
            val table = ContentStrings.allForLocale(loc.code)
            assertEquals(102, table.size, "Locale ${loc.code} should carry all 102 keys")
            for (key in ContentStrings.KEYS) {
                assertFalse(table[key].isNullOrBlank(), "Blank key $key in ${loc.code}")
            }
        }
        assertEquals(ContentStrings.get("game_title", "en"), ContentStrings.get("game_title", "xx-unknown"))
        assertEquals(
            "Level 4",
            ContentStrings.format("game_level", "en", 4),
        )
        assertEquals(
            "Monster at row 2, column 3. Board size 10 by 10.",
            ContentStrings.format("game_board_accessibility_summary", "en", "Monster", 2, 3, 10, 10),
        )
    }

    @Test
    fun modsAreOfficialDataOnlyAndSnapshotValidatesCleanly() {
        assertEquals(3, ContentMods.ALL.size)
        assertTrue(ContentMods.ALL.all { it.official && !it.affectsRules })
        assertNotNull(ContentMods.byGameMode("CLASSIC"))
        assertNotNull(ContentMods.byGameMode("KRYVAVITSA"))
        assertNotNull(ContentMods.byGameMode("CONTRAST"))
        assertTrue(ContentMods.ALL.all { "${it.nameKey}_hint" in ContentStrings.KEYS }, "Every mode needs its hint line")

        val errors = ContentDataValidator.validateSnapshot(ContentCatalog.snapshot()) { key, locale ->
            ContentStrings.get(key, locale)
        }
        assertEquals(emptyList(), errors)
    }

    @Test
    fun validatorRejectsCodeOrScriptBearingModData() {
        val codeKeyErrors = ContentDataValidator.validateRawModData(
            keys = setOf("schemaVersion", "id", "script"),
            values = listOf("return 1;"),
        )
        assertTrue(codeKeyErrors.any { it.contains("Forbidden code/script key") })

        val execSuffixErrors = ContentDataValidator.validateRawModData(
            keys = setOf("schemaVersion", "id", "kind"),
            values = listOf("mods/evil.js"),
        )
        assertTrue(execSuffixErrors.any { it.contains("Forbidden executable reference") })
    }
}
