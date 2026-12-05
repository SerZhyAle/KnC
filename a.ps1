#requires -Version 7.0
<#
.SYNOPSIS
    KnC single contributor launcher.

.DESCRIPTION
    Drives fast quality checks, compilation, unit tests, distributable packaging,
    and version-stamp inspection from one entry point.

.PARAMETER Command
    Command name:
      help         Show usage and commands.
      check        Run the registered fast source checks.
      compliance   Run the local canonical public-contents, compliance (-CheckTaskFlow), and document corpus checks (<= 5 s).
      test-gates   Run the engineering-discipline gate fixture self-tests (<= 5 s).
      compile      Compile all six modules and all KMP targets.
      test         Run and verify the core and content parity suites and the Android, Wear, desktop and web client unit suites (release tier).
      dist-android Package the Android debug APK (:android:assembleDebug) and record it in the release ledger.
      dist-wear    Package the Wear OS debug APK (:wear:assembleDebug) and record it in the release ledger.
      dist-desktop Package and verify the Windows portable zip (scripts/builders/build-desktop-portable.ps1).
      dist-web     Package the Web Kotlin/JS distribution (:web:jsBrowserDistribution) and record it in the release ledger.
      dist-all     Package all four platform distributables in one Gradle run from one pinned instant and record each.
      coverage     Run the coverage-regression gate for -Edition (default: every package) against the last shipped reach.
      release-dry-run  Walk the release operation for -Edition without tagging, pushing or uploading anything.
      port-drift   Run the read-only PORT-LEDGER drift check against fms-a.
      stamp        Print clock-derived versions for the current or -Instant yyMMddHHmm.

.PARAMETER Instant
    Optional 10-digit yyMMddHHmm instant passed to the 'stamp' and 'release-dry-run' commands.

.PARAMETER Edition
    android, wear, desktop or web, for the 'coverage' and 'release-dry-run' commands.

.PARAMETER SourceRoot
    Optional upstream source root override passed to the 'port-drift' command.

.PARAMETER NoHarness
    Explicitly select a standalone invocation for CI. The launcher always uses repository scripts.

    Exit codes:
      0  Command succeeded.
      1  Command or check failed.
      2  Check could not verify, or Android SDK is missing for a Gradle command.
      3  An advisory finding was reported by a check.
    release-dry-run: 0 ready, 1 the real release would stop on a listed step, 2 could not run.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Position = 0)]
    [ValidateSet('help', 'check', 'compliance', 'test-gates', 'compile', 'test', 'dist-android', 'dist-wear', 'dist-desktop', 'dist-web', 'dist-all', 'port-drift', 'stamp', 'coverage', 'release-dry-run')]
    [string] $Command = 'help',
    [string] $Instant = '',
    [string] $Edition = '',
    [string] $SourceRoot = '',
    [switch] $NoHarness
)

$ErrorActionPreference = 'Stop'
$repoRoot = $PSScriptRoot

function Initialize-AndroidSdkEnv {
    $sdkDir = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
        Where-Object { $_ -and (Test-Path -LiteralPath $_) } |
        Select-Object -First 1
    if (-not $sdkDir) {
        Write-Error 'Android SDK directory not found (checked ANDROID_HOME, ANDROID_SDK_ROOT, %LOCALAPPDATA%\Android\Sdk).' -ErrorAction Continue
        exit 2
    }
    $env:ANDROID_HOME = $sdkDir
    $env:ANDROID_SDK_ROOT = $sdkDir
}

function Invoke-GradleTasks {
    param([string[]] $Tasks)
    Initialize-AndroidSdkEnv
    $gradlew = Join-Path $repoRoot 'gradlew.bat'
    Push-Location $repoRoot
    try {
        # Out-Host keeps Gradle's output off the function's return value, so the caller gets the exit code alone.
        & $gradlew @Tasks --stacktrace | Out-Host
        return $LASTEXITCODE
    } finally {
        Pop-Location
    }
}

