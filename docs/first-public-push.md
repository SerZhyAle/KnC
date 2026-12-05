# First public push checklist

Pre-commit, secret-scan, and publication checklist before making `SerZhyAle/knc` public on GitHub.

## Ownership and timing

- **Preparation steps** (branch check, staging dry run, ignored-input audit, history/prose/image scans, and fast
  gates) run locally before staging and again immediately after the first commit.
- **One-way steps** (the first commit when authorized, holding/unholding the portfolio queue if done by an
  operator, `gh repo create SerZhyAle/knc --public`, `git push -u origin main`, and enabling GitHub Pages) run
  **only** inside a separately authorized publication flow on explicit owner confirmation.

## 1. Branch and portfolio queue hold

1. Verify `HEAD` points to `main` (never an unborn `master`):

   ```powershell
   git symbolic-ref --short HEAD
   ```

   If `HEAD` still names `master` before any commit exists, switch it first:

   ```powershell
   git symbolic-ref HEAD refs/heads/main
   ```

2. Hold `knc` in the portfolio queue (`pq hold knc`) while preparing the initial commit and push so background
   queue workers do not modify local files mid-flight. Unhold after the push completes.

## 2. Public boundary and ignored build inputs

1. Dry-run staging to inspect every file entering the first commit:

   ```powershell
   git add -n .
   ```

   Confirm no file over 300 KB appears outside expected `gradle-wrapper.jar` and inventoried `content/knc26/`
   files (`content/knc26/provenance.json`), and no `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.snk`,
   `keystore.properties`, `local.properties`, `.env`, `*.apk`, or `*.aab` is staged.
2. Inspect ignored paths on disk so build inputs are not silently hidden by `.gitignore` name globs (`*token*`,
   `*secret*`) or directory patterns:

   ```powershell
   git ls-files --others --ignored --exclude-standard --directory
   ```

   If any source, test, or fixture file is hidden by `*token*` or `*secret*`, keep the broad glob and add a
   narrow `!path/to/File` negation with a `#` why-comment directly below it.
3. Verify the local-only boundary (`CLAUDE.md`, `AGENTS.md`, `GEMINI.md`, `.claude/`, `.agents/`, `.codex/`,
   `.gemini/`, `memory/`, `.sza-canon.json`, `.sza-profile.json`, `docs/contracts/`,
   `docs/DOCUMENT_REGISTRY.jsonl`, `docs/releases/`, `PLAN/`, `dev/`, `temp/`, `logs/`, `DOWNLOADS/`,
   `.secrets/`, `r*.ps1`, `tools/harness.ps1`):

   ```powershell
   pwsh -NoProfile -File scripts/quality/check-layout-and-ignore.ps1
   pwsh -NoProfile -File a.ps1 compliance
   ```

## 3. Secret, prose, image, and full Git history scans

1. Scan tracked `docs/` prose (and `site/` sources) for private email addresses or local paths:

   ```powershell
   git grep --no-index --exclude-standard -I -n -o -E "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}" -- docs site
   ```

   Drop `--no-index --exclude-standard` once committed. Only the approved support address (`SZA@ukr.net`) is
   expected.
2. Scan full Git commit history before pushing whenever commits already exist:

   ```powershell
   git rev-list --all
   git log --all --oneline -G "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"
   ```

   Also run `pwsh -NoProfile -File scripts/quality/check-engineering-gates.ps1` (live credential literals and
   `SZA-SEC05` ignored-code check). If any earlier commit contains a leak, create an external `git bundle` backup
   and rewrite history before pushing.
3. Visually inspect every image in the push set (`assets/`, `site/`, `content/`, `web/src/jsMain/resources/`) and
   record a disposition confirming no personal accounts, local paths, or sensitive data appear.

## 4. Pre-commit and post-commit fast gates

Run all fast suites **before** the initial commit and **again immediately after** the first commit. Before any
commit exists, baseline checks that compare against `HEAD` cannot compare committed history; re-running after the
first commit proves a clean `PASS` against `HEAD`:

```powershell
pwsh -NoProfile -File a.ps1 check
pwsh -NoProfile -File a.ps1 check -NoHarness
pwsh -NoProfile -File a.ps1 test-gates
pwsh -NoProfile -File a.ps1 compliance
python scripts/quality/check-knc26-transfer.py
```

## 5. Separately authorized remote creation, push, and CI check

Only when explicitly authorized for publication:

1. Clear any stale `GITHUB_TOKEN` environment variable and confirm `gh auth status`.
2. Create `SerZhyAle/knc` as a public repository, push `main` (`git push -u origin main`), disable wiki and
   projects, apply topics, and confirm `gh api repos/SerZhyAle/knc/license` detects `MIT`.
3. Verify `.github/workflows/ci.yml` (`fast-gates`, `parity-and-tests`, `client-builds`) completes green on the
   pushed `main` commit before unholding `knc` in `pq` or activating `.github/workflows/pages.yml`.
