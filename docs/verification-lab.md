# Verification and test lab

## Checks and evidence

Run `pwsh -NoProfile -File a.ps1 check -NoHarness` for the fast source tier. For a change closure, use
`pwsh -NoProfile -File scripts/post-change.ps1 -Files <comma-separated-repo-paths>` with the complete
changed set. Both commands use the same registry and run in a plain checkout. The result names the checks
and their subjects. Capture the command, exit code and final verdict. Exit 0 means pass, 1 means a defect,
2 means verification could not complete, and 3 reports findings outside the named change.

`scripts/quality/checks.jsonl` records each check's tier and runner. The closure runs the registered fast source
checks, including `scripts/quality/check-engineering-gates.ps1` (1,500-line ceiling, machine-generated smells,
platform-specific defects, secret/token leaks, and `SZA-SEC05` ignored-code hygiene against
`scripts/quality/engineering-gates-allowlist.json`), and `scripts/quality/check-document-corpus.ps1` when
not suppressed by `-NoHarness`. Two companion fast suites (`<= 5 s` each) keep every batch under the
five-second ceiling:

- `pwsh -NoProfile -File a.ps1 test-gates` (`scripts/quality/engineering-gates/test-engineering-gates.ps1`)
  exercises passing and failing fixtures for the engineering gates in an isolated temp tree.
- `pwsh -NoProfile -File a.ps1 compliance` (`scripts/quality/canon/check-canon-compliance.ps1`) runs the local
  canonical public-boundary, compliance (`-CheckTaskFlow`), and document-corpus checks together when the
  canon tools are installed (`-NoHarness` returns `NOT APPLICABLE` in standalone CI).

CI runs `.github/workflows/ci.yml` on `windows-latest` with `-NoHarness` (`a.ps1 check -NoHarness`,
`a.ps1 test-gates`, `python scripts/quality/check-knc26-transfer.py`,
`scripts/port-ledger/test-port-ledger.ps1`, `a.ps1 test -NoHarness`, `a.ps1 dist-all -NoHarness`,
`scripts/quality/check-content-pipeline.ps1`, and `a.ps1 coverage`). For first-commit and first-public-push
hygiene, follow the [first public push checklist](first-public-push.md). The layout ratchet compares the accepted
paths with their committed snapshot. To prune fixed entries, run
`pwsh -NoProfile -File scripts/quality/check-layout-and-ignore.ps1 -RefreshBaseline`. Review the
resulting change and record the reason with it.

Run `pwsh -NoProfile -File a.ps1 port-drift` (or `scripts/port-ledger/check-port-drift.ps1`) for the
on-demand read-only port-ledger drift check against the upstream `fms-a` checkout and `docs/port-scope.json`.
It returns exit 0 when all rows are `OK`, `DECIDED`, or `LOCAL EDIT`, exit 1 on `DRIFT`, `SOURCE GONE`,
`NO DEST`, or `NEW SOURCE`, and exit 2 (`COULD NOT VERIFY`) when no source root is available or a ledger/scope
input cannot be read. Run `pwsh -NoProfile -File scripts/port-ledger/test-port-ledger.ps1` to verify the
self-test cases on isolated temporary trees.

Run `pwsh -NoProfile -File a.ps1 test -NoHarness` for release-tier parity. It checks all 11 freshly
executed groups: JVM, Android host, and JS browser for both core and content, the four client unit
suites (`:android:testDebugUnitTest`, `:wear:testDebugUnitTest`, `:desktop:test`, `:web:jsBrowserTest`) and `:server:test`. Core
covers the 25 S4859 reference cases, including golden seeds. Content covers the common manifest and rules
hashes. Missing, stale, empty or skipped required results prevent a pass. Android host tests exercise the
shared code on the host. Browser suites exercise the JS targets through the configured browser. Capture the
actual host, SDK, browser engine and version from that run.

Run `python scripts/quality/check-help-coverage.py` to compare client routes, windows and dialogs with
the [help map](../assets/help/help-map.json) and confirm that inherited targets resolve to parent anchors.
Exit 3 lists known coverage findings. Run the same command
with `--release` for a candidate that ships the help changes. This mode returns exit 1 if any finding
remains. On each candidate surface, compare F1 with the visible Help action where both are available.
Check that closing Help restores the previous focus and active run. Walk Wear OS Rules from the game,
pickers, and About. Record the locale, theme, scale and input method for each result.

