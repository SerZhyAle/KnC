# Google Play listing source

Single source for the `com.sza.knc` Play Store listing across `en-US`, `ru-RU`, and `uk` (`GOOGLE-PLAY` 0.8 rule 26; Ukrainian uses code `uk`, not `uk-UA`).

Machine-readable locale sources: `publishing/play/listing/en-US/listing.json`, `publishing/play/listing/ru-RU/listing.json`, `publishing/play/listing/uk/listing.json`.

## Core listing metadata

- **Approved public name:** `KnC: Kryvavitsa and the Monster` (with `playTitle30CharFallback` recorded in each locale JSON if Play Console enforces a 30-character title cap at create-app time).
- **Package ID (`applicationId`):** `com.sza.knc` (shared by Android phone/tablet/TV and Wear OS; debug builds remain `com.sza.knc.android.dev` and `com.sza.knc.wear.dev`).
- **Signing policy:** Play App Signing (Google-generated app-signing key) + separate upload key (certificate attached at initial setup per `GOOGLE-PLAY` rule 3).
- **Support email:** `SZA@ukr.net`
- **Issue tracker:** `https://github.com/SerZhyAle/knc/issues`
- **Privacy policy URL:** `https://knc.sza.od.ua/privacy/`
- **Website URL:** `https://knc.sza.od.ua`

## Required visual assets at release

- [512x512 app icon](../../assets/identity/play-icon-512.png) and [1024x500 feature graphic](../../assets/identity/play-feature-graphic.png), generated from the same KnC mark.
- Phone, 7-inch tablet, and 10-inch tablet screenshots.
- Android TV banner (`tv_banner_knc`) and TV screenshots.
- Wear OS screenshots in every listing language (`en-US`, `ru-RU`, `uk`), captured at both 192 dp and 227 dp round watch shapes (`GOOGLE-PLAY` rules 12 and 24).
- Confirm the mandatory Play Console AI asset declaration with the owner at submission time (`store-publish` guardrail).
