#requires -Version 7.0
<#
    Runs all registered KMP parity suites and the Android, Wear, desktop, web and
    server unit suites at the release tier.
    Exit 0: fresh proof of all suites. Exit 1: a test failed.
    Exit 2: a tool, input or required test result was unavailable.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
trap {
    Write-Output $_.Exception.Message
    Write-Output 'parity tests: COULD NOT VERIFY (Gradle test invocation)'
    exit 2
}
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$profiles = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot 'checks.jsonl') |
    ForEach-Object { ConvertFrom-Json -InputObject $_ -AsHashtable } |
    Where-Object file -eq 'run-parity-tests.ps1')
$required = @(
    foreach ($module in 'core', 'content') {
        foreach ($target in 'jvmTest', 'testAndroidHostTest', 'jsBrowserTest') {
            ":${module}:$target"
        }
    }
    ':android:testDebugUnitTest'
    ':wear:testDebugUnitTest'
    ':desktop:test'
    ':web:jsBrowserTest'
    ':server:test'
)
if ($profiles.Count -ne 1 -or $profiles[0].class -ne 'release' -or $profiles[0].tier -ne 'release' -or
    @($profiles[0].tasks).Count -ne $required.Count -or (Compare-Object $required @($profiles[0].tasks))) {
    throw "The release-tier test registration does not cover all $($required.Count) test groups."
}

$sdkDirs = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
if ($env:LOCALAPPDATA) { $sdkDirs += Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$sdkDir = $sdkDirs | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Container) } | Select-Object -First 1
if (-not $sdkDir) { throw 'Set ANDROID_HOME or ANDROID_SDK_ROOT to the Android SDK before running parity.' }
$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir

$tasks = [string[]]$profiles[0].tasks
$gradleArgs = $tasks + @('-Pknc.stableVersion=true', '--rerun-tasks', '--no-build-cache', '--continue', '--stacktrace')
$lockPath = Join-Path $repoRoot 'build/knc-parity.lock'
$null = [IO.Directory]::CreateDirectory((Split-Path -Parent $lockPath))
$lock = [IO.File]::Open($lockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::Write, [IO.FileShare]::None)
try {
    Push-Location $repoRoot
    try {
        Write-Output 'subject = KnC core and content (JVM, Android host, JS browser); Android, Wear, desktop, web and server unit suites'
        $startedUtc = [DateTime]::UtcNow
        if ($IsWindows) {
            & (Join-Path $repoRoot 'gradlew.bat') @gradleArgs
        } else {
            & sh (Join-Path $repoRoot 'gradlew') @gradleArgs
        }
        $gradleCode = $LASTEXITCODE
    } finally {
        Pop-Location
    }
    & (Join-Path $PSScriptRoot 'verify-test-results.ps1') -RepoRoot $repoRoot -Tasks $tasks -StartedUtc $startedUtc -GradleCode $gradleCode
    $result = $LASTEXITCODE
} finally {
    $lock.Dispose()
}
exit $result
