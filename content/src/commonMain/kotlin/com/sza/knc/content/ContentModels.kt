package com.sza.knc.content

data class ContentAssetDescriptor(
    val id: String,
    val svgPath: String,
    val width: Int,
    val height: Int,
    val monochrome: Boolean,
    val autoMirrored: Boolean,
    val sha256: String,
)

data class ContentLocaleDescriptor(
    val code: String,
    val ogLocale: String,
    val androidQualifier: String,
)

data class ContentModTheme(
    val floorColor: String,
    val wallColor: String,
    val exitColor: String,
    val playerColor: String,
    val kryvavitsaColor: String,
    val shadowColor: String,
    val stompAnimation: Boolean,
    val filledActors: Boolean,
    val steppedMove: Boolean,
)

data class ContentModAssets(
    val player: String?,
    val kryvavitsa: String?,
    val shadow: String?,
    val exit: String?,
    val wall: String?,
    val legendPlayer: String,
    val legendKryvavitsa: String,
    val legendShadow: String,
    val legendExit: String,
    val legendWall: String,
)

data class ContentModHelpKeys(
    val intro: String,
    val rules: String,
    val legendPlayer: String,
    val legendKryvavitsa: String,
    val legendShadow: String,
    val legendExit: String,
    val legendWall: String,
)

data class ContentModProvenance(
    val source: String,
    val license: String,
    val notes: String,
)

data class ContentModDescriptor(
    val schemaVersion: Int,
    val id: String,
    val kind: String,
    val official: Boolean,
    val affectsRules: Boolean,
    val gameMode: String,
    val nameKey: String,
    val descriptionKey: String,
    val sha256: String,
    val theme: ContentModTheme,
    val assets: ContentModAssets,
    val helpStringKeys: ContentModHelpKeys,
    val provenance: ContentModProvenance,
)

data class ContentManifestSnapshot(
    val contentVersion: Int,
    val manifestHash: String,
    val rulesContentHash: String,
    val defaultLocale: String,
    val locales: List<ContentLocaleDescriptor>,
    val assets: List<ContentAssetDescriptor>,
    val mods: List<ContentModDescriptor>,
    val stringKeys: Set<String>,
)

object ContentStringFormatter {
    private val placeholderRegex = Regex("%(\\d+)\\$[sd]")

    fun format(template: String, vararg args: Any): String {
        if (args.isEmpty()) return template
        return placeholderRegex.replace(template) { match ->
            val oneBasedIndex = match.groupValues[1].toIntOrNull()
            if (oneBasedIndex == null || oneBasedIndex < 1 || oneBasedIndex > args.size) {
                match.value
            } else {
                args[oneBasedIndex - 1].toString()
            }
        }
    }
}

object ContentDataValidator {
    private val sha256Regex = Regex("^[0-9a-f]{64}$")
    private val hexColorRegex = Regex("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")
    private val allowedTopLevelModKeys = setOf(
        "schemaVersion",
        "id",
        "kind",
        "official",
        "affectsRules",
        "gameMode",
        "nameKey",
        "descriptionKey",
        "theme",
        "assets",
        "helpStringKeys",
        "provenance",
    )
    private val forbiddenCodeKeys = setOf(
        "code",
        "script",
        "eval",
        "command",
        "exec",
        "wasm",
        "js",
        "kotlin",
        "class",
        "jar",
        "dex",
        "plugin",
        "hook",
        "handler",
    )
    private val forbiddenValueTokens = listOf(
        "<script",
        "javascript:",
        "data:text/html",
    )
    private val forbiddenExecutableSuffixes = listOf(
        ".kt",
        ".java",
        ".js",
        ".mjs",
        ".cjs",
        ".wasm",
        ".jar",
        ".dex",
        ".class",
        ".exe",
        ".dll",
        ".so",
        ".ps1",
        ".sh",
        ".bat",
        ".cmd",
    )

