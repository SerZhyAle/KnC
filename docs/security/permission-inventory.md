# Permission inventory

Reconciled: 2026-12-04. Source of truth: `publishing/privacy/posture-inventory.json`.

KnC declares **zero dangerous or runtime permissions** on Android, Wear OS, or web, and declares only `runFullTrust` on Windows MSIX for the packaged JVM desktop runtime.

## Declared permissions and capabilities

| Edition | Manifest / source | Declared entry | Consumer | User-facing justification | Request timing |
| --- | --- | --- | --- | --- | --- |
| Android (`com.sza.knc`) | `android/src/main/AndroidManifest.xml` | None (`uses-permission`: empty) | - | - | - |
| Wear OS (`com.sza.knc`) | `wear/src/main/AndroidManifest.xml` | None (`uses-permission`: empty; service guard `BIND_TILE_PROVIDER` protects `KnCGameTileService`) | `KnCGameTileService` | Restricts watch tile binding to the Wear OS system tile host. | System service attribute |
| Windows MSIX (`SZA.KnC`) | `publishing/msix/AppxManifest.xml` | `rescap:Capability Name="runFullTrust"` | `KnC.exe` (self-contained OpenJDK 21 + Compose Desktop runtime) | Runs the self-contained Windows desktop application and saves your game progress in your local app-data folder. | Install / Store manifest (`msix-store-manifest-and-listing`) |
| Web (`https://knc.sza.od.ua/play/`) | `web/src/jsMain/resources/manifest.webmanifest` | None | - | - | - |

## Platform storage and local capabilities (SECURITY_AND_PRIVACY s7.8)

| Edition | Local capability | Consumer | User-facing justification |
| --- | --- | --- | --- |
| Android | `app-private-datastore` (`allowBackup=false`) | `DataStoreGameStateRepository` | Stores your current board, level, score and visual mode locally inside private app storage. |
| Android | `app-cache-diagnostic-zip` (`FileProvider`) | `AndroidDiagnosticsExporter` | Creates a temporary redacted diagnostic archive only when you choose Export diagnostics, and deletes it if you cancel. |
| Wear OS | `app-private-datastore` (`allowBackup=false`) | `WearGameStateRepository` | Stores your watch run and settings locally inside private watch app storage. |
| Wear OS | `app-private-diagnostic-zip` | `WearDiagnosticsExporter` | Saves a redacted diagnostic archive locally only when you review and confirm export. |
| Windows | `roaming-appdata-save` | `DesktopStateStore` (`%APPDATA%\KnC\knc-desktop.properties`) | Saves your current run, visual mode and window placement locally in your Windows user profile. |
| Web | `browser-local-storage` | Web client storage | Keeps your browser game state on this device only. |
| Web | `in-memory-diagnostic-blob` | Web diagnostic export | Creates a redacted diagnostic archive in browser memory only when you click Export diagnostics. |

## Consistency rules

- All entries above are cross-checked against `android/src/main/AndroidManifest.xml`, `wear/src/main/AndroidManifest.xml`, `publishing/msix/AppxManifest.xml`, and `docs/privacy.html` by `scripts/quality/check-privacy-and-identity.ps1`.
- Adding any new permission, capability, or telemetry dependency requires updating `publishing/privacy/posture-inventory.json`, this file, `docs/privacy.html`, and store declarations in the same change.
