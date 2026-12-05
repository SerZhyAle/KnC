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

What the intake check enforces:

1. Rejects archives over the size cap (`10 MB`), entry count cap (`64`), or unpacked size cap (`32 MB`), and rejects any ZipSlip path-traversal entry (`..`, leading slash, or drive colon).
2. Validates `environment.txt` (`schema_version=1`, version, edition, rules/content versions) and `diagnostic-envelope.json` (`schemaVersion: 1`).
3. Scans all extracted entries for unredacted credentials, private keys, or personal profile paths (`C:\Users\..`, `/Users/..`, `/home/..`, `/data/user/0/..`) and exits non-zero if any leak is present.
4. Prints `[Diag]` compaction, truncation, or omission markers (`oversized_untrusted`, `archive_cap`, `PATH REDACTION TIMEOUT`).

## 3. Triage and ticket filing

- Deduplicate any confirmed defect against open and archived `PLAN/` tickets by symptom before filing a new draft ticket.
- Delete temporary extracted copies under `temp/support-intake/` once investigation closes or on a user deletion request.
