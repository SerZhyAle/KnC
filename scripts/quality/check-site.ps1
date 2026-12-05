#requires -Version 7.0
<#
.SYNOPSIS
    Fast static gate validating the KnC product site, Pages workflow, SEO, INSTALL-TRUST, and SITE-FAMILY-MAP.

.DESCRIPTION
    Runs tools/site/render-site.ps1 -Check (byte-exact render + kit SHA-256 + social-card dimensions)
    and scripts/quality/check-site.py over site/ and .github/workflows/pages.yml.

    Exit codes:
      0  All static site checks passed.
      1  One or more site checks failed.
      2  Check could not run (missing Python or script).
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
Write-Output 'subject = KnC static site, Pages workflow, SEO metadata, INSTALL-TRUST and SITE-FAMILY-MAP'

$renderScript = Join-Path $repoRoot 'tools\site\render-site.ps1'
$pyScript = Join-Path $PSScriptRoot 'check-site.py'
$pyCmd = Get-Command python -ErrorAction SilentlyContinue
if (-not (Test-Path -LiteralPath $renderScript -PathType Leaf) -or
    -not (Test-Path -LiteralPath $pyScript -PathType Leaf) -or
    $null -eq $pyCmd) {
    Write-Output 'check-site: COULD NOT VERIFY (missing render-site.ps1, check-site.py, or python)'
    exit 2
}

& pwsh -NoProfile -File $renderScript -Check
if ($LASTEXITCODE -ne 0) {
    Write-Output 'check-site: FAIL (render-site drift or asset mismatch)'
    exit 1
}

& python $pyScript
$pyCode = $LASTEXITCODE
if ($pyCode -eq 0) {
    exit 0
} elseif ($pyCode -eq 1) {
    exit 1
} else {
    Write-Output "check-site: COULD NOT VERIFY (python exit $pyCode)"
    exit 2
}
