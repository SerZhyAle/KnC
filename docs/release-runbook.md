# Release runbook

How a KnC edition goes from a build to a published release, and what is checked on the way. Each of the four
editions - Android (phone, tablet, TV), Wear OS, Windows desktop and web - releases on its own clock and its own
trigger. Nothing in this document starts a release: it is the order to follow once the owner has asked for one.

## 1. Build and release boundary

- **A build** is local and repeatable: `a.ps1 dist-android`, `dist-wear`, `dist-desktop`, `dist-web`, `dist-all`,
  `scripts/builders/build-desktop-portable.ps1` and `publishing/msix/build-msix.ps1`. Every successful build records
  itself in the release ledger (section 3). A build never tags, pushes or uploads.
- **A release** is one-way: an edition's tag, a store upload, a winget pull request, a web deploy. It runs only on the
  owner's word for a named release - edition, version and channel. That word covers every step of that release; a
  different version, channel or edition needs a new one.
- **A dry run** walks the release without any one-way step: `a.ps1 release-dry-run -Edition <edition>`
  (`scripts/release/release-dry-run.ps1`). Its only git call lists local tags; it reads the ledger and runs the
  coverage gate without recording. Exit 0 means the real release would not stop on a checked step, exit 1 lists the
  `STOP` lines it would stop on.

## 2. Versions and tags

One validated instant per release, `yyMMddHHmm` of the build machine's local wall clock (`PACKAGE-VERSIONING`
section 2, P1), renders every version of that edition. A release pins it once (`-Pknc.stamp=<instant>`); the Gradle
stamp and `scripts/utils/build-version-stamp.ps1` derive the same fields from it.

| Edition | Ledger package | Version (instant 2612041530) | Channel ordering | Release tag |
| --- | --- | --- | --- | --- |
| Android | `android` | versionName `2.61.2041.530` | versionCode `261204153` (`yyMMddHH * 10 + minute / 10`, band 0..5) | `v26.1204.1530` |
| Wear OS | `wear` | versionName `2.61.2041.530` | versionCode `261204158` (`yyMMddHH * 10 + 6 + minute / 15`, band 6..9) | `wear-v26.1204.1530` |
| Windows | `desktop` | `26.1204.1530` | PE file and MSIX version `26.1204.1530.0` | `desktop-v26.1204.1530` |
| Web | `web` | `26.1204.1530` | the dotted version | `web-v26.1204.1530` |

- Every tag is the registered `dotted` rendering of its instant. The Android tag matches `^v\d{2}\.\d{4}\.\d{4}$`;
  the other editions carry the prefixes `wear-`, `desktop-` and `web-`, declared as edition tag prefixes in the
  repository stamp (`REPO-STAMP`, `versionShape`).
- `Test-KncReleaseTag` (in `scripts/utils/build-version-stamp.ps1`) refuses a tag of the wrong shape or one that does
  not encode a real calendar instant. A published tag is never rebuilt; a failed release that published nothing
  retires its number and the next release takes a newer instant.
- Every build also stamps the game's `rulesVersion` and `contentVersion` (`gradle.properties` and
  `content/content-version.properties`); the ledger note of each build carries both.
- The fast gate `scripts/quality/test-version-stamp.ps1` (part of `a.ps1 check`) holds the fixed-instant vectors, the
  four tag shapes, the ordering of consecutive releases, the refusal of impossible instants, and the parity of the
  PowerShell and Gradle stamps.
- **Before the first upload of each package**, its family is registered in `PACKAGE-VERSIONING` (section 2 rule 3
  for Android and Wear with the reserved application id; the Windows renderings and W2 remap for desktop; the dotted
  rendering for web) and the independent-edition declaration of section 8 (E1) is in KnC's registry rows.

## 3. Release ledger

The ledger is maintainer-local (`docs/releases/`, not in Git) and follows `RELEASE-LEDGER`. Only the shared ledger
writer touches it, through `tools/harness.ps1 releases/release-ledger <verb>`.

- **Packages:** `android`, `wear`, `desktop`, `web` - one per installable app.
- **Channels** are declared in `docs/releases/channels.json` when their public identity is reserved and their
  manifest is committed, and the repository stamp's channel list gains the channel at the same time. Until then the
  dry run stops on "no channel".
