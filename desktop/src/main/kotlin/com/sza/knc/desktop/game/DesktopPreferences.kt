package com.sza.knc.desktop.game

import com.sza.knc.content.ContentCatalog

/** Theme selector modes (APP-STYLE section 2, APP-SETTINGS rule 6). */
enum class DesktopThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    companion object {
        fun fromStorageName(raw: String?): DesktopThemeMode {
            val normalized = raw?.trim()?.uppercase() ?: return SYSTEM
            return entries.firstOrNull { it.name == normalized } ?: SYSTEM
        }
    }
}

/** Stable navigation destinations of the Settings window (SETTINGS-NAVIGATION section 2-4). */
enum class DesktopSettingsPage(val id: String) {
    GENERAL("general"),
    GAMEPLAY("gameplay"),
    ABOUT("about"),
    ;

    companion object {
        fun fromStorageId(raw: String?): DesktopSettingsPage {
            val normalized = raw?.trim()?.lowercase() ?: return GENERAL
            return entries.firstOrNull { it.id == normalized } ?: GENERAL
        }
    }
}

/** Interface language choice rendered by endonym without flags (ICON-EXTERNAL rule 6). */
data class DesktopLanguageOption(
    val code: String?,
    val endonym: String,
)

object DesktopLanguageCatalog {
    private val ENDONYMS: Map<String, String> = linkedMapOf(
        "en" to "English",
        "ru" to "Русский",
        "uk" to "Українська",
        "ar" to "العربية",
        "bn" to "বাংলা",
        "de" to "Deutsch",
        "es" to "Español",
        "fr" to "Français",
        "hi" to "हिन्दी",
        "it" to "Italiano",
        "pt" to "Português",
        "ur" to "اردو",
        "zh" to "中文",
    )

    /** Every shipped locale in canonical order, each labelled by its own script endonym. */
    val supportedOptions: List<DesktopLanguageOption> = ContentCatalog.LOCALES.map { locale ->
        DesktopLanguageOption(
            code = locale.code,
            endonym = ENDONYMS[locale.code] ?: locale.code,
        )
    }

    fun normalizeCode(raw: String?): String? {
        val code = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return ContentCatalog.LOCALES.firstOrNull { it.code == code }?.code
    }

    fun endonymFor(code: String?): String? = normalizeCode(code)?.let { ENDONYMS[it] ?: it }
}
