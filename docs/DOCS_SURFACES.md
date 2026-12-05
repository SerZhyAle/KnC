# Documentation and localization surfaces

Update every applicable surface and its English, Russian and Ukrainian text in the same change. Use English as the source for product copy and write what the player can do in the present tense.

| Surface | Authoritative source and renders | Locales | Coverage |
| --- | --- | --- | --- |
| Shared game UI and rules | `content/strings/strings.json` renders Kotlin strings and Android resources for the clients. | `en`, `ru`, `uk`, `ar`, `bn`, `de`, `es`, `fr`, `hi`, `it`, `pt`, `ur`, `zh` | Edit the table with the string tool. |
| Native shell labels | Invoking Android and Wear modules own their edition-specific `res/values*/strings.xml` resources. The Help label is shared content. | `en`, `ru`, `uk` for shell labels. Help uses all 13 shared locales. | Update affected edition labels with their same-change locale siblings. |
| Built-in help | Android, Windows and the browser explain controls with numbered markers on the current screen. Android also has a native rules screen. Wear OS opens its own Rules screen. The build compiles the [help map](../assets/help/help-map.json) into the shared help resolver. | Shared names, gameplay and rules use the 13-locale catalog. Edition-specific topics use the language of their client shell. | Update the matching help target, text, labels and any mapped capture together. |
| Product overview | [English README](../README.md) is the source. [Russian](../README_ru.md) and [Ukrainian](../README_uk.md) carry the same product facts. | `en`, `ru`, `uk` | Edit the three variants together and retain their relative language links. |
| Change and release notes | [CHANGELOG](../CHANGELOG.md) is the sole source of user-facing change notes. Release notes render from its edition release section, `## [<edition tag>] - <YY-MM-DD HH:mm>`, written by `scripts/release/cut-changelog.ps1`. | `en` | One user-facing bullet under `[Unreleased]`. End a bullet that applies to some editions only with `<!-- editions: android, wear, desktop, web -->`, listing those editions. Build versions and release tags come from the clock stamp. |
| Documentation inventory | Local registry and [corpus declaration](document-corpus.json) feed the [documentation map](DOCS_MAP.md). Shared contract pointers follow the catalog's adoption inventory. | `en` | Validate the registry and regenerate the map after a record changes. |
| Product site and hosted support | `site/` rendered from `tools/site/site-data.json`, `CHANGELOG.md`, `publishing/identities.json`, `publishing/privacy/posture-inventory.json`, and [privacy policy](privacy.html) / [diagnostic intake guide](support/diagnostic-intake.md) via `tools/site/render-site.ps1`, checked by `scripts/quality/check-site.ps1`, and published by `.github/workflows/pages.yml`. `site/routes.json` lists all routes. | `en`, `ru`, `uk` | Local site tree, Pages workflow, social cards, and fast gate ready; live publication waits for the authorized Pages/DNS release. |
| Store listings | [Play Data safety](play/PLAY_DATA_SAFETY.md), [Play listing](play/PLAY_LISTING.md), `publishing/play/`, and `publishing/msix/listing/` (`Build-StoreListingCsv.ps1`) hold single-source store inputs. | `en`, `ru`, `uk` | Local form and listing sources prepared; active store submissions wait for the authorized release flow. |
| Portfolio hub | The hub's `SITE-FAMILY-MAP` card uses `publishing/promotion/positioning.json` and the live landing URL `https://knc.sza.od.ua/`. | `en`, `ru`, `uk` | File the hub handoff ticket only once `https://knc.sza.od.ua/` returns HTTP 200 after authorized Pages deployment. |

## Update a shared string

Supply a UTF-8 JSON object with one value per locale listed in `content/strings/strings.json`. Keep the same positional placeholders in every translation. Place the input under `temp/` and run the editor from the repository root.

```powershell
pwsh -NoProfile -File scripts/utils/set-content-string.ps1 -Key game_title -TranslationsFile temp/translations.json
```

The editor validates the candidate before saving the table and refreshing the manifest hash. Android and Wear resolve their generated variants from device resources. The shared catalog uses English for an unsupported locale. The per-locale Open Graph map is declared with the locale list for site consumers.

## Check the document inventory

On a canon-enabled workstation, run the corpus check with Python and the SZA harness available. Add `-Render` after a registry edit to regenerate the map, then use the regular check to verify freshness.

```powershell
pwsh -NoProfile -File scripts/quality/check-document-corpus.ps1
```