- **Builds:** `scripts/release/record-build.ps1` is the last step of every build script and never fails a build.

  | Build | Package / flavor | Kind |
  | --- | --- | --- |
  | `a.ps1 dist-android` | `android/default` | debug |
  | `a.ps1 dist-wear` | `wear/default` | debug |
  | `a.ps1 dist-desktop`, `build-desktop-portable.ps1` | `desktop/x64` | test |
  | `build-msix.ps1` | `desktop/msix` | release with the Store identity, test otherwise |
  | `a.ps1 dist-web` | `web/default` | test |
  | `a.ps1 dist-all` | all four above | as above |

- **Each channel step** of a release is recorded as it happens with `release-ledger publish -Key <channel> -Version
  <version> -State pending|submitted|live|blocked|rejected`. A Google Play version becomes `live` only by `confirm`
  with the public store page as the URL.
- `release-ledger probe` runs after each release and while a submission waits for review; `release-ledger import`
  runs once when the first channel is declared. `release-ledger show` lists the last builds and what each channel
  carries.

## 4. Pre-flight - nothing ships red

The ship step takes a written PASS for the edition and version it ships. In order:

1. `a.ps1 check` - fast checks (includes `check-privacy-and-identity.ps1`), PASS.
2. `a.ps1 test` - release-tier parity and client unit suites, PASS.
3. `a.ps1 port-drift` - port-ledger drift, PASS.
4. The pinned build of the edition, its version read back out of the artifact.
5. `scripts/quality/write-prerelease-verdict.ps1` for the edition, version and artifact - see the
   [verification and test lab guide](verification-lab.md).
6. `a.ps1 coverage -Edition <edition>` - PASS (section 5).
7. `a.ps1 release-dry-run -Edition <edition>` - READY (runs `check-privacy-and-identity.ps1` across [the privacy policy](privacy.html), [the permission inventory](security/permission-inventory.md), [the network inventory](security/network-inventory.md), Play/MSIX declarations, and `THIRD-PARTY-NOTICES.txt`).
8. The package's family is registered (section 2), and every credential with a fixed lifetime the channel needs is
   recorded with its rotation date and is still valid.

## 5. Coverage-regression gate

A release never shrinks reach. `scripts/release/check-coverage-regression.ps1` compares each flavor's reach, read from
the source the release builds, with the reach of the last shipped release of that flavor
(`publishing/coverage/<package>-<flavor>.json`).

| Flavor | Facts compared |
| --- | --- |
| `android/default` | minimum SDK, required features (phone, tablet and TV rely on touchscreen and leanback staying optional), ABIs |
| `wear/default` | minimum SDK, required features, standalone |
| `desktop/x64` | architectures of the portable zip |
| `desktop/msix` | architectures and the Windows minimum version of the MSIX manifest |
| `web/default` | none in source |

- Countries or regions and the age rating of the store flavors are read from `publishing/coverage/console.json` when
  the release records them there; otherwise the gate prints a `MANUAL` line to confirm them in the console.
- A shrink is a release blocker (exit 1). It ships only as the owner's decision taken before the release and passed
  as `-AcceptRegression "<decision>"`.
- At release, after the gate passed, `-Record -Version <version>` writes the shipped reach as the next baseline; the
  file is committed with the release's other generated files, before the tag.

## 6. The release, step by step

For one edition, on the owner's word:

1. Pre-flight (section 4) is green for the pinned instant.
2. `check-coverage-regression.ps1 -Package <edition> -Record -Version <version>`.
3. Cut the edition's notes from `CHANGELOG.md` at the pinned instant:
   `scripts/release/cut-changelog.ps1 -Edition <edition> -Instant <instant>` (`-Preview` shows the result without
   writing). It writes `## [<edition tag>] - <YY-MM-DD HH:mm>` directly below `[Unreleased]` with every note that
   applies to the edition; that section is the edition's release note. A note applies to every edition unless it
   ends with an edition marker such as `<!-- editions: android, wear -->`. Notes still owed to other editions stay
   under `[Unreleased]` with their remaining editions marked, and the `[Unreleased]` heading stays open. The cut
   refuses, without writing, when the tag already has a section or no note applies to the edition. The fast gate
   `scripts/quality/test-changelog-cut.ps1` (part of `a.ps1 check`) proves the cut on fixtures and validates the
   markers of the live changelog.
