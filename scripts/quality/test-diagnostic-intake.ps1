#requires -Version 7.0
<#
.SYNOPSIS
    Fast tests for repeatable diagnostic bundle intake and shared redaction vectors.

.DESCRIPTION
    Verifies scripts/support/ingest-diagnostic-bundle.ps1 on a clean synthetic bundle,
    on an unredacted leak bundle, on a ZipSlip traversal bundle, and verifies
    publishing/privacy/redaction-vectors.json coverage against DIAGNOSTIC-REPORT 0.16.

    Exit codes:
      0  All diagnostic intake and vector assertions passed.
      1  One or more assertions failed.
      2  Harness error.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-diagnostic-intake: COULD NOT VERIFY (test harness error)'
    exit 2
}

Write-Output 'subject = KnC repeatable diagnostic intake and redaction vectors'

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$ingestScript = Join-Path $repoRoot 'scripts\support\ingest-diagnostic-bundle.ps1'
$vectorsPath = Join-Path $repoRoot 'publishing\privacy\redaction-vectors.json'

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$failures = [System.Collections.Generic.List[string]]::new()
function Assert-True([bool] $Condition, [string] $Message) {
    if (-not $Condition) { $failures.Add($Message) }
}
function New-ZipFromMap([string] $ZipPath, [hashtable] $Entries) {
    if (Test-Path -LiteralPath $ZipPath) { Remove-Item -LiteralPath $ZipPath -Force }
    $zip = [IO.Compression.ZipFile]::Open($ZipPath, [IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($k in $Entries.Keys) {
            $entry = $zip.CreateEntry([string]$k)
            $writer = [IO.StreamWriter]::new($entry.Open(), [Text.UTF8Encoding]::new($false))
            try { $writer.Write([string]$Entries[$k]) } finally { $writer.Dispose() }
        }
    } finally {
        $zip.Dispose()
    }
}
function Invoke-Ingest([string] $BundlePath, [string] $OutDir) {
    $global:LASTEXITCODE = $null
    $lines = @(& $ingestScript -BundlePath $BundlePath -OutputDir $OutDir *>&1 | ForEach-Object { [string]$_ })
    return @{ Code = [int]$LASTEXITCODE; Lines = $lines }
}

$scratch = Join-Path $repoRoot 'temp\KNCGAM-0013\intake-tests'
if (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force }
[void][IO.Directory]::CreateDirectory($scratch)

try {
    # 1. Verify redaction-vectors.json includes catalog structured-value vectors and path spellings
    $vectors = Get-Content -LiteralPath $vectorsPath -Raw -Encoding utf8 | ConvertFrom-Json
    $caseNames = @($vectors.cases | ForEach-Object { [string]$_.name })
    foreach ($requiredCase in @('catalog-json-access-pin', 'catalog-query-token', 'catalog-connection-password', 'windows-appdata-native', 'windows-appdata-json-escaped', 'windows-appdata-forward-slash', 'windows-appdata-file-uri-encoded')) {
        Assert-True ($requiredCase -in $caseNames) "redaction-vectors.json missing '$requiredCase'"
    }

    $cleanEnv = @(
        'schema_version=1',
        'app_version=26.1204.0350',
        'app_edition=desktop-windows-x64',
        'rules_version=1',
        'content_version=1'
    ) -join "`n"
    $cleanEnvelope = '{"schemaVersion":1,"app":{"id":"SZA.KnC","version":"26.1204.0350"}}'

    # 2. Clean redacted bundle passes intake
    $cleanZip = Join-Path $scratch 'KnC-logs-26.1204.0350-20261204-035000.zip'
    New-ZipFromMap $cleanZip @{
        'environment.txt' = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
        'desktop-session.log' = "Save path <APP_DATA>\knc-desktop.properties token=[REDACTED]`n[Diag] LOG TRUNCATED | dropped_middle_bytes=12 | kept_head_bytes=10 | kept_tail_bytes=10"
    }
    $cleanRes = Invoke-Ingest $cleanZip (Join-Path $scratch 'out-clean')
    Assert-True ($cleanRes.Code -eq 0) "Clean synthetic bundle must pass intake (got $($cleanRes.Code): $($cleanRes.Lines -join ' | '))"

    # 3. Unredacted leak fails intake
    $leakZip = Join-Path $scratch 'leak.zip'
    New-ZipFromMap $leakZip @{
        'environment.txt' = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
        'desktop-session.log' = 'Failed C:\Users\Alice\AppData\Roaming\KnC accessPin="4821"'
    }
    $leakRes = Invoke-Ingest $leakZip (Join-Path $scratch 'out-leak')
    Assert-True ($leakRes.Code -eq 1) 'Unredacted leak bundle must fail intake (exit 1)'

    # 4. ZipSlip path traversal fails intake
    $slipZip = Join-Path $scratch 'zipslip.zip'
    New-ZipFromMap $slipZip @{
        '../escape.txt' = 'hostile'
        'environment.txt' = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
    }
    $slipRes = Invoke-Ingest $slipZip (Join-Path $scratch 'out-slip')
    Assert-True ($slipRes.Code -eq 1) 'ZipSlip traversal archive must fail intake (exit 1)'
} finally {
    if (Test-Path -LiteralPath $scratch) {
        Remove-Item -LiteralPath $scratch -Recurse -Force -ErrorAction SilentlyContinue
    }
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "test-diagnostic-intake: FAIL ($($failures.Count) assertions)"
    exit 1
}

Write-Output 'test-diagnostic-intake: PASS (vectors, clean intake, leak refusal, ZipSlip refusal)'
exit 0
