#requires -Version 7.0
<#
.SYNOPSIS
    Build and verify the KnC Windows x64 portable zip package.

.DESCRIPTION
    Resolves a single clock-derived stamp (or uses -Stamp), ensures a non-Oracle
    OpenJDK 21+ runtime is selected, builds :desktop:packageDesktopPortableZip,
    and verifies the packed zip and .sha256 sidecar via Assert-DesktopPortableZip.ps1.
    Deletes any zip and .sha256 that fail read-back verification.

    Exit codes:
      0  Portable zip built and verified.
      1  Build or verification failed.
      2  Required JDK or stamp could not be resolved.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Stamp = '',
    [string] $JdkHome = '',
    [string] $AppName = 'KnC',
    [string] $OutputDir = '',
    [switch] $SkipGradle
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
. (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')

function Resolve-NonOracleJdkHome([string] $Override) {
    $candidates = [System.Collections.Generic.List[string]]::new()
    if (-not [string]::IsNullOrWhiteSpace($Override)) {
        $candidates.Add($Override)
    } elseif (-not [string]::IsNullOrWhiteSpace($env:KNC_DESKTOP_JDK)) {
        $candidates.Add($env:KNC_DESKTOP_JDK)
    } else {
        $userJdks = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.jdks'
        if (Test-Path -LiteralPath $userJdks -PathType Container) {
            Get-ChildItem -LiteralPath $userJdks -Directory |
                Where-Object { $_.Name -like 'jbr-21*' } |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates.Add($_.FullName) }
            Get-ChildItem -LiteralPath $userJdks -Directory |
                Where-Object { $_.Name -like '*21*' -and $_.Name -notlike 'jbr-21*' } |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates.Add($_.FullName) }
        }
        foreach ($base in @('C:\Program Files\Eclipse Adoptium', 'C:\Program Files\Microsoft', 'C:\Program Files\Zulu')) {
            if (Test-Path -LiteralPath $base -PathType Container) {
                Get-ChildItem -LiteralPath $base -Directory |
                    Where-Object { $_.Name -like '*21*' } |
                    Sort-Object Name -Descending |
                    ForEach-Object { $candidates.Add($_.FullName) }
            }
        }
        if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
            $candidates.Add($env:JAVA_HOME)
        }
    }

    foreach ($cand in $candidates) {
        if (-not (Test-Path -LiteralPath $cand -PathType Container)) { continue }
        $release = Join-Path $cand 'release'
        $jpackage = Join-Path $cand 'bin\jpackage.exe'
        $jmods = Join-Path $cand 'jmods'
        if (-not (Test-Path -LiteralPath $release -PathType Leaf)) { continue }
        if (-not (Test-Path -LiteralPath $jpackage -PathType Leaf)) { continue }
        if (-not (Test-Path -LiteralPath $jmods -PathType Container)) { continue }
        $relText = Get-Content -LiteralPath $release -Raw -Encoding utf8
        $m = [regex]::Match($relText, '(?m)^IMPLEMENTOR\s*=\s*"?([^"\r\n]+)"?\s*$')
        if (-not $m.Success) { continue }
        $impl = $m.Groups[1].Value.Trim()
        if ([string]::IsNullOrWhiteSpace($impl) -or $impl -match 'Oracle') { continue }
        return (Resolve-Path -LiteralPath $cand).Path
    }
    return $null
}

try {
    $stampObj = Get-KncBuildVersionStamp -Instant $Stamp
} catch {
    Write-Error "build-desktop-portable: $($_.Exception.Message)" -ErrorAction Continue
    exit 2
}

$resolvedJdk = Resolve-NonOracleJdkHome -Override $JdkHome
if (-not $resolvedJdk) {
    Write-Error 'build-desktop-portable: No non-Oracle OpenJDK 21+ with jpackage.exe and jmods found. Pass -JdkHome or set KNC_DESKTOP_JDK.' -ErrorAction Continue
    exit 2
}

$zipName = "$AppName-$($stampObj.DesktopVersion)-windows-x64.zip"
$distDir = Join-Path $repoRoot 'desktop\build\distributions'
$builtZip = Join-Path $distDir $zipName

if (-not $SkipGradle) {
    $gradlew = Join-Path $repoRoot 'gradlew.bat'
    if (-not (Test-Path -LiteralPath $gradlew -PathType Leaf)) {
        Write-Error "build-desktop-portable: gradlew.bat not found at $gradlew" -ErrorAction Continue
        exit 1
    }
    # The addresses in About are links only once the public site answers (ABOUT-PAGE rule 5); identities.json records that.
    $identities = Get-Content -LiteralPath (Join-Path $repoRoot 'publishing\identities.json') -Raw | ConvertFrom-Json
    $gradleArgs = @(
        ':desktop:packageDesktopPortableZip',
        "-Pknc.stamp=$($stampObj.Instant)",
        "-Pknc.publicSurfacesLive=$(([bool]$identities.publicSurfacesLive).ToString().ToLowerInvariant())",
        "-Pknc.desktop.appName=$AppName",
        "-Pknc.desktop.jdk=$resolvedJdk",
        '--no-daemon',
        '--stacktrace'
    )
    Push-Location $repoRoot
    try {
        & $gradlew @gradleArgs
        if ($LASTEXITCODE -ne 0) {
            Write-Error "build-desktop-portable: Gradle packaging failed (exit $LASTEXITCODE)." -ErrorAction Continue
            exit 1
        }
    } finally {
        Pop-Location
    }
}

$targetZip = $builtZip
if (-not [string]::IsNullOrWhiteSpace($OutputDir)) {
    [void][System.IO.Directory]::CreateDirectory($OutputDir)
    $targetZip = Join-Path $OutputDir $zipName
    Copy-Item -LiteralPath $builtZip -Destination $targetZip -Force
    if (Test-Path -LiteralPath "$builtZip.sha256" -PathType Leaf) {
        Copy-Item -LiteralPath "$builtZip.sha256" -Destination "$targetZip.sha256" -Force
    }
}

$assertScript = Join-Path $PSScriptRoot 'Assert-DesktopPortableZip.ps1'
& $assertScript -ZipPath $targetZip -ExpectedVersion $stampObj.DesktopVersion -ExpectedPeVersion $stampObj.DesktopPeVersion -AppName $AppName
if ($LASTEXITCODE -ne 0) {
    Remove-Item -LiteralPath $targetZip -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath "$targetZip.sha256" -Force -ErrorAction SilentlyContinue
    Write-Error "build-desktop-portable: verification failed; removed $targetZip" -ErrorAction Continue
    exit 1
}

Write-Host "build-desktop-portable: PASS ($targetZip)"

# Last step: record the build in the local release ledger; a ledger failure never fails the build.
& (Join-Path $repoRoot 'scripts\release\record-build.ps1') -Package desktop -Kind test -Flavor x64 `
    -Version $stampObj.DesktopVersion -Artifact $targetZip -Note "peVersion=$($stampObj.DesktopPeVersion)"
exit 0
