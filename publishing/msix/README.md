# KnC Windows MSIX Packaging

`publishing/msix/` packs the Windows Store MSIX from the same `jpackage` app-image used by the portable zip (`:desktop:packageDesktopAppImage`).

## Upload builds vs local sideload tests

- **Store upload (unsigned):**
  `pwsh -NoProfile -File publishing/msix/build-msix.ps1`
  Reads `publishing/msix/identity.json` (owned by KNCGAM-0013) and fails closed if the file is missing. Produces `publishing/msix/dist/KnC-<YY.MMDD.HHmm>-windows-x64.msix` without `AppxSignature.p7x`.
- **Local sideload test (self-signed):**
  `pwsh -NoProfile -File publishing/msix/build-msix.ps1 -TestIdentity -SelfSign`
  Uses a non-Store test identity (`SZA.KnC.LocalTest` / `CN=SZA-LocalTest-DoNotUpload`) and writes `KnC-<YY.MMDD.HHmm>-windows-x64-selfsigned.msix`, so a local test package never overwrites or impersonates a Store upload.

## Reserved identity file (`publishing/msix/identity.json`)

Created only after Partner Center reservation (KNCGAM-0013). Required keys (WINDOWS-STORE 0.7 rule 19):

- `IdentityName`
- `Publisher` (`CN=F98ACEDB-1E22-4C39-AF63-F9FCFE807DCD`)
- `PublisherDisplayName` (`SZA`)
- `StoreId`
- `PackageFamilyName`

Optional keys: `IarcRatingId`, `DisplayName`. Never store `SellerId`, `TenantId`, `ClientId`, `ClientSecret`, or certificate thumbprints in this file.

## Local verification and WACK

Every build runs `publishing/msix/Assert-MsixPackage.ps1` against the packed `.msix` archive and deletes the package if any assertion fails.

Before a Store release, run Windows App Certification Kit (`appcert.exe`, elevated) on the local package, judge the run by `OVERALL_RESULT` in the generated XML report (not the process exit code), and inspect `KnC.exe` manifest DPI awareness with `mt.exe`.
