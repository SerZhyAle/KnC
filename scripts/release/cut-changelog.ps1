#requires -Version 7.0
<#
.SYNOPSIS
    Cut the CHANGELOG.md [Unreleased] notes of one KnC edition into that edition's dated release section.

.DESCRIPTION
    The four editions (android, wear, desktop, web) release independently from one English changelog. A bullet
    under [Unreleased] applies to every edition unless it carries one edition marker, an HTML comment such as
    '<!-- editions: android, wear -->', anywhere in the bullet.

    The cut derives the edition's release tag from one pinned instant (scripts/utils/build-version-stamp.ps1) and
    writes '## [<tag>] - <YY-MM-DD HH:mm>' directly below [Unreleased], holding the bullets that apply to the
    edition under their category headings, markers removed. In [Unreleased] the edition leaves each bullet's scope:
    an unmarked bullet gets the marker of the remaining editions, a bullet left with no edition is removed, empty
    categories are removed, and the heading stays. Every other section keeps its bytes, and the file keeps its
    encoding and line endings.

        pwsh -NoProfile -File scripts/release/cut-changelog.ps1 -Edition desktop -Instant 2612041530 -Preview
        pwsh -NoProfile -File scripts/release/cut-changelog.ps1 -Edition desktop -Instant 2612041530

    -Preview prints the release section and the notes left under [Unreleased] and writes nothing. -Validate only
    parses [Unreleased] and its markers. A refusal never changes the file.

    Exit codes:
      0  Cut written, preview printed, or validation passed.
      1  Refused: no single [Unreleased] heading, an unrecognised line or marker, the tag already has a section,
         or no note applies to the edition. The file is unchanged.
      2  Invalid invocation: unknown edition, invalid instant, or the changelog cannot be read or written.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Edition = '',
    [string] $Instant = '',
    [string] $Path = '',
    [switch] $Preview,
    [switch] $Validate
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output "cut-changelog: COULD NOT RUN ($($_.Exception.Message))"
    exit 2
}

