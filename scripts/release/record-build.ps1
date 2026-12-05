#requires -Version 7.0
<#
.SYNOPSIS
    Record one successful KnC build in the local release ledger (RELEASE-LEDGER 0.3 rule 4).

.DESCRIPTION
    The last step of every KnC build script, a test or debug build included. Hands the package, flavor,
    kind, version and artifact to the canon ledger writer through the local forwarder
    (tools/harness.ps1 releases/release-ledger build) and adds the stamped rules and content versions
    (gradle.properties knc.rulesVersion, content/content-version.properties contentVersion) to the note.

    The ledger never fails a build: a plain clone without the local forwarder, an unreadable version
    input or a writer error is reported as a warning and the script still exits 0.

        pwsh -NoProfile -File scripts/release/record-build.ps1 -Package desktop -Kind test -Flavor x64 `
            -Version 26.1204.1530 -Artifact desktop/build/distributions/KnC-26.1204.1530-windows-x64.zip

    Packages: android, wear, desktop, web (docs/releases/channels.json). Kinds: release, test, debug.

    Exit codes:
      0  Build recorded, or recording skipped with a warning.
      2  Invalid invocation (unknown package or kind, empty version).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Package = '',
    [string] $Kind = '',
    [string] $Version = '',
    [string] $Flavor = 'default',
    [string] $Artifact = '',
    [string] $Note = ''
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))

if (@('android', 'wear', 'desktop', 'web') -cnotcontains $Package) {
    Write-Error "record-build: -Package must be one of android, wear, desktop, web (got '$Package')." -ErrorAction Continue
    exit 2
}
if (@('release', 'test', 'debug') -cnotcontains $Kind) {
    Write-Error "record-build: -Kind must be one of release, test, debug (got '$Kind')." -ErrorAction Continue
    exit 2
}
if ([string]::IsNullOrWhiteSpace($Version)) {
    Write-Error 'record-build: -Version is required.' -ErrorAction Continue
    exit 2
}

function Get-KncPropertyValue([string] $Path, [string] $Name) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $null }
    $m = Select-String -LiteralPath $Path -Pattern ('^\s*' + [regex]::Escape($Name) + '\s*=\s*(\S+)\s*$') | Select-Object -First 1
    if ($m) { return $m.Matches[0].Groups[1].Value }
    return $null
}

$rulesVersion = Get-KncPropertyValue (Join-Path $repoRoot 'gradle.properties') 'knc.rulesVersion'
$contentVersion = Get-KncPropertyValue (Join-Path $repoRoot 'content/content-version.properties') 'contentVersion'
$noteParts = [System.Collections.Generic.List[string]]::new()
$noteParts.Add("rulesVersion=$(if ($rulesVersion) { $rulesVersion } else { 'unknown' })")
$noteParts.Add("contentVersion=$(if ($contentVersion) { $contentVersion } else { 'unknown' })")
if (-not [string]::IsNullOrWhiteSpace($Note)) { $noteParts.Add($Note.Trim()) }

$forwarder = Join-Path $repoRoot 'tools/harness.ps1'
if (-not (Test-Path -LiteralPath $forwarder -PathType Leaf)) {
    Write-Warning "record-build: release ledger not updated - no local harness forwarder (tools/harness.ps1) in this checkout."
    exit 0
}

$ledgerArgs = @('releases/release-ledger', 'build', '-Package', $Package, '-Kind', $Kind, '-Version', $Version.Trim(),
    '-Flavor', $Flavor, '-Note', ($noteParts -join ' '))
if (-not [string]::IsNullOrWhiteSpace($Artifact)) {
    $full = if ([System.IO.Path]::IsPathRooted($Artifact)) { $Artifact } else { Join-Path $repoRoot $Artifact }
    if (Test-Path -LiteralPath $full -PathType Leaf) {
        $ledgerArgs += @('-Artifact', $full)
    } else {
        Write-Warning "record-build: artifact '$Artifact' not found; recording the build without it."
    }
}

Push-Location $repoRoot
try {
    & pwsh -NoProfile -File $forwarder @ledgerArgs
    $code = $LASTEXITCODE
} catch {
    $code = -1
    Write-Warning "record-build: release ledger writer could not run: $($_.Exception.Message)"
} finally {
    Pop-Location
}
if ($code -ne 0) {
    Write-Warning "record-build: release ledger not updated (exit $code)."
}
exit 0
