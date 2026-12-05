# Network surface inventory

Reconciled: 2026-12-04. Source of truth: `publishing/privacy/posture-inventory.json`.

KnC ships with **zero background network connections, zero listening ports, zero telemetry SDKs, and zero advertising loaders**.

## Network and handoff surfaces

| Surface | Editions | On by default? | What turns it on | How long it lives | What leaves, to where |
| --- | --- | --- | --- | --- | --- |
| External links (About, Help, privacy policy, issue tracker, support mailto) | Android, Wear OS, Windows, Web | Off | User explicitly clicks or taps a link | Single handoff to OS browser or mail app | Opens only the destination URL shown; KnC sends no background payload |
| Manual diagnostic bundle export | Android, Wear OS, Windows, Web | Off | User opens Export diagnostics, reviews the redacted preview, and confirms share, mail handoff, or local save | Generated in cache or memory for review; discarded immediately on cancel | Handed only to the user's chosen local file, clipboard, share sheet, or mail client |
| Static web hosting (`https://knc.sza.od.ua`) | Web | Active when visiting the site | User visits `/play/` or `/privacy/` in a browser | Single HTTPS static asset fetch | GitHub Pages serves static files and may record standard server access logs under GitHub's privacy policy; KnC loads zero third-party analytics or ad scripts |

## Local counting promise (SUPPORT_AND_FEEDBACK s7.2)

- KnC does not collect telemetry, analytics, or crash reports, and stores no persistent device, install, or session identifier.
- Locally on device, the game stores only active board/level state, score, turns, visual mode, and (on Windows) window placement. Nothing leaves the device automatically.

## Future online leaderboard (AD-10)

- The optional online leaderboard (`KNCGAM-0016`) is not active in this version (`leaderboardEnabled=false`).
- Enabling it later requires updating `publishing/privacy/posture-inventory.json`, [the privacy policy](../privacy.html), this inventory, and every store Data safety form in the same release.
