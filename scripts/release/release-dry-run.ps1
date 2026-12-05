#requires -Version 7.0
<#
.SYNOPSIS
    Walk the KnC release operation for one edition as a dry run: nothing is tagged, pushed, uploaded or submitted.

.DESCRIPTION
    Derives the edition's version and release tag from one pinned instant and checks what the real release would
    check before its one-way steps: the tag shape and calendar instant, the tag shape declared in the local stamp,
    that the tag is not taken locally, that the version is newer than every version the release ledger records for
    the edition's channels, that the edition has a declared channel, the coverage-regression gate, and that
    CHANGELOG.md [Unreleased] has notes for the edition to cut under its release tag. It then prints the remaining
    steps of the real operation as "would" lines.

    Read-only by construction: the only git call lists local tags, the ledger is read with 'show', the coverage gate
    runs without -Record, the changelog cut runs with -Preview. The real release is the owner's one-way operation and
    is not started from here.

        pwsh -NoProfile -File scripts/release/release-dry-run.ps1 -Edition desktop
        pwsh -NoProfile -File scripts/release/release-dry-run.ps1 -Edition android -Instant 2612041530

    Exit codes:
      0  Dry run complete; the real release would not stop on any checked step.
      1  Dry run complete; at least one STOP line names a step the real release would stop on.
      2  Invalid invocation, or the dry run could not run.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Edition = '',
    [string] $Instant = ''
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output "release-dry-run: COULD NOT RUN ($($_.Exception.Message))"
    exit 2
}
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
if (@('android', 'wear', 'desktop', 'web') -cnotcontains $Edition) {
    Write-Output "release-dry-run: COULD NOT RUN (-Edition must be one of android, wear, desktop, web; got '$Edition')"
    exit 2
}
# Dot-sourcing binds the stamp script's own -Instant parameter in this scope; keep the caller's pin first.
$pinnedInstant = $Instant
. (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')

$stops = [System.Collections.Generic.List[string]]::new()
function Write-Step([string] $State, [string] $Text) {
    Write-Output ("  {0,-6} {1}" -f $State, $Text)
    if ($State -eq 'STOP') { $stops.Add($Text) }
}

# 1. One pinned instant, the edition's version and tag
$stamp = Get-KncBuildVersionStamp -Instant $pinnedInstant
$facts = switch ($Edition) {
    'android' { @{ Version = $stamp.AndroidVersionName; Detail = "versionCode $($stamp.AndroidVersionCode)"; Tag = $stamp.AndroidReleaseTag; Verdict = 'Android' } }
    'wear' { @{ Version = $stamp.AndroidVersionName; Detail = "versionCode $($stamp.WearVersionCode)"; Tag = $stamp.WearReleaseTag; Verdict = 'Wear' } }
    'desktop' { @{ Version = $stamp.DesktopVersion; Detail = "PE and MSIX version $($stamp.DesktopPeVersion)"; Tag = $stamp.DesktopReleaseTag; Verdict = 'Windows' } }
    'web' { @{ Version = $stamp.WebVersion; Detail = 'dotted'; Tag = $stamp.WebReleaseTag; Verdict = 'Web' } }
}
Write-Output "release-dry-run: $Edition $($facts.Version) ($($facts.Detail)), tag $($facts.Tag), instant $($stamp.Instant)"
Write-Output '  dry run: no tag is created, nothing is pushed, uploaded or submitted'

try {
    $null = Test-KncReleaseTag -Edition $Edition -Tag $facts.Tag
    Write-Step 'OK' "tag $($facts.Tag) has the $Edition shape and a real calendar instant"
} catch {
    Write-Step 'STOP' $_.Exception.Message
}

$stampPath = Join-Path $repoRoot '.sza-canon.json'
if (Test-Path -LiteralPath $stampPath -PathType Leaf) {
    $shape = (Get-Content -LiteralPath $stampPath -Raw | ConvertFrom-Json).versionShape
    $declared = if ($Edition -eq 'android') {
        $shape.tagRegex -and $facts.Tag -match $shape.tagRegex
    } else {
        @($shape.editionTagPrefixes) -ccontains (Get-KncReleaseTagPrefix -Edition $Edition).TrimEnd('v')
    }
    if ($declared) { Write-Step 'OK' 'the stamp declares this tag shape (versionShape)' }
    else { Write-Step 'STOP' 'the stamp does not declare this tag shape (versionShape.tagRegex / editionTagPrefixes)' }
} else {
    Write-Step 'SKIP' 'no local stamp (.sza-canon.json) to compare the tag shape with'
}

# 2. The tag is not taken locally (read-only listing)
$existing = @(& git -C $repoRoot tag -l $facts.Tag 2>$null)
if ($LASTEXITCODE -ne 0) { Write-Step 'SKIP' 'git tags could not be listed' }
elseif ($existing.Count -gt 0) { Write-Step 'STOP' "tag $($facts.Tag) already exists; a published tag is never rebuilt - cut a newer stamp" }
else { Write-Step 'OK' "tag $($facts.Tag) is free locally" }

# 3. The release ledger: newer than every recorded version, and a channel to publish to
$ledger = $null
$forwarder = Join-Path $repoRoot 'tools/harness.ps1'
if (Test-Path -LiteralPath $forwarder -PathType Leaf) {
    Push-Location $repoRoot
    try { $raw = (& pwsh -NoProfile -File $forwarder releases/release-ledger show -Json 2>$null) -join "`n" } finally { Pop-Location }
    try { $ledger = $raw | ConvertFrom-Json } catch { $ledger = $null }
}
if ($null -eq $ledger) {
    Write-Step 'SKIP' 'no readable local release ledger; the real release reads it after a probe'
} else {
    $build = @($ledger.builds | Where-Object { $_.package -eq $Edition }) | Sort-Object builtAt -Descending | Select-Object -First 1
    if ($build) { Write-Step 'INFO' "last recorded build: $($build.package)/$($build.flavor) $($build.kind) $($build.version) at $($build.builtAt)" }
    else { Write-Step 'INFO' "no build of package '$Edition' recorded yet" }
    $channels = @($ledger.channels | Where-Object { $_.package -eq $Edition })
    $known = [System.Collections.Generic.List[string]]::new()
    foreach ($c in $channels) {
        if ($c.live) { $known.Add([string]$c.live.version) }
        foreach ($f in @($c.inFlight)) { if ($f) { $known.Add([string]$f.version) } }
    }
    $candidateVersion = $null
    if (-not [version]::TryParse($facts.Version, [ref]$candidateVersion)) { throw "candidate version '$($facts.Version)' does not parse as a dotted version" }
    $notOlder = @($known | Where-Object { $v = $null; [version]::TryParse($_, [ref]$v) -and $v -ge $candidateVersion })
    $unparsed = @($known | Where-Object { $v = $null; -not [version]::TryParse($_, [ref]$v) })
    if ($notOlder.Count -gt 0) { Write-Step 'STOP' "the ledger already records $($notOlder -join ', '), not older than $($facts.Version)" }
    elseif ($known.Count -eq 0) { Write-Step 'OK' 'nothing published yet for this edition, so any stamped version is newer' }
    else { Write-Step 'OK' "$($facts.Version) is newer than every recorded version ($($known -join ', '))" }
    foreach ($u in $unparsed) { Write-Step 'WARN' "recorded version '$u' is not dotted; compare it by hand" }
    if ($channels.Count -eq 0) {
        Write-Step 'STOP' "no channel ships package '$Edition'; the release has nowhere to publish until the channel identity is reserved and declared in docs/releases/channels.json"
    } else {
        foreach ($c in $channels) { Write-Step 'WOULD' "publish $($facts.Version) to $($c.key) ($($c.channel)) and record each step with release-ledger publish -Key $($c.key)" }
    }
}

# 4. Coverage-regression gate, read-only
$coverage = @(& pwsh -NoProfile -File (Join-Path $repoRoot 'scripts\release\check-coverage-regression.ps1') -Package $Edition)
$coverageCode = $LASTEXITCODE
foreach ($line in $coverage | Where-Object { $_ -like 'coverage *' }) { Write-Step 'INFO' $line }
switch ($coverageCode) {
    0 { Write-Step 'OK' 'coverage-regression gate passed (no flavor shrinks reach)' }
    1 { Write-Step 'STOP' 'coverage-regression gate found a shrink; the owner decides before the release' }
    default { Write-Step 'STOP' 'coverage-regression gate could not verify' }
}

# 4b. Privacy, identity and store-form consistency gate (AC-2)
$privacyCheckOutput = @(& pwsh -NoProfile -File (Join-Path $repoRoot 'scripts\quality\check-privacy-and-identity.ps1') -RepoRoot $repoRoot)
$privacyCode = $LASTEXITCODE
if ($privacyCode -eq 0) {
    Write-Step 'OK' 'privacy, permission, identity and store-form consistency check passed'
} else {
    Write-Step 'STOP' 'privacy and identity consistency check failed (AC-2)'
}

# 5. Changelog and release package: preview the edition's cut at the pinned instant (writes nothing)
$cutScript = Join-Path $repoRoot 'scripts\release\cut-changelog.ps1'
$cutLines = @(& pwsh -NoProfile -File $cutScript -Edition $Edition -Instant $stamp.Instant -Preview)
$cutCode = $LASTEXITCODE
$cutVerdict = if ($cutLines) { $cutLines[-1] } else { 'no verdict' }
switch ($cutCode) {
    0 { Write-Step 'OK' "CHANGELOG.md cut previewed: $(($cutLines | Where-Object { $_ -like '## *' } | Select-Object -First 1)); $cutVerdict" }
    1 { Write-Step 'STOP' "CHANGELOG.md cannot be cut for ${Edition}: $cutVerdict" }
    default { Write-Step 'STOP' "CHANGELOG.md cut could not be previewed: $cutVerdict" }
}
$queue = Join-Path $repoRoot 'PLAN/RELEASE_QUEUE.md'
if (Test-Path -LiteralPath $queue -PathType Leaf) {
    $n = [regex]::Match([IO.File]::ReadAllText($queue), '(?m)^current-next-release:\s*(\d+)').Groups[1].Value
    if ($n) { Write-Step 'INFO' "release package $n would be shipped after every channel is handed over" }
}

# 6. The remaining steps of the real operation, never run here
Write-Step 'WOULD' "build pinned to the instant (-Pknc.stamp=$($stamp.Instant)) and read the version back out of the artifact"
Write-Step 'WOULD' "write the pre-release verdict: scripts/quality/write-prerelease-verdict.ps1 -Edition $($facts.Verdict) -Version $($facts.Version)"
Write-Step 'WOULD' "record the shipped reach: scripts/release/check-coverage-regression.ps1 -Package $Edition -Record -Version $($facts.Version)"
Write-Step 'WOULD' "cut the $Edition notes of CHANGELOG.md [Unreleased] into [$($facts.Tag)]: scripts/release/cut-changelog.ps1 -Edition $Edition -Instant $($stamp.Instant)"
Write-Step 'WOULD' "commit the generated files, then create tag $($facts.Tag) (one-way, owner's word)"
Write-Step 'WOULD' 'push the tag, distribute per channel, run the post-release checks and ship the release package'

if ($stops.Count -gt 0) {
    Write-Output "release-dry-run: WOULD STOP ($($stops.Count) step(s)); nothing was tagged, pushed, uploaded or submitted"
    exit 1
}
Write-Output 'release-dry-run: READY; nothing was tagged, pushed, uploaded or submitted'
exit 0
