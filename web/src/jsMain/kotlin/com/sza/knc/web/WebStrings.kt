package com.sza.knc.web

import com.sza.knc.content.ContentCatalog
import com.sza.knc.content.ContentStringFormatter
import com.sza.knc.content.ContentStrings
import org.w3c.dom.url.URL

/**
 * Web UI text resolver. Shared game strings and help copy come from [ContentStrings] across all
 * 13 locales; web-specific chrome strings ship in `en`, `ru`, and `uk` with English fallback.
 */
class WebStrings(val locale: String) {
    internal data class SiteNavigation(val label: String, val home: String, val privacy: String)

    private val table: Map<String, String> = TABLES[locale] ?: EN

    val isRightToLeft: Boolean get() = locale in RIGHT_TO_LEFT_LOCALES
    internal val siteNavigation: SiteNavigation = SITE_NAVIGATION[locale] ?: SITE_NAVIGATION.getValue("en")
    internal val sitePathPrefix: String = if (locale == "ru" || locale == "uk") "/$locale" else ""

    operator fun get(key: String): String = table[key] ?: EN[key] ?: key

    fun format(key: String, vararg args: Any): String = ContentStringFormatter.format(get(key), *args)

    fun content(key: String): String = ContentStrings.getOrKey(key, locale)

    fun contentFormat(key: String, vararg args: Any): String = ContentStrings.format(key, locale, *args)

