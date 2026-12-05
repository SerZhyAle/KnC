#requires -Version 7.0
<#
.SYNOPSIS
    Runs the local canonical compliance batch (public-repo contents, full compliance -CheckTaskFlow,
    and document corpus check) in a single <= 5 s fast suite.

.DESCRIPTION
    Resolves the local sza canon plugin tools directory from SZA_HARNESS_ROOT or the user's
    installed Claude/Gemini plugin cache. In CI or standalone checkouts (-NoHarness or missing
    .sza-canon.json), exits 0 with NOT APPLICABLE.

    Exit codes:
      0  All canonical compliance and document checks passed (or NOT APPLICABLE in -NoHarness mode).
      1  One or more canonical compliance or document errors reported.
      2  Canon tools unavailable when expected in local mode.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $NoHarness
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
trap {
    Write-Output $_.Exception.Message
    Write-Output 'check-canon-compliance: COULD NOT VERIFY (canon tool invocation)'
    exit 2
}

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..'))
Write-Output 'subject = KnC canonical public-boundary, task-flow compliance and document corpus checks'

if ($NoHarness -or -not (Test-Path -LiteralPath (Join-Path $repoRoot '.sza-canon.json') -PathType Leaf)) {
    Write-Output 'check-canon-compliance: NOT APPLICABLE (standalone mode without local canon harness)'
    exit 0
}

$toolsDir = $null
if ($env:SZA_HARNESS_ROOT) {
    $cand = [System.IO.Path]::GetFullPath((Join-Path $env:SZA_HARNESS_ROOT '..'))
    if (Test-Path -LiteralPath (Join-Path $cand 'check-compliance.ps1') -PathType Leaf) {
        $toolsDir = $cand
    }
}
if (-not $toolsDir -and $env:USERPROFILE) {
    $claudeCache = Join-Path $env:USERPROFILE '.claude/plugins/cache/sza-unified-rules/sza'
    $installed = Get-ChildItem -LiteralPath $claudeCache -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -as [version] } |
        Sort-Object { [version]$_.Name } -Descending |
        Select-Object -First 1
    if ($installed) {
        $cand = Join-Path $installed.FullName 'tools'
        if (Test-Path -LiteralPath (Join-Path $cand 'check-compliance.ps1') -PathType Leaf) {
            $toolsDir = $cand
        }
    }
}
if (-not $toolsDir -and $env:USERPROFILE) {
    $gemTools = Join-Path $env:USERPROFILE '.gemini/config/plugins/sza/tools'
    if (Test-Path -LiteralPath (Join-Path $gemTools 'check-compliance.ps1') -PathType Leaf) {
        $toolsDir = $gemTools
    }
}

if (-not $toolsDir) {
    Write-Output 'check-canon-compliance: COULD NOT VERIFY (canon tools not found; pass -NoHarness in standalone CI)'
    exit 2
}

$pubScript = Join-Path $toolsDir 'check-public-repo-contents.ps1'
$compScript = Join-Path $toolsDir 'check-compliance.ps1'
$docScript = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\check-document-corpus.ps1'))
if (-not (Test-Path -LiteralPath $pubScript -PathType Leaf) -or
    -not (Test-Path -LiteralPath $compScript -PathType Leaf) -or
    -not (Test-Path -LiteralPath $docScript -PathType Leaf)) {
    Write-Output 'check-canon-compliance: COULD NOT VERIFY (missing check-public-repo-contents.ps1, check-compliance.ps1, or check-document-corpus.ps1)'
    exit 2
}

$global:LASTEXITCODE = $null
$pubOut = @(& $pubScript -RepoRoot $repoRoot *>&1 | ForEach-Object { [string]$_ })
$pubCode = $LASTEXITCODE
$pubOut | Write-Output

$global:LASTEXITCODE = $null
$compOut = @(& $compScript -RepoRoot $repoRoot -CheckTaskFlow -Skip 'SZA-LAY07' *>&1 | ForEach-Object { [string]$_ })
$compCode = $LASTEXITCODE
$compOut | Write-Output

$global:LASTEXITCODE = $null
$docOut = @(& $docScript *>&1 | ForEach-Object { [string]$_ })
$docCode = $LASTEXITCODE
$docOut | Write-Output

if ($pubCode -eq 2 -or $compCode -eq 2 -or $docCode -eq 2) {
    Write-Output "check-canon-compliance: COULD NOT VERIFY (public=$pubCode, compliance=$compCode, documents=$docCode)"
    exit 2
}
if ($pubCode -ne 0 -or $compCode -ne 0 -or $docCode -ne 0) {
    Write-Output "check-canon-compliance: FAIL (public=$pubCode, compliance=$compCode, documents=$docCode)"
    exit 1
}

Write-Output 'check-canon-compliance: PASS (public-contents + compliance -CheckTaskFlow + document-corpus)'
exit 0
