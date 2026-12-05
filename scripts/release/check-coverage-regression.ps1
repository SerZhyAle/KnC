#requires -Version 7.0
<#
.SYNOPSIS
    Coverage-regression gate per package and flavor: a KnC release never shrinks reach.

.DESCRIPTION
    Compares the candidate's reach facts, read from the source tree the release builds, with the facts of the
    last shipped release of the same package and flavor (publishing/coverage/<package>-<flavor>.json, written by
    -Record during a release, before its tag). Any shrink is a release blocker unless the owner decided it
    beforehand and the decision is passed as -AcceptRegression.

    Facts per flavor:
      android/default  minSdk, required features, ABIs (abiFilters; none declared = all)
      wear/default     minSdk, required features, standalone flag
      desktop/x64      architectures of the portable zip
      desktop/msix     architectures and the Windows MinVersion of the MSIX manifest
      web/default      none declared (the browser build has no reach facts in source)
    Store-console facts (countries or regions, age rating) are read from publishing/coverage/console.json when
    the release records them there; otherwise each is printed as a MANUAL line to confirm in the console.

        pwsh -NoProfile -File scripts/release/check-coverage-regression.ps1 -Package all
        pwsh -NoProfile -File scripts/release/check-coverage-regression.ps1 -Package desktop -Record -Version 26.1204.1530

    -Record writes the candidate facts as the new shipped baseline of each checked flavor; it refuses while a
    regression is open, unless -AcceptRegression names the owner decision.

    Exit codes:
      0  No flavor shrinks reach (or no shipped baseline yet), or every shrink is accepted by -AcceptRegression.
      1  At least one flavor shrinks reach.
      2  Invalid invocation, or a fact source could not be read.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Package = 'all',
    [switch] $Record,
    [string] $Version = '',
    [string] $AcceptRegression = ''
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output "check-coverage-regression: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
}
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$coverageDir = Join-Path $repoRoot 'publishing\coverage'
Write-Output 'subject = KnC reach facts per package and flavor against the last shipped release'

$flavorsOf = [ordered]@{
    android = @('default')
    wear    = @('default')
    desktop = @('x64', 'msix')
    web     = @('default')
}
if ($Package -ne 'all' -and -not $flavorsOf.Contains($Package)) {
    Write-Output "check-coverage-regression: COULD NOT VERIFY (unknown package '$Package'; one of all, $($flavorsOf.Keys -join ', '))"
    exit 2
}
if ($Record -and [string]::IsNullOrWhiteSpace($Version)) {
    Write-Output 'check-coverage-regression: COULD NOT VERIFY (-Record needs -Version, the version being shipped)'
    exit 2
}

function Read-RepoText([string] $RelativePath) {
    $path = Join-Path $repoRoot $RelativePath
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "fact source missing: $RelativePath" }
    return [IO.File]::ReadAllText($path)
}

function Get-TomlVersion([string] $Key) {
    $m = [regex]::Match((Read-RepoText 'gradle/libs.versions.toml'), '(?m)^\s*' + [regex]::Escape($Key) + '\s*=\s*"(\d+)"')
    if (-not $m.Success) { throw "gradle/libs.versions.toml declares no $Key" }
    return [int]$m.Groups[1].Value
}

function Get-RequiredFeatures([string] $ManifestPath) {
    [xml] $xml = Read-RepoText $ManifestPath
    $ns = 'http://schemas.android.com/apk/res/android'
    $required = foreach ($f in @($xml.manifest.'uses-feature')) {
        if ($null -eq $f) { continue }
        $name = $f.GetAttribute('name', $ns)
        $req = $f.GetAttribute('required', $ns)
        if ($name -and $req -ne 'false') { $name }
    }
    return @($required | Sort-Object -Unique)
}

