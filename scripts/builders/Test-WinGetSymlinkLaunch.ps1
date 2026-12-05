#requires -Version 7.0
<#
.SYNOPSIS
    Verify whether the KnC jpackage launcher runs through a WinGet-style symlink.

.DESCRIPTION
    CHANNEL_MATRIX winget portable rule: WinGet launches portable packages via a
    symlink in %LOCALAPPDATA%\Microsoft\WinGet\Links. jpackage's WinLauncher derives
    app\ and runtime\ paths from the process path, so this probe creates a temporary
    symlink to <AppImageDir>\<ExeName>, executes `--version` through the symlink,
    and reports PASS, FAIL, or COULD NOT VERIFY (if symlink creation is blocked).

    Exit codes:
      0  Launcher started through the symlink and exited 0.
      1  Launcher failed when invoked through the symlink.
      2  Inputs missing or symlink creation denied on this machine.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)]
    [string] $AppImageDir,
    [string] $ExeName = 'KnC.exe',
    [string] $ExpectedVersion = '',
    [string] $WorkDir = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$targetExe = Join-Path $AppImageDir $ExeName
if (-not (Test-Path -LiteralPath $targetExe -PathType Leaf)) {
    Write-Host "winget-symlink: COULD NOT VERIFY (launcher not found: $targetExe)"
    exit 2
}

if ([string]::IsNullOrWhiteSpace($WorkDir)) {
    $WorkDir = Join-Path $repoRoot 'temp\winget-symlink-test'
}
if (Test-Path -LiteralPath $WorkDir) {
    Remove-Item -LiteralPath $WorkDir -Recurse -Force
}
[void][System.IO.Directory]::CreateDirectory($WorkDir)

$linkPath = Join-Path $WorkDir $ExeName
try {
    try {
        $null = New-Item -ItemType SymbolicLink -Path $linkPath -Target (Resolve-Path -LiteralPath $targetExe).Path -ErrorAction Stop
    } catch {
        Write-Host "winget-symlink: COULD NOT VERIFY (symlink creation failed; enable Developer Mode or run elevated: $($_.Exception.Message))"
        exit 2
    }

    $psi = [System.Diagnostics.ProcessStartInfo]::new($linkPath)
    $psi.ArgumentList.Add('--version')
    $psi.WorkingDirectory = $WorkDir
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $stdout = $proc.StandardOutput.ReadToEnd().Trim()
    $stderr = $proc.StandardError.ReadToEnd().Trim()
    $proc.WaitForExit()

    if ($proc.ExitCode -ne 0) {
        Write-Host "winget-symlink: FAIL (exit $($proc.ExitCode), stderr='$stderr', stdout='$stdout')"
        exit 1
    }
    if ($ExpectedVersion -and -not $stdout.Contains($ExpectedVersion, [System.StringComparison]::Ordinal)) {
        Write-Host "winget-symlink: FAIL (stdout '$stdout' did not contain expected version '$ExpectedVersion')"
        exit 1
    }
    Write-Host "winget-symlink: PASS ($stdout)"
    exit 0
} finally {
    if (Test-Path -LiteralPath $WorkDir) {
        Remove-Item -LiteralPath $WorkDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
