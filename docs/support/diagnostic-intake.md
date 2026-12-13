# Diagnostic bundle intake and support procedure

Repeatable intake workflow for user-submitted diagnostic bundles (`SUPPORT_AND_FEEDBACK` s3 and `DIAGNOSTIC-REPORT` 0.16).

## 1. Support channels and terms

- **Public bug reports:** `https://github.com/SerZhyAle/knc/issues`
- **Private support and diagnostic archives:** `SZA@ukr.net`
- **Response expectation:** Best-effort, usually within a few days.
- **Retention and deletion:** Diagnostic archives are retained for at most 90 days for investigation and deleted sooner upon request to `SZA@ukr.net`.

## 2. Running repeatable intake

Run the intake script on a received archive before reading any extracted files:

```powershell
pwsh -NoProfile -File scripts/support/ingest-diagnostic-bundle.ps1 -BundlePath temp\received\KnC-logs.zip
```

For portable bundles from sibling products conforming to `DIAGNOSTIC-REPORT` 0.16 section 8 A/B, pass `-Profile shared`:

```powershell
pwsh -NoProfile -File scripts/support/ingest-diagnostic-bundle.ps1 -BundlePath temp\received\Product-logs.zip -Profile shared
```

What the intake check enforces:

1. Rejects archives over the size cap (`10 MB`), entry count cap (`64`), or unpacked size cap (`32 MB`), and rejects any ZipSlip path-traversal entry (`..`, leading slash, or drive colon) in both profiles.
2. In the default `knc` profile, requires both `environment.txt` (`schema_version=1`, `app_version`, `app_edition`, `rules_version`, `content_version`) and `diagnostic-envelope.json` (`schemaVersion: 1`).
3. In the `shared` profile, accepts `environment.txt` (`schema_version` optional, absent defaults to `1`, non-empty `app_version`, unknown per-product metrics ignored) or `environment.json`, and treats `diagnostic-envelope.json` as optional (strictly validated as integer `schemaVersion: 1` when present).
4. Scans all extracted entries for unredacted credentials, private keys, or personal profile paths (`C:\Users\..`, `/Users/..`, `/home/..`, `/data/user/0/..`) and exits non-zero if any leak is present in either profile.
5. Prints `[Diag]` compaction, truncation, or omission markers (`oversized_untrusted`, `archive_cap`, `PATH REDACTION TIMEOUT`).

## 3. Triage and ticket filing

- Deduplicate any confirmed defect against open and archived `PLAN/` tickets by symptom before filing a new draft ticket.
- Delete temporary extracted copies under `temp/support-intake/` once investigation closes or on a user deletion request.
