#requires -Version 7.0
<#
.SYNOPSIS
    Declared unattended compile-only check across all KnC modules and KMP targets.

.DESCRIPTION
    Resolves ANDROID_HOME when unset in the shell environment and runs Gradle
    compile-only tasks across :core (JVM, JS, Android via consumers), :content,
    :android, :wear, :desktop, :web and :server using -Pknc.stableVersion=true.

    Exit codes:
      0  All modules compiled (or -DryRun printed the command).
      1  Gradle compilation failed or gradlew.bat was missing.
      2  Android SDK directory could not be resolved.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $DryRun
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$gradlew = Join-Path $repoRoot 'gradlew.bat'

if (-not (Test-Path -LiteralPath $gradlew)) {
    Write-Error "Missing Gradle wrapper: $gradlew" -ErrorAction Continue
    exit 1
}

$sdkDir = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
    Where-Object { $_ -and (Test-Path -LiteralPath $_) } |
    Select-Object -First 1

if (-not $sdkDir) {
    Write-Error 'Android SDK directory not found (checked ANDROID_HOME, ANDROID_SDK_ROOT, %LOCALAPPDATA%\Android\Sdk).' -ErrorAction Continue
    exit 2
}

$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir

$gradleArgs = @(
    ':core:compileKotlinJvm',
    ':core:compileTestKotlinJvm',
    ':core:compileKotlinJs',
    ':core:compileTestKotlinJs',
    ':content:compileKotlinJvm',
    ':content:compileTestKotlinJvm',
    ':content:compileKotlinJs',
    ':content:compileTestKotlinJs',
    ':content:jvmProcessResources',
    ':android:compileDebugKotlin',
    ':android:compileDebugUnitTestKotlin',
    ':wear:compileDebugKotlin',
    ':wear:compileDebugUnitTestKotlin',
    ':desktop:compileKotlin',
    ':desktop:compileTestKotlin',
    ':web:compileKotlinJs',
    ':web:compileTestKotlinJs',
    ':web:jsProcessResources',
    ':server:compileKotlin',
    ':server:compileTestKotlin',
    '-Pknc.stableVersion=true',
    '--no-daemon',
    '--stacktrace'
)

Write-Host "check-unattended-compile: ANDROID_HOME=$sdkDir"
Write-Host "check-unattended-compile: .\gradlew.bat $($gradleArgs -join ' ')"

if ($DryRun) {
    Write-Host 'check-unattended-compile: -DryRun - nothing ran.' -ForegroundColor Yellow
    exit 0
}

Push-Location $repoRoot
try {
    & $gradlew @gradleArgs
    $code = $LASTEXITCODE
} finally {
    Pop-Location
}

if ($code -ne 0) {
    Write-Error "check-unattended-compile: FAIL (exit $code)" -ErrorAction Continue
    exit 1
}

Write-Host 'check-unattended-compile: PASS - all 7 modules compiled, not tested.' -ForegroundColor Green
exit 0