4. Commit everything the release generated (listing text, release notes, coverage baseline), then create the
   edition's tag. Nothing the release generates is committed after the tag, except a winget manifest that embeds the
   hash of the published asset.
5. Distribute per channel (section 7), recording every step in the ledger.
6. Run the post-release checks (section 8).
7. Ship the release package before any archive or cleanup sweep (`release-queue -Ship -Release <n>` of the
   maintainer-local task flow).

## 7. Distribute per channel

- **Android and Wear OS** - Google Play under the shared application id `com.sza.knc` (`GOOGLE-PLAY` 0.8 rule 1), with Play App Signing and a dedicated Wear OS track (`wear:internal` / `wear:production`), through the Play Developer API or Play Console using [the Play Data safety source](play/PLAY_DATA_SAFETY.md) and [the Play listing source](play/PLAY_LISTING.md).
- **Windows** - the GitHub release asset `KnC-<version>-windows-x64.zip` with its `.sha256`, a winget pull request
  for it, and the Microsoft Store MSIX (the Store re-signs, `WINDOWS-STORE`). The listing uses the [300 × 300 tile icon](../assets/identity/microsoft-store-tile.png).
- **Web** - `https://knc.sza.od.ua` and `/play/` (`manifest.webmanifest` `id` `/play/`), built and deployed by `.github/workflows/pages.yml` (`build_type=workflow`, `core.autocrlf false` check job before `deploy` staging `site/` + `:web:jsBrowserDistribution` into `_site/play/`). Origin and manifest id never change once published.
  A web release is the tag `web-v<version>` with a GitHub Release of the same name and no asset. The workflow builds
  `/play/` from the newest published web tag, with that tag's stamp; a later push to `main` changes the site pages only.
- **After publishing any release** run `gh workflow run pages.yml --ref main`. The site reads its download buttons and
  versions from the published releases while it deploys, and the Pages environment admits only `main`, so a release
  event cannot start it.
- `THIRD-PARTY-NOTICES.txt` ships inside every package.

Which channels each edition uses, and their frozen anchors (application ids and signing key, the Windows package
identity, the web origin), are reserved before the first upload and are not chosen by this runbook.

## 8. Post-release checks

- The versioned asset downloads and its checksum matches.
- The public listing or page shows the new version and notes, read at the public address, not through an API.
- **Site & indexing proof (`KNCGAM-0014`):** after authorized Pages workflow deployment (`gh api -X POST repos/SerZhyAle/knc/pages -f build_type=workflow` and DNS for `https://knc.sza.od.ua`), confirm live HTTP 200 across all 21 routes in `site/routes.json`, `/play/`, `/robots.txt`, and `/sitemap.xml`; record dated Google Search Console URL Inspection / Page Indexing / Sitemaps evidence, Bing Webmaster Tools import, and IndexNow submission results separately from indexing results (`SEARCH-INDEXING` rules 7-9).
- **Hub & promotion handoff (`KNCGAM-0035`):** once `https://knc.sza.od.ua/` returns HTTP 200, file the hub ticket for the `SITE-FAMILY-MAP` card (`SITE-FAMILY-MAP` rule 5), apply repository metadata (`gh repo edit`) and upload `publishing/promotion/github-social-preview.png` (1280x640) under owner authorization (**A·GO**), and execute the release-anchored free directory and 4PDA Android/Windows thread steps recorded in `PLAN/KNCGAM-0035_promotion-campaign.md`.
- An update over a real prior install works, not only a fresh install.
- Every "includes X" sentence of a listing is true of that channel's built package.
- Every channel step is in the ledger; `release-ledger probe` shows no difference.

## 9. Rollback and hotfix

A shipped release is never edited. A fix ships as the next release with a newer instant, which always orders above the
bad build; a store submission still in review may be halted or replaced.

## 10. Release package plan

The maintainer-local task flow keeps the plan of what each release package contains in `PLAN/RELEASE_QUEUE.md`. Every
ticket status change goes through the task-flow tool, which rewrites the plan in the same write;
`tools/harness.ps1 spec_catalog/release-queue -Validate` reports drift and `-Reconcile` rebuilds it on demand.
