#requires -Version 7.0
<#
.SYNOPSIS
    Read-only PORT-LEDGER 0.1 drift check against the upstream FMS_A repository.

.DESCRIPTION
    Reads the KnC port ledger (`docs/port-ledger.jsonl`) and optional scope file
    (`docs/port-scope.json`, declared via `.sza-profile.json` `extraction`), computes
    SHA-256 hashes of the source files read-only, and reports row statuses (`OK`,
    `DECIDED`, `LOCAL EDIT`, `DRIFT`, `SOURCE GONE`, `NO DEST`, and `NEW SOURCE`).
    Never modifies the source repository (PORT-LEDGER rule 7).

    Exit codes (PORT-LEDGER rule 7, CHECK-VERDICT):
      0  In step (only OK, DECIDED, LOCAL EDIT) or valid empty ledger with source root present.
      1  At least one DRIFT, SOURCE GONE, NO DEST, or NEW SOURCE.
      2  COULD NOT VERIFY (missing source root, missing or malformed ledger/scope).

.PARAMETER SourceRoot
    Explicit path to the upstream source checkout. Overrides SZA_PORT_SOURCE_ROOT and the
    portfolio registry path for `extraction.sourceProject`.

.PARAMETER RepoRoot
    Optional repository root override (defaults to the root of this repository).

.PARAMETER LedgerPath
    Optional path override for the JSONL port ledger file.

.PARAMETER ScopePath
    Optional path override for the JSON scope file.

.PARAMETER RegistryPath
    Optional path override for the portfolio `repos.json` registry.

.PARAMETER Json
    Print one JSON report object instead of human-readable status lines.

.PARAMETER ShowAll
    Include `OK` rows in the text and JSON row output.

.EXAMPLE
    pwsh -NoProfile -File scripts/port-ledger/check-port-drift.ps1

.EXAMPLE
    pwsh -NoProfile -File scripts/port-ledger/check-port-drift.ps1 -SourceRoot p:\ANDROID\FastMediaSorter_mob_v2 -ShowAll
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $SourceRoot = '',
    [string] $RepoRoot = '',
    [string] $LedgerPath = '',
    [string] $ScopePath = '',
    [string] $RegistryPath = '',
    [switch] $Json,
    [switch] $ShowAll
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_ledger.ps1')

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = Get-PortRepoRoot
}

$check = Invoke-PortDriftCheck `
    -RepoRoot $RepoRoot `
    -SourceRootArg $SourceRoot `
    -LedgerPath $LedgerPath `
    -ScopePath $ScopePath `
    -RegistryPath $RegistryPath

$report = Format-PortDriftReport -Check $check -ShowAll:$ShowAll -Json:$Json
$report | Write-Output
exit $check.Exit