    companion object {
        const val AUTHOR_NAME = "Serhii Zhyhunenko"
        const val AUTHOR_SITE = "https://sza.od.ua"
        private val RIGHT_TO_LEFT_LOCALES = setOf("ar", "ur")

        val LOCALE_DISPLAY_NAMES: Map<String, String> = mapOf(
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

        private val SITE_NAVIGATION = mapOf(
            "en" to SiteNavigation("Site links", "KnC Home", "Privacy Policy"),
            "ru" to SiteNavigation("Ссылки на сайт", "Сайт KnC", "Политика приватности"),
            "uk" to SiteNavigation("Посилання на сайт", "Сайт KnC", "Політика приватності"),
            "ar" to SiteNavigation("روابط الموقع", "الصفحة الرئيسية لـ KnC", "سياسة الخصوصية"),
            "bn" to SiteNavigation("সাইটের লিংক", "KnC-এর মূল পাতা", "গোপনীয়তা নীতি"),
            "de" to SiteNavigation("Website-Links", "KnC-Startseite", "Datenschutzerklärung"),
            "es" to SiteNavigation("Enlaces del sitio", "Inicio de KnC", "Política de privacidad"),
            "fr" to SiteNavigation("Liens du site", "Accueil KnC", "Politique de confidentialité"),
            "hi" to SiteNavigation("साइट के लिंक", "KnC का मुख्य पृष्ठ", "गोपनीयता नीति"),
            "it" to SiteNavigation("Link del sito", "Pagina iniziale di KnC", "Informativa sulla privacy"),
            "pt" to SiteNavigation("Links do site", "Página inicial do KnC", "Política de privacidade"),
            "ur" to SiteNavigation("سائٹ کے لنکس", "KnC کا مرکزی صفحہ", "رازداری کی پالیسی"),
            "zh" to SiteNavigation("网站链接", "KnC 首页", "隐私政策"),
        )

        fun supportedLocale(raw: String?): String =
            resolveSupportedLocale(raw) ?: ContentCatalog.DEFAULT_LOCALE

        internal fun urlWithLocale(href: String, locale: String): String {
            val url = URL(href)
            val otherParams = url.search.removePrefix("?").split('&').filter { pair ->
                val key = pair.substringBefore('=').lowercase()
                pair.isNotEmpty() && key != "lang" && key != "l"
            }
            url.search = (otherParams + "lang=${supportedLocale(locale)}").joinToString("&")
            return url.href
        }

        fun queryLocale(search: String?): String? {
            if (search.isNullOrBlank()) return null
            val trimmed = search.removePrefix("?")
            if (trimmed.isEmpty()) return null
            var fallbackL: String? = null
            for (pair in trimmed.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = pair.substring(0, eq).lowercase()
                val value = pair.substring(eq + 1)
                if (key == "lang") {
                    val resolved = resolveSupportedLocale(value)
                    if (resolved != null) return resolved
                } else if (key == "l" && fallbackL == null) {
                    fallbackL = resolveSupportedLocale(value)
                }
            }
            return fallbackL
        }

        private fun resolveSupportedLocale(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase().replace('_', '-')
            val primaryRaw = normalized.substringBefore('-')
            val primary = if (primaryRaw == "ua") "uk" else primaryRaw
            return ContentCatalog.LOCALES.firstOrNull { it.code == normalized || it.code == primary }?.code
        }

        val EN: Map<String, String> = mapOf(
            "help_overview" to "Overview",
            "help_restart_disabled" to "After reaching the Exit, continue to the next level.",
            "help_move_disabled" to "To move again, continue from the result above the board.",
            "help_about" to "Find the app version, other editions, and support.",
            "help_language" to "Change the interface language and keep playing the same run.",
            "help_level" to "Reach the Exit to move to the next level.",
            "help_turns" to "Every move or skipped turn counts as one turn.",
            "help_score" to "This is your running score.",
            "help_notice" to "Hide this notice and keep playing.",
            "help_status_label" to "Game status",
            "help_status" to "See available moves or what to do after a level ends.",
            "help_version_label" to "Version",
            "help_version" to "Use the app, rules, and content versions to identify the build when asking for help.",
            "help_author" to "Follow the link to open the author's website in a new tab.",
            "help_privacy" to "Read how KnC handles your data. The policy opens in a new tab.",
            "help_issues" to "Open the public issue tracker in a new tab to report a problem.",
            "help_archive_label" to "Archive",
            "help_archive" to "Check the filename and size before downloading or attaching the ZIP.",
            "help_included" to "Check which files are inside the archive before sharing.",
            "help_preview" to "Review this redacted preview and decide what to share.",
            "help_share" to "Choose where to share the ZIP, or save it from your browser.",
            "help_copy" to "Copy the redacted JSON to your clipboard.",
            "help_email" to "Open a draft for support and attach the downloaded ZIP.",
            "board_label" to "Board",
            "board_square" to "Square (growing)",
            "board_round" to "Round (fixed)",
            "board_square_short" to "Square board",
            "board_round_short" to "Round board",
            "mode_label" to "Mode",
            "language_label" to "Language",
            "action_continue" to "Continue",
            "action_cancel" to "Cancel",
            "action_close" to "Close",
            "action_confirm" to "Confirm",
            "action_about" to "About",
            "confirm_new_game_title" to "Start a new game?",
            "confirm_new_game_message" to "The current run ends, and a new run starts at level 1.",
            "confirm_board_title" to "Change board type?",
            "confirm_board_message" to "Changing the board type starts a new run at level 1 and clears the active board.",
            "status_play_hint" to "Arrows, WASD, tap or swipe on the board to move. Space skips a turn. F1 opens help.",
            "status_won_hint" to "Press Enter or Continue for the next level.",
            "status_lost_hint" to "Press Enter or Continue to try this level again, or N for a new game.",
            "status_storage_reset" to "The saved game could not be read. Kept as %1\$s, and a new game started.",
            "status_storage_backup_failed" to "The saved game could not be backed up. New progress will not overwrite the unreadable save.",
            "dismiss_notice" to "Dismiss",
            "update_ready_notice" to "Update ready - Reload",
            "action_reload" to "Reload",
            "help_update_notice" to "Reload the page to apply the downloaded update, or dismiss to keep playing and update next time.",
            "status_offline_link" to "You are offline. This link needs an internet connection.",
            "help_keys_title" to "Controls",
            "help_keys_move" to "Arrows, WASD, numpad 8/4/6/2, tap/click, swipe, or the pad buttons - move one cell.",
            "help_keys_skip" to "Space, numpad 5, or Skip - pass a turn.",
            "help_keys_continue" to "Enter or Continue - advance after a win or retry after capture.",
            "help_keys_restart" to "R - restart the current level.",
            "help_keys_new_game" to "N - start a new game.",
            "help_keys_modes" to "1, 2, 3 - switch visual mode without resetting the board.",
            "help_keys_help" to "F1 or ? - open this help.",
            "about_title" to "About",
            "about_description" to "Turn-based survival puzzle game based on the 1999 DOS original.",
            "about_version" to "Version %1\$s (rules %2\$d, content %3\$d, %4\$s)",
            "about_author_label" to "Author",
            "about_companions_label" to "Other versions",
            "about_companions_text" to "Kryvavitsa and the Monster is also made for Android phones, tablets and TV, for Wear OS watches and for Windows.",
            "about_support_label" to "Privacy and support",
            "about_privacy_summary" to "Offline only. Zero telemetry, zero analytics, zero ads. Your game state stays locally in this browser.",
            "about_support_contact" to "Support: %1\$s",
            "about_support_response" to "Response: Best-effort, usually within a few days.",
            "about_support_retention" to "Diagnostic bundles sent to support are kept up to 90 days and deleted on request.",
            "about_issues_link" to "Report a bug (GitHub Issues)",
            "action_export_diagnostics" to "Export diagnostics",
            "diag_title" to "Diagnostic bundle",
            "diag_privacy_notice" to "Nothing is sent automatically. Paths and secrets are redacted below before you download or share.",
            "diag_file_info" to "Archive: %1\$s (%2\$d bytes)",
            "diag_entries_label" to "Included entries:",
            "diag_preview_label" to "Redacted preview:",
            "diag_share_btn" to "Download / Share ZIP",
            "diag_copy_btn" to "Copy JSON",
            "diag_mailto_btn" to "Open email composer",
            "diag_copied_status" to "Copied redacted JSON diagnostic envelope to clipboard.",
            "diag_no_clipboard_status" to "Clipboard API is unavailable in this browser.",
            "diag_shared_status" to "Handed %1\$s to the browser share sheet.",
            "diag_downloaded_ceiling_status" to "Downloaded %1\$s. Archive exceeds email attachment limit; attach or save locally.",
            "diag_downloaded_mail_status" to "Downloaded %1\$s. Attach it manually when sending mail to %2\$s.",
        )

        val RU: Map<String, String> = mapOf(
            "help_overview" to "Обзор",
            "help_restart_disabled" to "После выхода продолжите игру на следующем уровне.",
            "help_move_disabled" to "Чтобы снова ходить, выберите «Продолжить» над полем.",
            "help_about" to "Здесь собраны версия игры, другие издания и сведения о поддержке.",
            "help_language" to "Смените язык интерфейса и продолжайте текущую партию.",
            "help_level" to "Доберитесь до Выхода, чтобы перейти на следующий уровень.",
            "help_turns" to "Каждый ход или пропуск хода увеличивает счётчик на один.",
            "help_score" to "Здесь показан текущий счёт.",
            "help_notice" to "Закройте уведомление и продолжайте игру.",
            "help_status_label" to "Состояние игры",
            "help_status" to "Здесь указано, как ходить или что делать после завершения уровня.",
            "help_version_label" to "Версия",
            "help_version" to "При обращении в поддержку укажите версии игры, правил и контента.",
            "help_author" to "Ссылка открывает сайт автора в новой вкладке.",
            "help_privacy" to "Узнайте, как KnC обрабатывает ваши данные. Политика открывается в новой вкладке.",
            "help_issues" to "Чтобы сообщить об ошибке, откройте публичный список задач в новой вкладке.",
            "help_archive_label" to "Архив",
            "help_archive" to "Перед загрузкой или отправкой ZIP проверьте имя и размер файла.",
            "help_included" to "Перед отправкой проверьте, какие файлы входят в архив.",
            "help_preview" to "Просмотрите обезличенные данные и решите, чем поделиться.",
            "help_share" to "Выберите, куда отправить ZIP, или сохраните его из браузера.",
            "help_copy" to "Скопируйте обезличенные данные JSON в буфер обмена.",
            "help_email" to "Откройте черновик письма в поддержку и прикрепите скачанный ZIP.",
            "board_label" to "Поле",
            "board_square" to "Квадрат (растущее)",
            "board_round" to "Круглое (фикс.)",
            "board_square_short" to "Квадратное поле",
            "board_round_short" to "Круглое поле",
            "mode_label" to "Вид",
            "language_label" to "Язык",
            "action_continue" to "Продолжить",
            "action_cancel" to "Отмена",
            "action_close" to "Закрыть",
            "action_confirm" to "Подтвердить",
            "action_about" to "О программе",
            "confirm_new_game_title" to "Начать новую игру?",
            "confirm_new_game_message" to "Текущая партия закончится, а новая начнётся с уровня 1.",
            "confirm_board_title" to "Сменить тип поля?",
            "confirm_board_message" to "Смена типа поля начнёт новую игру с уровня 1 и сбросит текущее поле.",
            "status_play_hint" to "Ходите стрелками, WASD, нажатием или смахиванием по полю. Пробел пропускает ход. F1 - справка.",
            "status_won_hint" to "Нажмите Enter или «Продолжить» для следующего уровня.",
            "status_lost_hint" to "Нажмите Enter или «Продолжить», чтобы пройти уровень заново, или N для новой игры.",
            "status_storage_reset" to "Сохранённую игру не удалось прочитать. Копия оставлена в %1\$s, начата новая игра.",
            "status_storage_backup_failed" to "Не удалось сохранить копию старой игры. Новый прогресс не перезапишет повреждённую запись.",
            "dismiss_notice" to "Скрыть",
            "update_ready_notice" to "Доступно обновление - Перезагрузить",
            "action_reload" to "Перезагрузить",
            "help_update_notice" to "Перезагрузите страницу, чтобы применить загруженное обновление, или скройте уведомление - оно применится при следующем открытии.",
            "status_offline_link" to "Нет подключения к сети. Эта ссылка работает только онлайн.",
            "help_keys_title" to "Управление",
            "help_keys_move" to "Стрелки, WASD, 8/4/6/2 на цифровой клавиатуре, нажатие, смахивание или кнопки ниже - ход на одну клетку.",
            "help_keys_skip" to "Пробел, 5 на цифровой клавиатуре или «Пропустить» - следующий ход.",
            "help_keys_continue" to "Enter или «Продолжить» - перейти дальше после победы или поимки.",
            "help_keys_restart" to "R - пройти уровень заново.",
            "help_keys_new_game" to "N - новая игра.",
            "help_keys_modes" to "1, 2, 3 - сменить оформление без сброса поля.",
            "help_keys_help" to "F1 или ? - открыть эту справку.",
            "about_title" to "О программе",
            "about_description" to "Пошаговая логическая игра на выживание по мотивам оригинала для DOS 1999 года.",
            "about_version" to "Версия %1\$s (правила %2\$d, контент %3\$d, %4\$s)",
            "about_author_label" to "Автор",
            "about_companions_label" to "Другие версии",
            "about_companions_text" to "«Крывавица и Чудовище» есть также для телефонов, планшетов и телевизоров Android, для часов Wear OS и для Windows.",
            "about_support_label" to "Конфиденциальность и поддержка",
            "about_privacy_summary" to "Работает офлайн. Без телеметрии, аналитики и рекламы. Прогресс хранится только в этом браузере.",
            "about_support_contact" to "Поддержка: %1\$s",
            "about_support_response" to "Ответ: по мере возможности, обычно в течение нескольких дней.",
            "about_support_retention" to "Диагностические архивы хранятся в поддержке не более 90 дней и удаляются по запросу.",
            "about_issues_link" to "Сообщить об ошибке (GitHub Issues)",
            "action_export_diagnostics" to "Экспорт диагностики",
            "diag_title" to "Диагностический архив",
            "diag_privacy_notice" to "Данные не отправляются автоматически. Личные пути и секреты скрыты ниже до скачивания или передачи.",
            "diag_file_info" to "Архив: %1\$s (%2\$d байт)",
            "diag_entries_label" to "Содержимое архива:",
            "diag_preview_label" to "Предпросмотр после очистки:",
            "diag_share_btn" to "Скачать / Поделиться ZIP",
            "diag_copy_btn" to "Копировать JSON",
            "diag_mailto_btn" to "Открыть почтовый клиент",
            "diag_copied_status" to "Обезличенный JSON-отчёт скопирован в буфер обмена.",
            "diag_no_clipboard_status" to "API буфера обмена недоступен в этом браузере.",
            "diag_shared_status" to "Файл %1\$s передан в системное меню «Поделиться».",
            "diag_downloaded_ceiling_status" to "Файл %1\$s скачан. Архив превышает лимит вложения; сохраните или приложите его вручную.",
            "diag_downloaded_mail_status" to "Файл %1\$s скачан. Приложите его вручную к письму на %2\$s.",
        )

        val UK: Map<String, String> = mapOf(
            "help_overview" to "Огляд",
            "help_restart_disabled" to "Після виходу перейдіть до наступного рівня.",
            "help_move_disabled" to "Щоб знову ходити, виберіть «Продовжити» над полем.",
            "help_about" to "Тут зібрано версію гри, інші видання та відомості про підтримку.",
            "help_language" to "Змініть мову інтерфейсу й продовжуйте поточну партію.",
            "help_level" to "Дістаньтеся Виходу, щоб перейти на наступний рівень.",
            "help_turns" to "Кожен хід або пропуск ходу збільшує лічильник на один.",
            "help_score" to "Тут показано поточний рахунок.",
            "help_notice" to "Закрийте сповіщення й продовжуйте гру.",
            "help_status_label" to "Стан гри",
            "help_status" to "Тут указано, як ходити або що робити після завершення рівня.",
            "help_version_label" to "Версія",
            "help_version" to "Звертаючись до підтримки, вкажіть версії гри, правил і вмісту.",
            "help_author" to "Посилання відкриває сайт автора в новій вкладці.",
            "help_privacy" to "Дізнайтеся, як KnC обробляє ваші дані. Політика відкривається в новій вкладці.",
            "help_issues" to "Щоб повідомити про помилку, відкрийте публічний список завдань у новій вкладці.",
            "help_archive_label" to "Архів",
            "help_archive" to "Перед завантаженням або надсиланням ZIP перевірте назву й розмір файлу.",
            "help_included" to "Перед надсиланням перевірте, які файли входять до архіву.",
            "help_preview" to "Перегляньте знеособлені дані й вирішіть, чим поділитися.",
            "help_share" to "Виберіть, куди надіслати ZIP, або збережіть його з браузера.",
            "help_copy" to "Скопіюйте знеособлені дані JSON до буфера обміну.",
            "help_email" to "Відкрийте чернетку листа до підтримки й прикріпіть завантажений ZIP.",
            "board_label" to "Поле",
            "board_square" to "Квадрат (зростає)",
            "board_round" to "Кругле (фікс.)",
            "board_square_short" to "Квадратне поле",
            "board_round_short" to "Кругле поле",
            "mode_label" to "Вигляд",
            "language_label" to "Мова",
            "action_continue" to "Продовжити",
            "action_cancel" to "Скасувати",
            "action_close" to "Закрити",
            "action_confirm" to "Підтвердити",
            "action_about" to "Про програму",
            "confirm_new_game_title" to "Почати нову гру?",
            "confirm_new_game_message" to "Поточна гра закінчиться, а нова почнеться з рівня 1.",
            "confirm_board_title" to "Змінити тип поля?",
            "confirm_board_message" to "Зміна типу поля почне нову гру з рівня 1 і скине поточне поле.",
            "status_play_hint" to "Ходіть стрілками, WASD, натисканням або свайпом по полю. Пробіл пропускає хід. F1 - довідка.",
            "status_won_hint" to "Натисніть Enter або «Продовжити» для наступного рівня.",
            "status_lost_hint" to "Натисніть Enter або «Продовжити», щоб пройти рівень знову, або N для нової гри.",
            "status_storage_reset" to "Збережену гру не вдалося прочитати. Копію залишено в %1\$s, розпочато нову гру.",
            "status_storage_backup_failed" to "Не вдалося зберегти копію старої гри. Новий поступ не перезапише пошкоджений запис.",
            "dismiss_notice" to "Сховати",
            "update_ready_notice" to "Доступне оновлення - Перезавантажити",
            "action_reload" to "Перезавантажити",
            "help_update_notice" to "Перезавантажте сторінку, щоб застосувати завантажене оновлення, або сховайте сповіщення - воно застосується під час наступного відкриття.",
            "status_offline_link" to "Немає підключення до мережі. Це посилання працює лише онлайн.",
            "help_keys_title" to "Керування",
            "help_keys_move" to "Стрілки, WASD, 8/4/6/2 на цифровій клавіатурі, натискання, свайп або кнопки нижче - хід на одну клітинку.",
            "help_keys_skip" to "Пробіл, 5 на цифровій клавіатурі або «Пропустити» - наступний хід.",
            "help_keys_continue" to "Enter або «Продовжити» - перейти далі після перемоги або упіймання.",
            "help_keys_restart" to "R - пройти рівень знову.",
            "help_keys_new_game" to "N - нова гра.",
            "help_keys_modes" to "1, 2, 3 - змінити оформлення без скидання поля.",
            "help_keys_help" to "F1 або ? - відкрити цю довідку.",
            "about_title" to "Про програму",
            "about_description" to "Покрокова логічна гра на виживання за мотивами оригіналу для DOS 1999 року.",
            "about_version" to "Версія %1\$s (правила %2\$d, контент %3\$d, %4\$s)",
            "about_author_label" to "Автор",
            "about_companions_label" to "Інші версії",
            "about_companions_text" to "«Кривавиця і Чудовисько» є також для телефонів, планшетів і телевізорів Android, для годинників Wear OS і для Windows.",
            "about_support_label" to "Приватність і підтримка",
            "about_privacy_summary" to "Працює офлайн. Без телеметрії, аналітики та реклами. Поступ зберігається лише в цьому браузері.",
            "about_support_contact" to "Підтримка: %1\$s",
            "about_support_response" to "Відповідь: за можливості, зазвичай протягом кількох днів.",
            "about_support_retention" to "Діагностичні архіви зберігаються у підтримці не довше 90 днів і видаляються за запитом.",
            "about_issues_link" to "Повідомити про помилку (GitHub Issues)",
            "action_export_diagnostics" to "Експорт діагностики",
            "diag_title" to "Діагностичний архів",
            "diag_privacy_notice" to "Дані не надсилаються автоматично. Особисті шляхи та секрети приховано нижче перед завантаженням або передачею.",
            "diag_file_info" to "Архів: %1\$s (%2\$d байт)",
            "diag_entries_label" to "Вміст архіву:",
            "diag_preview_label" to "Попередній перегляд після очищення:",
            "diag_share_btn" to "Завантажити / Поділитися ZIP",
            "diag_copy_btn" to "Копіювати JSON",
            "diag_mailto_btn" to "Відкрити поштовий клієнт",
            "diag_copied_status" to "Знеособлений JSON-звіт скопійовано до буфера обміну.",
            "diag_no_clipboard_status" to "API буфера обміну недоступний у цьому браузері.",
            "diag_shared_status" to "Файл %1\$s передано до системного меню «Поділитися».",
            "diag_downloaded_ceiling_status" to "Файл %1\$s завантажено. Архів перевищує обмеження вкладення; збережіть або додайте його вручну.",
            "diag_downloaded_mail_status" to "Файл %1\$s завантажено. Додайте його вручну до листа на %2\$s.",
        )

        val TABLES: Map<String, Map<String, String>> = mapOf("en" to EN, "ru" to RU, "uk" to UK)
    }
}