Capture help and listing visuals from the real candidate with demo data. Check the installed launcher,
Android TV banner, browser icons, help header, and listing art against the identity reference sheet.

## Platform coverage and sharing

Use the proof levels in TEST-LAB sections 2 through 4 and the Android, Windows and Web profiles, sections 2 through 4.
Every result names the exact rung it proved (`edit/static`, `unit` or JVM host, `headless browser`, `emulator`,
`hardware`, or `owner manual`), and host unit tests or headless browser runs do not replace physical hardware or
a real prior-install upgrade. Record an alias, target type, OS or browser version, input method, edition,
package version, and limitations in the candidate evidence. Use aliases and roles for equipment and accounts.

| Surface | Setup and proof |
| --- | --- |
| Android phone and tablet | Android SDK host. Use a phone and tablet installation to check touch, font scaling, resume, and upgrade. Record emulator or physical hardware for each result. |
| Android TV | Use a TV target and remote or controller to verify focus order and play by directional input. Record the input method and whether it is physical. |
| Wear OS | Use a round Wear target to check board fit, gestures, rotary input when available, and resuming a saved game. Record whether those inputs came from hardware or an emulator. |
| Windows | Use Windows with an interactive display to verify keyboard play, scaling, packaged launch, and update. JVM tests cover the common logic. Record the host build and display scale. |
| Web | Use the shipped browser distribution to check fresh and warm sessions, keyboard and touch, and a reload over the prior distribution. Record actual browser builds and viewport sizes. |

Physical device models, AVD names and images, ownership, attachment methods, peripherals, host allocations
and supported browser versions are unknown in this inventory. Each candidate record adds only the equipment
actually used and the limitations observed. The test result supplies the coverage claim.

Android and Wear targets share the portfolio device lease. Inspect the target and current holder first.
Resolve the shared `devices/device-lease.ps1` through the harness, claim the device key or
`avd:<name>` before the first change, and use only that target. Exit 3 means the target is held by
another session. Restore the original app, locale, accessibility, display and input settings where
applicable, record anything left behind, and release the lease at the end of the scenario, including
failure paths. On Windows and web, use a dedicated test profile and restore the settings and app data
that the scenario changed.

## Candidate sweep

1. Capture the fast check, parity, port-drift, and package-build logs and original exit codes. Build the candidate once
   for the named edition. Use that exact artifact for the sweep and record its SHA-256 and embedded
   version as read from the package or the running application.
2. For each required surface, try a clean install or fresh browser profile, then an update from a real
   prior installation or browser session. Check resources and readable game strings, first launch with
   default settings, and startup, memory and responsiveness against the release's recorded budgets.
3. Use the normal first-run flow. Start a game, use the platform's primary input to move the Monster,
   reach the Exit, observe the next level, then close and reopen and confirm that the run resumes.
   Record the observed results, device or browser alias, proof level and date.
4. Write the verdict for the candidate:

   ```powershell
   pwsh -NoProfile -File scripts/quality/write-prerelease-verdict.ps1 -Edition Windows -Version 26.1203.0800 -Artifact <file> -Evidence <json> -VerdictPath <report.md>
   ```

The evidence JSON has `edition`, `version`, `observedVersion`, `artifactSha256`, `automation`, and
`observations` fields. The `automation` object has `fast`, `parity`, `build`, and `portDrift` records, each with
numeric `exitCode` and `log` relative to the JSON file. The logs carry the fast, parity, and port-drift final verdicts
and the Gradle build result. Each observation has `surface`, `check`, `result` (`PASS` or `FAIL`), and
`detail`. Record `clean-install`, `prior-update`, `resources`, `first-run`, `gameplay`, and
`performance` for Android `phone`, `tablet` and `tv`, Wear `watch`, Windows `desktop`, or Web
`browser`, as applicable. A candidate can ship only with exit 0 and a written PASS for its edition,
version, and artifact hash.