function Get-Abis([string] $GradlePath) {
    $text = Read-RepoText $GradlePath
    $m = [regex]::Match($text, 'abiFilters\s*(?:\+=|\.addAll\()?\s*(?:listOf|setOf)?\(?([^\r\n)]*)')
    if (-not $m.Success) { return @('all') }
    return @([regex]::Matches($m.Groups[1].Value, '"([^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
}

function Get-CandidateFacts([string] $Pkg, [string] $Flavor) {
    switch ("$Pkg/$Flavor") {
        'android/default' {
            return [ordered]@{
                minSdk           = Get-TomlVersion 'minSdkAndroid'
                requiredFeatures = @(Get-RequiredFeatures 'android/src/main/AndroidManifest.xml')
                abis             = @(Get-Abis 'android/build.gradle.kts')
            }
        }
        'wear/default' {
            [xml] $xml = Read-RepoText 'wear/src/main/AndroidManifest.xml'
            $ns = 'http://schemas.android.com/apk/res/android'
            $standalone = @($xml.manifest.application.'meta-data' | Where-Object {
                    $_ -and $_.GetAttribute('name', $ns) -eq 'com.google.android.wearable.standalone' }) |
                Select-Object -First 1
            return [ordered]@{
                minSdk           = Get-TomlVersion 'minSdkWear'
                requiredFeatures = @(Get-RequiredFeatures 'wear/src/main/AndroidManifest.xml')
                standalone       = [bool]($standalone -and $standalone.GetAttribute('value', $ns) -eq 'true')
            }
        }
        'desktop/x64' {
            $text = Read-RepoText 'desktop/build.gradle.kts'
            $archs = @([regex]::Matches($text, '-windows-(x64|arm64|x86)\.zip') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
            return [ordered]@{ architectures = $archs }
        }
        'desktop/msix' {
            [xml] $xml = Read-RepoText 'publishing/msix/AppxManifest.xml'
            $family = @($xml.Package.Dependencies.TargetDeviceFamily) | Where-Object { $_ -and $_.Name -eq 'Windows.Desktop' } | Select-Object -First 1
            if (-not $family) { throw 'publishing/msix/AppxManifest.xml declares no Windows.Desktop TargetDeviceFamily' }
            return [ordered]@{
                architectures     = @([string]$xml.Package.Identity.ProcessorArchitecture)
                windowsMinVersion = [string]$family.MinVersion
            }
        }
        'web/default' { return [ordered]@{} }
    }
    throw "no fact reader for $Pkg/$Flavor"
}

function Compare-Facts($Shipped, $Candidate) {
    $shrinks = [System.Collections.Generic.List[string]]::new()
    $names = @($Shipped.PSObject.Properties.Name)
    if ($names -contains 'minSdk' -and $Candidate.Contains('minSdk') -and [int]$Candidate.minSdk -gt [int]$Shipped.minSdk) {
        $shrinks.Add("minSdk raised $($Shipped.minSdk) -> $($Candidate.minSdk)")
    }
    if ($names -contains 'requiredFeatures' -and $Candidate.Contains('requiredFeatures')) {
        foreach ($f in @($Candidate.requiredFeatures | Where-Object { @($Shipped.requiredFeatures) -notcontains $_ })) {
            $shrinks.Add("new required feature $f")
        }
    }
    foreach ($listKey in 'abis', 'architectures') {
        if ($names -contains $listKey -and $Candidate.Contains($listKey) -and @($Candidate[$listKey]) -notcontains 'all') {
            foreach ($a in @($Shipped.$listKey | Where-Object { $_ -ne 'all' -and @($Candidate[$listKey]) -notcontains $_ })) {
                $shrinks.Add("$listKey lost $a")
            }
            if (@($Shipped.$listKey) -contains 'all') { $shrinks.Add("$listKey narrowed from all to $(@($Candidate[$listKey]) -join ',')") }
        }
    }
    if ($names -contains 'windowsMinVersion' -and $Candidate.Contains('windowsMinVersion') -and
        [version]$Candidate.windowsMinVersion -gt [version]$Shipped.windowsMinVersion) {
        $shrinks.Add("Windows MinVersion raised $($Shipped.windowsMinVersion) -> $($Candidate.windowsMinVersion)")
    }
    if ($names -contains 'standalone' -and $Candidate.Contains('standalone') -and $Shipped.standalone -and -not $Candidate.standalone) {
        $shrinks.Add('the watch app is no longer standalone')
    }
    return ,$shrinks
}

$console = $null
$consolePath = Join-Path $coverageDir 'console.json'
if (Test-Path -LiteralPath $consolePath -PathType Leaf) {
    try { $console = Get-Content -LiteralPath $consolePath -Raw | ConvertFrom-Json } catch {
        Write-Output "check-coverage-regression: COULD NOT VERIFY (publishing/coverage/console.json: $($_.Exception.Message))"
        exit 2
    }
}

# Store-console facts apply to the flavors a store distributes.
$storeFlavors = @('android/default', 'wear/default', 'desktop/msix')
$packages = if ($Package -eq 'all') { @($flavorsOf.Keys) } else { @($Package) }
$open = 0
$accepted = 0
$checked = 0
$toRecord = [System.Collections.Generic.List[object]]::new()
foreach ($pkg in $packages) {
    foreach ($flavor in $flavorsOf[$pkg]) {
        $checked++
        try { $candidate = Get-CandidateFacts $pkg $flavor } catch {
            Write-Output "check-coverage-regression: COULD NOT VERIFY ($pkg/$flavor $($_.Exception.Message))"
            exit 2
        }
        $consoleFacts = if ($console) { $console.$pkg } else { $null }
        foreach ($k in 'countries', 'ageRating') {
            if ($consoleFacts -and $null -ne $consoleFacts.$k) { $candidate[$k] = $consoleFacts.$k }
        }
        $baselinePath = Join-Path $coverageDir "$pkg-$flavor.json"
        $factsText = ($candidate | ConvertTo-Json -Compress -Depth 4)
        if (-not (Test-Path -LiteralPath $baselinePath -PathType Leaf)) {
            Write-Output "coverage $pkg/$flavor`: PASS (no shipped baseline yet; candidate $factsText)"
        } else {
            $shipped = Get-Content -LiteralPath $baselinePath -Raw | ConvertFrom-Json
            $shrinks = Compare-Facts $shipped.facts $candidate
            $shippedNames = @($shipped.facts.PSObject.Properties.Name)
            if ($shippedNames -contains 'countries' -and $candidate.Contains('countries') -and @($shipped.facts.countries) -notcontains 'all') {
                foreach ($c in @($shipped.facts.countries | Where-Object { @($candidate.countries) -notcontains $_ -and @($candidate.countries) -notcontains 'all' })) {
                    $shrinks.Add("country or region dropped: $c")
                }
            }
            if ($shippedNames -contains 'ageRating' -and $candidate.Contains('ageRating') -and [string]$candidate.ageRating -ne [string]$shipped.facts.ageRating) {
                $shrinks.Add("age rating changed $($shipped.facts.ageRating) -> $($candidate.ageRating)")
            }
            if ($shrinks.Count -eq 0) {
                Write-Output "coverage $pkg/$flavor`: PASS (against shipped $($shipped.version))"
            } elseif (-not [string]::IsNullOrWhiteSpace($AcceptRegression)) {
                $accepted += $shrinks.Count
                Write-Output "coverage $pkg/$flavor`: ACCEPTED against shipped $($shipped.version) - $($shrinks -join '; ') (owner decision: $AcceptRegression)"
            } else {
                $open += $shrinks.Count
                Write-Output "coverage $pkg/$flavor`: REGRESSION against shipped $($shipped.version) - $($shrinks -join '; ')"
            }
        }
        foreach ($k in 'countries', 'ageRating') {
            if (-not $candidate.Contains($k) -and $storeFlavors -contains "$pkg/$flavor") {
                Write-Output "coverage $pkg/$flavor`: MANUAL $k - confirm in the store console that it is not narrower than the last release"
            }
        }
        $toRecord.Add([ordered]@{ path = $baselinePath; package = $pkg; flavor = $flavor; facts = $candidate })
    }
}

if ($open -gt 0) {
    Write-Output "check-coverage-regression: FAIL ($open shrink(s) across $checked flavor(s); a release is blocked until the owner decides)"
    exit 1
}

if ($Record) {
    [void][IO.Directory]::CreateDirectory($coverageDir)
    foreach ($r in $toRecord) {
        $doc = [ordered]@{ schema = '1'; package = $r.package; flavor = $r.flavor; version = $Version.Trim(); facts = $r.facts }
        if ($accepted -gt 0) { $doc.acceptedRegression = $AcceptRegression }
        [IO.File]::WriteAllText($r.path, (($doc | ConvertTo-Json -Depth 5) + "`n"), [Text.UTF8Encoding]::new($false))
        Write-Output "coverage $($r.package)/$($r.flavor): baseline recorded for $($Version.Trim())"
    }
}

$suffix = if ($accepted -gt 0) { ", $accepted accepted by owner decision" } else { '' }
Write-Output "check-coverage-regression: PASS ($checked flavor(s)$suffix)"
exit 0
