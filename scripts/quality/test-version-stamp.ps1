#requires -Version 7.0
<#
.SYNOPSIS
    Fast gate testing KnC clock-derived package versioning parity and ordering.

.DESCRIPTION
    Verifies PACKAGE-VERSIONING (0.11) fixed-instant vectors, monotonic ordering
    across minute/day/year boundaries, rejection of invalid calendar instants,
    and parity with gradle/build-version-stamp.gradle.kts and gradle.properties.

    Exit codes:
      0  All version-stamping checks passed.
      1  One or more assertions failed.
      2  A required input could not be inspected.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-version-stamp: COULD NOT VERIFY (version inputs)'
    exit 2
}
Write-Output 'subject = KnC Android, Wear, desktop and web clock-derived version and release tag vectors'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
. (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')

$failures = [System.Collections.Generic.List[string]]::new()

function Assert-Equal {
    param([string] $Label, $Expected, $Actual)
    if ($Expected -ne $Actual) {
        $failures.Add("${Label}: expected '$Expected', got '$Actual'")
    }
}

# 1. Fixed-instant vectors from PACKAGE-VERSIONING
$v1 = Get-KncBuildVersionStamp -Instant '2609262322'
Assert-Equal '2609262322 AndroidVersionName' '2.60.9262.322' $v1.AndroidVersionName
Assert-Equal '2609262322 AndroidVersionCode' 260926232 $v1.AndroidVersionCode
Assert-Equal '2609262322 WearVersionCode' 260926237 $v1.WearVersionCode
Assert-Equal '2609262322 DesktopVersion' '26.0926.2322' $v1.DesktopVersion
Assert-Equal '2609262322 DesktopPeVersion' '26.926.2322.0' $v1.DesktopPeVersion
Assert-Equal '2609262322 WebVersion' '26.0926.2322' $v1.WebVersion

# 1a. Per-edition release tags (registered dotted rendering, edition prefixes from the stamp)
Assert-Equal '2609262322 AndroidReleaseTag' 'v26.0926.2322' $v1.AndroidReleaseTag
Assert-Equal '2609262322 WearReleaseTag' 'wear-v26.0926.2322' $v1.WearReleaseTag
Assert-Equal '2609262322 DesktopReleaseTag' 'desktop-v26.0926.2322' $v1.DesktopReleaseTag
Assert-Equal '2609262322 WebReleaseTag' 'web-v26.0926.2322' $v1.WebReleaseTag
foreach ($pair in @(@('android', $v1.AndroidReleaseTag), @('wear', $v1.WearReleaseTag), @('desktop', $v1.DesktopReleaseTag), @('web', $v1.WebReleaseTag))) {
    try {
        Assert-Equal "Test-KncReleaseTag $($pair[0])" '2609262322' (Test-KncReleaseTag -Edition $pair[0] -Tag $pair[1])
    } catch {
        $failures.Add("Test-KncReleaseTag $($pair[0]) refused its own tag '$($pair[1])': $($_.Exception.Message)")
    }
}
foreach ($bad in @(@('android', 'v26.1345.9999'), @('android', 'wear-v26.0926.2322'), @('wear', 'v26.0926.2322'), @('desktop', 'desktop-v2609262322'), @('web', 'web-v26.0230.1200'))) {
    $threw = $false
    try { $null = Test-KncReleaseTag -Edition $bad[0] -Tag $bad[1] } catch { $threw = $true }
    if (-not $threw) { $failures.Add("Expected $($bad[0]) tag '$($bad[1])' to be refused") }
}

# 2. Sentinel instant
$sentinel = Get-KncBuildVersionStamp -Instant '2611300000'
Assert-Equal '2611300000 AndroidVersionName' '2.61.1300.000' $sentinel.AndroidVersionName
Assert-Equal '2611300000 AndroidVersionCode' 261130000 $sentinel.AndroidVersionCode
Assert-Equal '2611300000 WearVersionCode' 261130006 $sentinel.WearVersionCode

# 3. Monotonic ordering across boundaries (consecutive 10/15-min slots, day rollover, year rollover)
$pairs = @(
    @('2609262322', '2609262332'),
    @('2609262359', '2609270000'),
    @('2612312359', '2701010000')
)
foreach ($pair in $pairs) {
    $a = Get-KncBuildVersionStamp -Instant $pair[0]
    $b = Get-KncBuildVersionStamp -Instant $pair[1]
    if (-not ($b.AndroidVersionCode -gt $a.AndroidVersionCode)) {
        $failures.Add("AndroidVersionCode did not increase: $($pair[0])=$($a.AndroidVersionCode) vs $($pair[1])=$($b.AndroidVersionCode)")
    }
    if (-not ($b.WearVersionCode -gt $a.WearVersionCode)) {
        $failures.Add("WearVersionCode did not increase: $($pair[0])=$($a.WearVersionCode) vs $($pair[1])=$($b.WearVersionCode)")
    }
    if ([version]$b.DesktopVersion -le [version]$a.DesktopVersion) {
        $failures.Add("DesktopVersion did not increase: $($pair[0])=$($a.DesktopVersion) vs $($pair[1])=$($b.DesktopVersion)")
    }
    if ([version]$b.DesktopPeVersion -le [version]$a.DesktopPeVersion) {
        $failures.Add("DesktopPeVersion did not increase: $($pair[0])=$($a.DesktopPeVersion) vs $($pair[1])=$($b.DesktopPeVersion)")
    }
    foreach ($tagField in 'AndroidReleaseTag', 'WearReleaseTag', 'DesktopReleaseTag', 'WebReleaseTag') {
        if ([string]::CompareOrdinal($b.$tagField, $a.$tagField) -le 0) {
            $failures.Add("$tagField did not order later: $($pair[0])=$($a.$tagField) vs $($pair[1])=$($b.$tagField)")
        }
    }
}

# 4. Invalid calendar instants must fail
foreach ($bad in @('2602300000', '2609262400', 'not-a-date')) {
    $threw = $false
    try {
        $null = Get-KncBuildVersionStamp -Instant $bad
    } catch {
        $threw = $true
    }
    if (-not $threw) {
        $failures.Add("Expected invalid instant '$bad' to throw")
    }
}

# 5. Parity with Gradle build-version-stamp.gradle.kts and gradle.properties
$gradleStampPath = Join-Path $repoRoot 'gradle\build-version-stamp.gradle.kts'
$gradleStampText = Get-Content -LiteralPath $gradleStampPath -Raw
foreach ($marker in @('kncSentinelInstant = "2611300000"', 'KncBuildClockValueSource', 'ResolverStyle.STRICT', 'kncRulesVersion', 'kncContentVersion',
        'kncReleaseTag("v", kncResolvedInstant)', 'kncReleaseTag("wear-v", kncResolvedInstant)',
        'kncReleaseTag("desktop-v", kncResolvedInstant)', 'kncReleaseTag("web-v", kncResolvedInstant)')) {
    if ($gradleStampText -notmatch [regex]::Escape($marker)) {
        $failures.Add("Missing marker '$marker' in gradle/build-version-stamp.gradle.kts")
    }
}

$gradlePropsText = Get-Content -LiteralPath (Join-Path $repoRoot 'gradle.properties') -Raw
if ($gradlePropsText -notmatch '(?m)^knc\.rulesVersion=1\s*$') {
    $failures.Add('gradle.properties missing knc.rulesVersion=1')
}
if ($gradlePropsText -notmatch '(?m)^knc\.contentVersion=1\s*$') {
    $failures.Add('gradle.properties missing knc.contentVersion=1')
}

# 6. The local stamp (absent in a plain clone) declares the same tag shapes
$stampPath = Join-Path $repoRoot '.sza-canon.json'
if (Test-Path -LiteralPath $stampPath -PathType Leaf) {
    $shape = (Get-Content -LiteralPath $stampPath -Raw | ConvertFrom-Json).versionShape
    Assert-Equal 'stamp versionShape.tagRegex' '^v\d{2}\.\d{4}\.\d{4}$' $shape.tagRegex
    Assert-Equal 'stamp versionShape.editionTagPrefixes' 'wear-|desktop-|web-' (@($shape.editionTagPrefixes) -join '|')
    foreach ($edition in 'wear', 'desktop', 'web') {
        $prefix = (Get-KncReleaseTagPrefix -Edition $edition).TrimEnd('v')
        if (@($shape.editionTagPrefixes) -cnotcontains $prefix) { $failures.Add("stamp editionTagPrefixes lacks '$prefix'") }
    }
    if ('v26.0926.2322' -notmatch $shape.tagRegex) { $failures.Add('stamp tagRegex refuses the Android vector tag') }
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "test-version-stamp: FAIL ($($failures.Count) assertions)"
    exit 1
}

Write-Output 'test-version-stamp: PASS (vectors, edition tags, monotonicity, invalid instants, Gradle and stamp parity)'
exit 0