# Builds distributables from one pinned instant (PACKAGE-VERSIONING P4) and, after a successful build,
# records each package in the local release ledger (scripts/release/record-build.ps1 never fails a build).
function Invoke-GradleDist {
    param([string[]] $Tasks, [string[]] $Packages)
    . (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')
    $stamp = Get-KncBuildVersionStamp
    $code = Invoke-GradleTasks -Tasks (@($Tasks) + "-Pknc.stamp=$($stamp.Instant)")
    if ($code -ne 0) { return $code }
    $recorder = Join-Path $repoRoot 'scripts\release\record-build.ps1'
    foreach ($package in $Packages) {
        $record = switch ($package) {
            'android' { @{ Kind = 'debug'; Version = $stamp.AndroidVersionName; Note = "versionCode=$($stamp.AndroidVersionCode)"; Artifact = 'android/build/outputs/apk/debug/android-debug.apk' } }
            'wear' { @{ Kind = 'debug'; Version = $stamp.AndroidVersionName; Note = "versionCode=$($stamp.WearVersionCode)"; Artifact = 'wear/build/outputs/apk/debug/wear-debug.apk' } }
            'desktop' { @{ Kind = 'test'; Flavor = 'x64'; Version = $stamp.DesktopVersion; Note = "peVersion=$($stamp.DesktopPeVersion)"; Artifact = "desktop/build/distributions/KnC-$($stamp.DesktopVersion)-windows-x64.zip" } }
            'web' { @{ Kind = 'test'; Version = $stamp.WebVersion; Note = ''; Artifact = 'web/build/dist/js/productionExecutable/web.js' } }
        }
        $record.Package = $package
        & $recorder @record | Out-Host
    }
    return $code
}

switch ($Command) {
    'help' {
        Get-Help $PSCommandPath -Detailed
        exit 0
    }
    'stamp' {
        & (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1') -Instant $Instant
        exit $LASTEXITCODE
    }
    'check' {
        & (Join-Path $repoRoot 'scripts/post-change.ps1') -NoHarness:$NoHarness
        exit $LASTEXITCODE
    }
    'compliance' {
        & (Join-Path $repoRoot 'scripts/quality/canon/check-canon-compliance.ps1') -NoHarness:$NoHarness
        exit $LASTEXITCODE
    }
    'test-gates' {
        & (Join-Path $repoRoot 'scripts/quality/engineering-gates/test-engineering-gates.ps1')
        exit $LASTEXITCODE
    }
    'compile' {
        & (Join-Path $repoRoot 'scripts\builders\check-unattended-compile.ps1')
        exit $LASTEXITCODE
    }
    'test' {
        & (Join-Path $repoRoot 'scripts/quality/run-parity-tests.ps1')
        exit $LASTEXITCODE
    }
    'dist-android' {
        exit (Invoke-GradleDist -Tasks @(':android:assembleDebug') -Packages @('android'))
    }
    'dist-wear' {
        exit (Invoke-GradleDist -Tasks @(':wear:assembleDebug') -Packages @('wear'))
    }
    'dist-desktop' {
        & (Join-Path $repoRoot 'scripts\builders\build-desktop-portable.ps1')
        exit $LASTEXITCODE
    }
    'dist-web' {
        exit (Invoke-GradleDist -Tasks @(':web:jsBrowserDistribution') -Packages @('web'))
    }
    'dist-all' {
        exit (Invoke-GradleDist -Tasks @(':android:assembleDebug', ':wear:assembleDebug', ':desktop:packageDesktopPortableZip', ':web:jsBrowserDistribution') -Packages @('android', 'wear', 'desktop', 'web'))
    }
    'coverage' {
        $coverageArgs = @{ Package = $(if ([string]::IsNullOrWhiteSpace($Edition)) { 'all' } else { $Edition }) }
        & (Join-Path $repoRoot 'scripts\release\check-coverage-regression.ps1') @coverageArgs
        exit $LASTEXITCODE
    }
    'release-dry-run' {
        & (Join-Path $repoRoot 'scripts\release\release-dry-run.ps1') -Edition $Edition -Instant $Instant
        exit $LASTEXITCODE
    }
    'port-drift' {
        $driftArgs = @{}
        if (-not [string]::IsNullOrWhiteSpace($SourceRoot)) { $driftArgs.SourceRoot = $SourceRoot }
        & (Join-Path $repoRoot 'scripts\port-ledger\check-port-drift.ps1') @driftArgs
        exit $LASTEXITCODE
    }
}