$editions = @('android', 'wear', 'desktop', 'web')
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
# Dot-sourcing binds the stamp script's own parameters in this scope; keep the caller's values first.
$pinnedInstant = $Instant
$selectedEdition = $Edition
$changelogPath = if ($Path) { [System.IO.Path]::GetFullPath($Path) } else { Join-Path $repoRoot 'CHANGELOG.md' }
$previewOnly = [bool]$Preview
$validateOnly = [bool]$Validate
. (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')

function Stop-Cut([string] $Reason) {
    Write-Output "cut-changelog: REFUSED ($Reason); $changelogPath is unchanged"
    exit 1
}

if (-not $validateOnly -and $editions -cnotcontains $selectedEdition) {
    Write-Output "cut-changelog: COULD NOT RUN (-Edition must be one of $($editions -join ', '); got '$selectedEdition')"
    exit 2
}
if (-not (Test-Path -LiteralPath $changelogPath -PathType Leaf)) {
    Write-Output "cut-changelog: COULD NOT RUN (no changelog at $changelogPath)"
    exit 2
}

$bytes = [System.IO.File]::ReadAllBytes($changelogPath)
$hasBom = $bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF
$text = (New-Object System.Text.UTF8Encoding($false, $true)).GetString($bytes, $(if ($hasBom) { 3 } else { 0 }), $bytes.Length - $(if ($hasBom) { 3 } else { 0 }))
$eol = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
$lines = $text -split '\r?\n'

# Locate the single [Unreleased] section: it ends at the next level-2 heading or link reference definition.
$headingIndexes = @(for ($i = 0; $i -lt $lines.Count; $i++) { if ($lines[$i] -match '^##\s+\[Unreleased\]\s*$') { $i } })
if ($headingIndexes.Count -ne 1) { Stop-Cut "expected one '## [Unreleased]' heading, found $($headingIndexes.Count)" }
$start = $headingIndexes[0]
$end = $lines.Count
for ($i = $start + 1; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^##\s' -or $lines[$i] -match '^\[[^\]]+\]:\s*\S') { $end = $i; break }
}

# Parse the section body into categories and bullets; a bullet keeps its continuation lines.
$markerPattern = '<!--\s*editions:\s*([^>]*?)\s*-->'
$categories = [System.Collections.Generic.List[object]]::new()
$current = $null
$bullet = $null
for ($i = $start + 1; $i -lt $end; $i++) {
    $line = $lines[$i]
    if ($line -match '^###\s+(\S.*?)\s*$') {
        $current = [pscustomobject]@{ Heading = $line.TrimEnd(); Bullets = [System.Collections.Generic.List[object]]::new() }
        $categories.Add($current)
        $bullet = $null
    } elseif ($line -match '^[-*]\s+\S') {
        if ($null -eq $current) { Stop-Cut "line $($i + 1): a bullet above the first '###' category" }
        $bullet = [pscustomobject]@{ Lines = [System.Collections.Generic.List[string]]::new(); Scope = $null; Line = $i + 1 }
        $bullet.Lines.Add($line)
        $current.Bullets.Add($bullet)
    } elseif ($line -match '^\s+\S' -and $null -ne $bullet) {
        $bullet.Lines.Add($line)
    } elseif ($line.Trim().Length -eq 0) {
        $bullet = $null
    } else {
        Stop-Cut "line $($i + 1): '$line' is neither a '###' category nor a bullet"
    }
}

foreach ($b in @($categories | ForEach-Object { $_.Bullets })) {
    $found = [regex]::Matches(($b.Lines -join "`n"), $markerPattern)
    if ($found.Count -gt 1) { Stop-Cut "line $($b.Line): more than one edition marker in a bullet" }
    if ($found.Count -eq 0) { $b.Scope = $editions; continue }
    $named = @($found[0].Groups[1].Value -split '\s*,\s*' | Where-Object { $_ })
    $unknown = @($named | Where-Object { $editions -cnotcontains $_ })
    if ($named.Count -eq 0 -or $unknown.Count -gt 0) {
        Stop-Cut "line $($b.Line): edition marker '$($found[0].Value)' must list editions from $($editions -join ', ')"
    }
    $b.Scope = @($editions | Where-Object { $named -ccontains $_ })
}

$bulletCount = @($categories | ForEach-Object { $_.Bullets }).Count
if ($validateOnly) {
    $perEdition = @($editions | ForEach-Object { $e = $_; "$e $(@($categories | ForEach-Object { $_.Bullets } | Where-Object { $_.Scope -ccontains $e }).Count)" })
    Write-Output "cut-changelog: VALID ($bulletCount note(s) under [Unreleased]; per edition: $($perEdition -join ', '))"
    exit 0
}

# The edition's mechanical release identity from one pinned instant
$stamp = Get-KncBuildVersionStamp -Instant $pinnedInstant
$tag = switch ($selectedEdition) {
    'android' { $stamp.AndroidReleaseTag }
    'wear' { $stamp.WearReleaseTag }
    'desktop' { $stamp.DesktopReleaseTag }
    'web' { $stamp.WebReleaseTag }
}
$null = Test-KncReleaseTag -Edition $selectedEdition -Tag $tag
$i10 = $stamp.Instant
$heading = "## [$tag] - $($i10.Substring(0, 2))-$($i10.Substring(2, 2))-$($i10.Substring(4, 2)) $($i10.Substring(6, 2)):$($i10.Substring(8, 2))"
$tagHeading = '^##\s+\[' + [regex]::Escape($tag) + '\]'
if (@($lines | Where-Object { $_ -match $tagHeading }).Count -gt 0) { Stop-Cut "a section for $tag already exists" }

$release = [System.Collections.Generic.List[string]]::new()
$remaining = [System.Collections.Generic.List[string]]::new()
$cutCount = 0
$keptCount = 0
foreach ($cat in $categories) {
    $taken = @($cat.Bullets | Where-Object { $_.Scope -ccontains $selectedEdition })
    $left = [System.Collections.Generic.List[string]]::new()
    foreach ($b in $cat.Bullets) {
        if ($b.Scope -cnotcontains $selectedEdition) {
            foreach ($l in $b.Lines) { $left.Add($l) }
            continue
        }
        $rest = @($b.Scope | Where-Object { $_ -cne $selectedEdition })
        if ($rest.Count -eq 0) { continue }
        $marker = "<!-- editions: $($rest -join ', ') -->"
        $body = @($b.Lines)
        $joined = $body -join "`n"
        if ([regex]::IsMatch($joined, $markerPattern)) {
            $body = @(([regex]::Replace($joined, $markerPattern, $marker)) -split "`n")
        } else {
            $body[-1] = $body[-1].TrimEnd() + " $marker"
        }
        foreach ($l in $body) { $left.Add($l) }
    }
    if ($taken.Count -gt 0) {
        $release.Add($cat.Heading)
        $release.Add('')
        foreach ($b in $taken) {
            $clean = @(([regex]::Replace(($b.Lines -join "`n"), '\s*' + $markerPattern, '')) -split "`n")
            foreach ($l in $clean) { $release.Add($l.TrimEnd()) }
        }
        $release.Add('')
        $cutCount += $taken.Count
    }
    if ($left.Count -gt 0) {
        $remaining.Add($cat.Heading)
        $remaining.Add('')
        foreach ($l in $left) { $remaining.Add($l) }
        $remaining.Add('')
        $keptCount += @($cat.Bullets | Where-Object { $_.Scope -cnotcontains $selectedEdition -or @($_.Scope).Count -gt 1 }).Count
    }
}
if ($cutCount -eq 0) { Stop-Cut "no note under [Unreleased] applies to $selectedEdition; the release would have no notes" }

if ($previewOnly) {
    Write-Output $heading
    Write-Output ''
    $release | Write-Output
    Write-Output "cut-changelog: PREVIEW ($selectedEdition $tag, $cutCount note(s) cut, $keptCount note(s) left under [Unreleased]; nothing written)"
    exit 0
}

# Splice by character offsets so the text before and after [Unreleased] keeps its exact bytes and line endings.
$lineStarts = [System.Collections.Generic.List[int]]::new()
$lineStarts.Add(0)
foreach ($nl in [regex]::Matches($text, '\r?\n')) { $lineStarts.Add($nl.Index + $nl.Length) }
if ($start + 1 -lt $lineStarts.Count) {
    $prefix = $text.Substring(0, $lineStarts[$start + 1])
    if ($prefix.EndsWith("`r`n")) { $eol = "`r`n" } else { $eol = "`n" }
} else {
    $prefix = $text + $eol
}
$middle = [System.Collections.Generic.List[string]]::new()
$middle.Add('')
foreach ($l in $remaining) { $middle.Add($l) }
$middle.Add($heading)
$middle.Add('')
foreach ($l in $release) { $middle.Add($l) }
$newText = if ($end -lt $lineStarts.Count) {
    $prefix + ($middle -join $eol) + $eol + $text.Substring($lineStarts[$end])
} else {
    $prefix + ($middle -join $eol)
}

$encoding = New-Object System.Text.UTF8Encoding($hasBom)
$tmp = "$changelogPath.cut.tmp"
try {
    [System.IO.File]::WriteAllText($tmp, $newText, $encoding)
    [System.IO.File]::Move($tmp, $changelogPath, $true)
} catch {
    Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
    Write-Output "cut-changelog: COULD NOT RUN (writing $changelogPath failed: $($_.Exception.Message)); the file is unchanged"
    exit 2
}
Write-Output "cut-changelog: CUT ($selectedEdition $tag, $cutCount note(s) cut, $keptCount note(s) left under [Unreleased])"
exit 0
