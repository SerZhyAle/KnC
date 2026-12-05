#requires -Version 7.0
<#
.SYNOPSIS
    Derive PACKAGE-VERSIONING strings for all KnC platforms from a single clock instant.

.DESCRIPTION
    Implements PACKAGE-VERSIONING (0.11) for Android (phone 0..5, wear 6..9) and
    Windows/Web dotted rendering from a single 10-digit yyMMddHHmm instant, plus the
    per-edition release tags (v, wear-v, desktop-v, web-v + YY.MMDD.HHmm).
    Can be dot-sourced to import Get-KncBuildVersionStamp, Get-KncReleaseTagPrefix
    and Test-KncReleaseTag, or executed directly to print the computed stamp values.

    Exit codes:
      0  Stamp computed and printed (or function imported).
      1  Invalid instant format or non-existent calendar date/time.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Instant = '',
    [switch] $Json
)

function Get-KncBuildVersionStamp {
    [CmdletBinding()]
    param(
        [string] $Instant = ''
    )

    if ([string]::IsNullOrWhiteSpace($Instant)) {
        $Instant = (Get-Date).ToString('yyMMddHHmm', [System.Globalization.CultureInfo]::InvariantCulture)
    }

    if ($Instant -notmatch '^\d{10}$') {
        throw "Invalid instant '$Instant': expected 10 digits yyMMddHHmm."
    }

    $parsed = [datetime]::MinValue
    $ok = [datetime]::TryParseExact(
        "20$Instant",
        'yyyyMMddHHmm',
        [System.Globalization.CultureInfo]::InvariantCulture,
        [System.Globalization.DateTimeStyles]::None,
        [ref]$parsed
    )
    if (-not $ok) {
        throw "Invalid calendar instant '$Instant'."
    }

    $yy = $Instant.Substring(0, 2)
    $mon = $Instant.Substring(2, 2)
    $dd = $Instant.Substring(4, 2)
    $hh = $Instant.Substring(6, 2)
    $mm = $Instant.Substring(8, 2)

    $prefix8 = [int]$Instant.Substring(0, 8)
    $minuteInt = [int]$mm

    $androidVersionName = "{0}.{1}{2}.{3}{4}{5}.{6}{7}" -f $yy[0], $yy[1], $mon[0], $mon[1], $dd, $hh[0], $hh[1], $mm
    $androidVersionCode = $prefix8 * 10 + [int][math]::Floor($minuteInt / 10)
    $wearVersionCode = $prefix8 * 10 + 6 + [int][math]::Floor($minuteInt / 15)
    $dottedVersion = "$yy.$mon$dd.$hh$mm"
    $peFileVersion = "{0}.{1}.{2}.0" -f [int]$yy, [int]($mon + $dd), [int]($hh + $mm)

    return [pscustomobject]@{
        Instant            = $Instant
        SentinelInstant    = '2611300000'
        AndroidVersionName = $androidVersionName
        AndroidVersionCode = $androidVersionCode
        AndroidReleaseTag  = (Get-KncReleaseTagPrefix -Edition 'android') + $dottedVersion
        WearVersionCode    = $wearVersionCode
        WearReleaseTag     = (Get-KncReleaseTagPrefix -Edition 'wear') + $dottedVersion
        DesktopVersion     = $dottedVersion
        DesktopPeVersion   = $peFileVersion
        DesktopReleaseTag  = (Get-KncReleaseTagPrefix -Edition 'desktop') + $dottedVersion
        WebVersion         = $dottedVersion
        WebReleaseTag      = (Get-KncReleaseTagPrefix -Edition 'web') + $dottedVersion
    }
}

# Release tag shapes: every edition releases on its own clock and tags the registered
# PACKAGE-VERSIONING 'dotted' rendering; the base product (Android) takes the bare 'v', the other editions
# carry the prefixes declared in the stamp's versionShape.editionTagPrefixes.
function Get-KncReleaseTagPrefix {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][ValidateSet('android', 'wear', 'desktop', 'web')][string] $Edition
    )
    switch ($Edition) {
        'android' { 'v' }
        'wear' { 'wear-v' }
        'desktop' { 'desktop-v' }
        'web' { 'web-v' }
    }
}

# Validates a release tag for one edition: the exact shape and a real calendar instant (yy.MMdd.HHmm).
# Returns the 10-digit yyMMddHHmm instant the tag encodes, or throws.
function Test-KncReleaseTag {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][ValidateSet('android', 'wear', 'desktop', 'web')][string] $Edition,
        [Parameter(Mandatory)][string] $Tag
    )
    $prefix = Get-KncReleaseTagPrefix -Edition $Edition
    $pattern = '^' + [regex]::Escape($prefix) + '(\d{2})\.(\d{4})\.(\d{4})$'
    $m = [regex]::Match($Tag, $pattern)
    if (-not $m.Success) {
        throw "Release tag '$Tag' does not match the $Edition shape '$($prefix)YY.MMDD.HHmm'."
    }
    $instant = $m.Groups[1].Value + $m.Groups[2].Value + $m.Groups[3].Value
    $parsed = [datetime]::MinValue
    $ok = [datetime]::TryParseExact("20$instant", 'yyyyMMddHHmm',
        [System.Globalization.CultureInfo]::InvariantCulture,
        [System.Globalization.DateTimeStyles]::None, [ref]$parsed)
    if (-not $ok) {
        throw "Release tag '$Tag' does not encode a real calendar instant."
    }
    return $instant
}

if ($MyInvocation.InvocationName -ne '.') {
    $ErrorActionPreference = 'Stop'
    try {
        $stamp = Get-KncBuildVersionStamp -Instant $Instant
        if ($Json) {
            $stamp | ConvertTo-Json -Compress
        } else {
            $stamp | Format-List | Out-String | Write-Host
        }
        exit 0
    } catch {
        Write-Error $_.Exception.Message -ErrorAction Continue
        exit 1
    }
}