    fun validateRawModData(keys: Set<String>, values: List<String>): List<String> {
        val errors = mutableListOf<String>()
        for (key in keys) {
            val lowered = key.lowercase()
            if (lowered in forbiddenCodeKeys) {
                errors += "Forbidden code/script key '$key' in data-only mod"
            } else if (key !in allowedTopLevelModKeys) {
                errors += "Unknown top-level mod key '$key'"
            }
        }
        for (rawVal in values) {
            val lowered = rawVal.lowercase()
            for (token in forbiddenValueTokens) {
                if (lowered.contains(token)) {
                    errors += "Forbidden script token '$token' in mod value"
                }
            }
            for (suffix in forbiddenExecutableSuffixes) {
                if (lowered.endsWith(suffix)) {
                    errors += "Forbidden executable reference ending with '$suffix' in mod value"
                }
            }
        }
        return errors
    }

    fun validateSnapshot(
        snapshot: ContentManifestSnapshot,
        stringsResolver: (key: String, locale: String) -> String?,
    ): List<String> {
        val errors = mutableListOf<String>()
        if (snapshot.contentVersion < 1) {
            errors += "contentVersion must be >= 1"
        }
        if (!sha256Regex.matches(snapshot.manifestHash)) {
            errors += "Invalid manifestHash: ${snapshot.manifestHash}"
        }
        if (!sha256Regex.matches(snapshot.rulesContentHash)) {
            errors += "Invalid rulesContentHash: ${snapshot.rulesContentHash}"
        }
        if (snapshot.locales.none { it.code == snapshot.defaultLocale }) {
            errors += "Missing defaultLocale '${snapshot.defaultLocale}' in locales"
        }
        val assetIds = snapshot.assets.map { it.id }.toSet()
        for (asset in snapshot.assets) {
            if (!sha256Regex.matches(asset.sha256)) {
                errors += "Asset '${asset.id}' has invalid sha256"
            }
            if (asset.width <= 0 || asset.height <= 0) {
                errors += "Asset '${asset.id}' has non-positive dimensions"
            }
        }
        for (key in snapshot.stringKeys) {
            for (locale in snapshot.locales) {
                val value = stringsResolver(key, locale.code)
                if (value.isNullOrBlank()) {
                    errors += "Missing string '$key' for locale '${locale.code}'"
                }
            }
        }
        for (mod in snapshot.mods) {
            if (mod.schemaVersion != 1) {
                errors += "Mod '${mod.id}' unsupported schemaVersion ${mod.schemaVersion}"
            }
            if (!sha256Regex.matches(mod.sha256)) {
                errors += "Mod '${mod.id}' invalid sha256"
            }
            if (mod.nameKey !in snapshot.stringKeys) {
                errors += "Mod '${mod.id}' missing nameKey '${mod.nameKey}'"
            }
            if (mod.descriptionKey !in snapshot.stringKeys) {
                errors += "Mod '${mod.id}' missing descriptionKey '${mod.descriptionKey}'"
            }
            val colors = listOf(
                mod.theme.floorColor,
                mod.theme.wallColor,
                mod.theme.exitColor,
                mod.theme.playerColor,
                mod.theme.kryvavitsaColor,
                mod.theme.shadowColor,
            )
            for (color in colors) {
                if (!hexColorRegex.matches(color)) {
                    errors += "Mod '${mod.id}' invalid color '$color'"
                }
            }
            val assetRefs = listOfNotNull(
                mod.assets.player,
                mod.assets.kryvavitsa,
                mod.assets.shadow,
                mod.assets.exit,
                mod.assets.wall,
                mod.assets.legendPlayer,
                mod.assets.legendKryvavitsa,
                mod.assets.legendShadow,
                mod.assets.legendExit,
                mod.assets.legendWall,
            )
            for (assetId in assetRefs) {
                if (assetId !in assetIds) {
                    errors += "Mod '${mod.id}' references unknown asset '$assetId'"
                }
            }
            val helpKeys = listOf(
                mod.helpStringKeys.intro,
                mod.helpStringKeys.rules,
                mod.helpStringKeys.legendPlayer,
                mod.helpStringKeys.legendKryvavitsa,
                mod.helpStringKeys.legendShadow,
                mod.helpStringKeys.legendExit,
                mod.helpStringKeys.legendWall,
            )
            for (helpKey in helpKeys) {
                if (helpKey !in snapshot.stringKeys) {
                    errors += "Mod '${mod.id}' references unknown help string '$helpKey'"
                }
            }
        }
        return errors
    }
}
