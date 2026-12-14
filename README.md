# KnC

English | [Русский](README_ru.md) | [Українська](README_uk.md)

KnC: Kryvavitsa and the Monster is a turn-based survival puzzle game. The player controls the Monster, reaches the Exit, and survives Kryvavitsa plus shuffled Shadows.

The game began as a DOS game dated 13 February 1999. This repository holds its shared game core, its content and the apps built on them: KNC_A for Android phones, tablets and TV, KNC_A_WEAR for Wear OS, a Windows desktop app and a web app. Every app plays the same rules and the same content, and each is released on its own schedule.

The [game history and original archive](content/knc26/HISTORY.md) preserve material from [KnC_26](https://github.com/SerZhyAle/knc_26).

Official site: [https://knc.sza.od.ua](https://knc.sza.od.ua) (browser edition at [/play/](https://knc.sza.od.ua/play/), [player guide](https://knc.sza.od.ua/guide/), [Windows SmartScreen guide](https://knc.sza.od.ua/install-trust/), [privacy policy](https://knc.sza.od.ua/privacy/), and [support](https://knc.sza.od.ua/support/)).

![KnC: Kryvavitsa and the Monster gameplay demo](site/assets/demo.gif)

Choose **Original 1999** for the cyan DOS board and pixel-art pieces, or **Windows 2003** for the white board and five classic Shadow portraits. You can switch during a run on any edition. The game remembers the selection and shows the matching pieces in Help.

Every edition has short sounds for steps, pushes, blocked moves, wins and captures. In Kryvavitsa mode you also hear the enemies stomp. Android and Wear OS add haptics when you push a wall, crush a Shadow, win or get captured. On Android, tap the game mode button and choose **Sound and haptics**. On Wear OS, use **Sound** and **Haptics** in the game menu. On Windows, use **Game > Sound**, and in the browser, the **Sound** checkbox above the board. Sound starts on everywhere except the watch, where it starts off and haptics start on. The game remembers your choice. A phone or watch in silent or vibrate mode plays no game sounds.

Open **Help** to learn the rules or get help with the screen in front of you. On Android, use **?** or press **F1** in the game, About, the visual mode and board type pickers, or the diagnostic bundle dialog. On Wear OS, open **Rules** at the end of the game menu, either picker or About. On Windows, press **F1** or use **?** in the game, Settings or the diagnostic bundle dialog. The game menu also offers **Help > How to play**. In the browser, press **F1** or use **?** in the game, About or the diagnostic bundle dialog. On Android, Windows and the web, choose a numbered marker to see what the control does. Game help explains the objective and shows the pieces for the active skin.

On Android, open the game directly from the phone, tablet or TV launcher, or add the optional home-screen widget on supported phone launchers to jump back into your active run.

On Wear OS, open the game directly from the watch app list or add the optional Kryvavitsa tile from the system tile picker to resume your active run. Swipe on the board to move, tap **Skip turn** on the right to pass, or press and hold the board to open the menu. Tap **Back** on the left or swipe right from the left edge to leave the game.

## Repository Layout

- `core/` - shared Kotlin Multiplatform game core (`commonMain`, `jvm`, `android`, `js`)
- `content/` - shared canonical game content and build version metadata
- `android/` - Android client module (`KNC_A` - phone, tablet, TV)
- `wear/` - Wear OS standalone client module (`KNC_A_WEAR`)
- `desktop/` - Windows desktop JVM client module
- `web/` - Kotlin/JS browser client module
- `scripts/` - build, version-stamping, and quality-gate scripts
- `a.ps1` - single contributor launcher

## Building & Checking

Prerequisites: JDK 17 or 21, Android SDK (API 36) with `ANDROID_HOME` or `%LOCALAPPDATA%\Android\Sdk` present.

- `.\a.ps1 help` - list all launcher commands
- `.\a.ps1 check` - run the fast source checks for versioning, layout, ignore rules, content, and static site integrity
- `.\a.ps1 compile` - compile all modules and Kotlin Multiplatform targets
- `.\a.ps1 test` - run the release-tier core and content parity suites and the four client unit suites
- `.\a.ps1 dist-all` - package distributables for all four client channels and record each build in the local release ledger
- `.\a.ps1 stamp` - print clock-derived versions and release tags for the current or pinned instant
- `.\a.ps1 coverage` - check that no package or flavor shrinks reach against its last shipped release
- `.\a.ps1 release-dry-run -Edition android|wear|desktop|web` - walk an edition's release without tagging, pushing or uploading; see the [release runbook](docs/release-runbook.md)
- `pwsh -NoProfile -File tools/site/render-site.ps1` - render the localized static site under `site/` from `tools/site/site-data.json` and `CHANGELOG.md` (add `-Check` for byte-exact verification)
- `pwsh -NoProfile -File scripts/quality/check-site.ps1` - validate the rendered `site/` pages, SEO/hreflang/JSON-LD, `INSTALL-TRUST`, `SITE-FAMILY-MAP`, and Pages workflow
- `pwsh -NoProfile -STA -File scripts/builders/build-identity.ps1` - regenerate launcher and browser icons and the Play icon on Windows. Add `-Check` to check the output without writing files.

See the [verification and test lab guide](docs/verification-lab.md) for change closure,
reference parity, and candidate verification.

See the [documentation index](docs/README.md) for localization and release notes.
