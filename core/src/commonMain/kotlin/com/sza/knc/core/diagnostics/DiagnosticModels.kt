package com.sza.knc.core.diagnostics

data class DiagnosticEnvironment(
    val appId: String,
    val appVersion: String,
    val build: String,
    val edition: String,
    val rulesVersion: Int,
    val contentVersion: Int,
    val contentManifestHash: String,
    val os: String,
    val arch: String,
    val dpiScale: Double,
    val locale: String,
    val generatedUtc: String,
)

data class DiagnosticVolumeMetrics(
    val savedGamesCount: Int,
    val activeLevel: Int,
    val activeGameType: String,
    val activeMode: String,
    val logEntriesCount: Int,
    val unreadableBackupsCount: Int,
)

data class DiagnosticEntrySummary(
    val name: String,
    val byteSize: Int,
    val truncated: Boolean = false,
    val omitted: Boolean = false,
    val note: String? = null,
)

class DiagnosticBundle(
    val fileName: String,
    val zipBytes: ByteArray,
    val envelopeJson: String,
    val environmentTxt: String,
    val entries: List<DiagnosticEntrySummary>,
    val previewText: String,
    val totalBytes: Int,
    val exceedsMailCeiling: Boolean,
    val mailCeilingBytes: Int,
)

internal fun renderEnvironmentTxt(
    env: DiagnosticEnvironment,
    metrics: DiagnosticVolumeMetrics,
): String = buildString {
    appendLine("schema_version=1")
    appendLine("generated_utc=${sanitizeSingleLine(env.generatedUtc)}")
    appendLine("app_id=${sanitizeSingleLine(env.appId)}")
    appendLine("app_version=${sanitizeSingleLine(env.appVersion)}")
    appendLine("app_build=${sanitizeSingleLine(env.build)}")
    appendLine("app_edition=${sanitizeSingleLine(env.edition)}")
    appendLine("rules_version=${env.rulesVersion}")
    appendLine("content_version=${env.contentVersion}")
    appendLine("content_manifest_hash=${sanitizeSingleLine(env.contentManifestHash)}")
    appendLine("os=${sanitizeSingleLine(env.os)}")
    appendLine("os_arch=${sanitizeSingleLine(env.arch)}")
    appendLine("dpi_scale=${env.dpiScale}")
    appendLine("ui_language=${sanitizeSingleLine(env.locale)}")
    appendLine("saved_games_count=${metrics.savedGamesCount}")
    appendLine("active_level=${metrics.activeLevel}")
    appendLine("active_game_type=${sanitizeSingleLine(metrics.activeGameType)}")
    appendLine("active_mode=${sanitizeSingleLine(metrics.activeMode)}")
    appendLine("log_entries_count=${metrics.logEntriesCount}")
    appendLine("unreadable_backups_count=${metrics.unreadableBackupsCount}")
}

internal fun renderEnvelopeJson(
    env: DiagnosticEnvironment,
    metrics: DiagnosticVolumeMetrics,
): String = buildString {
    appendLine("{")
    appendLine("  \"schemaVersion\": 1,")
    appendLine("  \"timestamp\": \"${escapeJson(env.generatedUtc)}\",")
    appendLine("  \"app\": {")
    appendLine("    \"id\": \"${escapeJson(env.appId)}\",")
    appendLine("    \"version\": \"${escapeJson(env.appVersion)}\",")
    appendLine("    \"build\": \"${escapeJson(env.build)}\",")
    appendLine("    \"edition\": \"${escapeJson(env.edition)}\",")
    appendLine("    \"rulesVersion\": ${env.rulesVersion},")
    appendLine("    \"contentVersion\": ${env.contentVersion},")
    appendLine("    \"contentManifestHash\": \"${escapeJson(env.contentManifestHash)}\"")
    appendLine("  },")
    appendLine("  \"environment\": {")
    appendLine("    \"os\": \"${escapeJson(env.os)}\",")
    appendLine("    \"arch\": \"${escapeJson(env.arch)}\",")
    appendLine("    \"dpiScale\": ${env.dpiScale},")
    appendLine("    \"locale\": \"${escapeJson(env.locale)}\"")
    appendLine("  },")
    appendLine("  \"volumeMetrics\": {")
    appendLine("    \"savedGamesCount\": ${metrics.savedGamesCount},")
    appendLine("    \"activeLevel\": ${metrics.activeLevel},")
    appendLine("    \"activeGameType\": \"${escapeJson(metrics.activeGameType)}\",")
    appendLine("    \"activeMode\": \"${escapeJson(metrics.activeMode)}\",")
    appendLine("    \"logEntriesCount\": ${metrics.logEntriesCount},")
    appendLine("    \"unreadableBackupsCount\": ${metrics.unreadableBackupsCount}")
    appendLine("  }")
    append("}")
}

private fun sanitizeSingleLine(raw: String): String =
    raw.replace('\r', ' ').replace('\n', ' ').trim()

private fun escapeJson(raw: String): String {
    val sb = StringBuilder(raw.length + 8)
    for (ch in raw) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) {
                val hex = ch.code.toString(16).padStart(4, '0')
                sb.append("\\u").append(hex)
            } else {
                sb.append(ch)
            }
        }
    }
    return sb.toString()
}
