#requires -Version 7.0
<#
.SYNOPSIS
    Fast tests for repeatable diagnostic bundle intake and shared redaction vectors.

.DESCRIPTION
    Verifies scripts/support/ingest-diagnostic-bundle.ps1 across both the strict default knc
    profile and the portable shared profile (DIAGNOSTIC-REPORT 0.16 section 8 A/B), including
    staged catalog reference artifacts, malformed/version negatives, path/size/redaction gates,
    and publishing/privacy/redaction-vectors.json coverage.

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
$refEnvPath = Join-Path $repoRoot 'publishing\privacy\reference\environment-sample.txt'
$refEnvelopePath = Join-Path $repoRoot 'publishing\privacy\reference\diagnostic-envelope.json'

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
function Invoke-Ingest([string] $BundlePath, [string] $OutDir, [string] $Profile = '', [hashtable] $ExtraArgs = @{}) {
    $global:LASTEXITCODE = $null
    $params = @{
        BundlePath = $BundlePath
        OutputDir  = $OutDir
    }
    if (-not [string]::IsNullOrWhiteSpace($Profile)) {
        $params.Profile = $Profile
    }
    foreach ($ek in $ExtraArgs.Keys) {
        $params[$ek] = $ExtraArgs[$ek]
    }
    $lines = @(& $ingestScript @params *>&1 | ForEach-Object { [string]$_ })
    return @{ Code = [int]$LASTEXITCODE; Lines = $lines; Text = ($lines -join "`n") }
}

$scratch = Join-Path $repoRoot 'temp\test-diagnostic-intake'
if (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force }
[void][IO.Directory]::CreateDirectory($scratch)

try {
    # 1. Verify redaction-vectors.json includes catalog structured-value vectors and path spellings
    $vectors = Get-Content -LiteralPath $vectorsPath -Raw -Encoding utf8 | ConvertFrom-Json
    $caseNames = @($vectors.cases | ForEach-Object { [string]$_.name })
    foreach ($requiredCase in @('catalog-json-access-pin', 'catalog-query-token', 'catalog-connection-password', 'windows-appdata-native', 'windows-appdata-json-escaped', 'windows-appdata-forward-slash', 'windows-appdata-file-uri-encoded')) {
        Assert-True ($requiredCase -in $caseNames) "redaction-vectors.json missing '$requiredCase'"
    }

    Assert-True (Test-Path -LiteralPath $refEnvPath -PathType Leaf) 'Missing staged catalog reference environment-sample.txt'
    Assert-True (Test-Path -LiteralPath $refEnvelopePath -PathType Leaf) 'Missing staged catalog reference diagnostic-envelope.json'
    $refEnvText = [IO.File]::ReadAllText($refEnvPath, [Text.Encoding]::UTF8)
    $refEnvelopeText = [IO.File]::ReadAllText($refEnvelopePath, [Text.Encoding]::UTF8)
    Assert-True ($refEnvText -notmatch '(?m)^schema_version=') 'Staged environment-sample.txt must omit schema_version'

    $cleanEnv = @(
        'schema_version=1',
        'app_version=26.1204.0350',
        'app_edition=desktop-windows-x64',
        'rules_version=1',
        'content_version=1'
    ) -join "`n"
    $cleanEnvelope = '{"schemaVersion":1,"app":{"id":"SZA.KnC","version":"26.1204.0350"}}'
    $cleanLog = "Save path <APP_DATA>\knc-desktop.properties token=[REDACTED]`n[Diag] LOG TRUNCATED | dropped_middle_bytes=12 | kept_head_bytes=10 | kept_tail_bytes=10"

    # 2. Clean KnC bundle passes default (knc) profile and shared profile
    $cleanZip = Join-Path $scratch 'KnC-logs-26.1204.0350-20261204-035000.zip'
    New-ZipFromMap $cleanZip @{
        'environment.txt'          = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
        'desktop-session.log'      = $cleanLog
    }
    $cleanRes = Invoke-Ingest $cleanZip (Join-Path $scratch 'out-clean-knc')
    Assert-True ($cleanRes.Code -eq 0) "Clean KnC bundle must pass default knc intake (got $($cleanRes.Code): $($cleanRes.Lines -join ' | '))"
    Assert-True ($cleanRes.Text -match 'profile=knc') 'Default intake output must report profile=knc'

    $cleanSharedRes = Invoke-Ingest $cleanZip (Join-Path $scratch 'out-clean-shared') 'shared'
    Assert-True ($cleanSharedRes.Code -eq 0) "Clean KnC bundle must pass shared intake (got $($cleanSharedRes.Code): $($cleanSharedRes.Lines -join ' | '))"
    Assert-True ($cleanSharedRes.Text -match 'profile=shared') 'Shared intake output must report profile=shared'

    # 3. KnC profile strictness preserved
    $kncNoEnvZip = Join-Path $scratch 'knc-no-envelope.zip'
    New-ZipFromMap $kncNoEnvZip @{
        'environment.txt'     = $cleanEnv
        'desktop-session.log' = $cleanLog
    }
    $res = Invoke-Ingest $kncNoEnvZip (Join-Path $scratch 'out-knc-no-env')
    Assert-True ($res.Code -eq 1) 'knc profile must reject bundle missing diagnostic-envelope.json'

    $refOnlyZip = Join-Path $scratch 'StreamsPlayer-logs-20260924-120000.zip'
    New-ZipFromMap $refOnlyZip @{
        'environment.txt' = $refEnvText
        'session.log'     = 'Started StreamsPlayer cleanly.'
    }
    $res = Invoke-Ingest $refOnlyZip (Join-Path $scratch 'out-knc-ref-only')
    Assert-True ($res.Code -eq 1) 'knc profile must reject staged environment-sample.txt without envelope/KnC keys'

    $refBothZip = Join-Path $scratch 'StreamsPlayer-logs-dual-20260924-120000.zip'
    New-ZipFromMap $refBothZip @{
        'environment.txt'          = $refEnvText
        'diagnostic-envelope.json' = $refEnvelopeText
        'session.log'              = 'Started StreamsPlayer cleanly.'
    }
    $res = Invoke-Ingest $refBothZip (Join-Path $scratch 'out-knc-ref-both')
    Assert-True ($res.Code -eq 1) 'knc profile must reject staged environment-sample.txt missing schema_version/KnC keys'

    $kncV2Zip = Join-Path $scratch 'knc-v2.zip'
    New-ZipFromMap $kncV2Zip @{
        'environment.txt'          = ($cleanEnv -replace 'schema_version=1', 'schema_version=2')
        'diagnostic-envelope.json' = $cleanEnvelope
    }
    $res = Invoke-Ingest $kncV2Zip (Join-Path $scratch 'out-knc-v2')
    Assert-True ($res.Code -eq 1) 'knc profile must reject schema_version=2'

    foreach ($badEnvelope in @('{"schemaVersion":1.4}', '{"schemaVersion":"1"}')) {
        $badEnvZip = Join-Path $scratch 'knc-bad-envelope.zip'
        New-ZipFromMap $badEnvZip @{
            'environment.txt'          = $cleanEnv
            'diagnostic-envelope.json' = $badEnvelope
        }
        $res = Invoke-Ingest $badEnvZip (Join-Path $scratch 'out-knc-bad-env')
        Assert-True ($res.Code -eq 1) "knc profile must reject envelope $badEnvelope"
    }

    # 4. Shared profile accepts staged catalog reference input (with and without envelope) and environment.json
    $sharedRefOnly = Invoke-Ingest $refOnlyZip (Join-Path $scratch 'out-shared-ref-only') 'shared'
    Assert-True ($sharedRefOnly.Code -eq 0) "shared profile must accept staged environment-sample.txt only (got $($sharedRefOnly.Code): $($sharedRefOnly.Lines -join ' | '))"
    Assert-True ($sharedRefOnly.Text -match 'profile=shared schema=1\(default\).*version=26\.0924\.1200 envelope=absent') 'shared env-only output must report schema=1(default), version=26.0924.1200, envelope=absent'

    $sharedRefBoth = Invoke-Ingest $refBothZip (Join-Path $scratch 'out-shared-ref-both') 'shared'
    Assert-True ($sharedRefBoth.Code -eq 0) "shared profile must accept staged reference dual-carrier bundle (got $($sharedRefBoth.Code): $($sharedRefBoth.Lines -join ' | '))"
    Assert-True ($sharedRefBoth.Text -match 'profile=shared schema=1\(default\) app=desktop-net10-win-x64 version=26\.0924\.1200 envelope=present') 'shared dual-carrier output must report desktop-net10-win-x64 and envelope=present'

    $sharedExplicitZip = Join-Path $scratch 'portable-explicit-v1.zip'
    New-ZipFromMap $sharedExplicitZip @{
        'environment.txt' = "schema_version=1`napp_version=26.1213.0900`ncustom_metric=42"
        'app.log'         = 'OK'
    }
    $sharedExplicit = Invoke-Ingest $sharedExplicitZip (Join-Path $scratch 'out-shared-explicit') 'shared'
    Assert-True ($sharedExplicit.Code -eq 0) "shared profile must accept explicit schema_version=1 without envelope (got $($sharedExplicit.Code): $($sharedExplicit.Lines -join ' | '))"
    Assert-True ($sharedExplicit.Text -match 'schema=1 .*envelope=absent') 'shared explicit v1 output must report schema=1 and envelope=absent'

    $sharedEnvJsonZip = Join-Path $scratch 'portable-env-json.zip'
    New-ZipFromMap $sharedEnvJsonZip @{
        'environment.json' = '{"app":{"id":"filedo","version":"26.1213.0900","edition":"windows-x64"}}'
        'app.log'          = 'OK'
    }
    $sharedEnvJson = Invoke-Ingest $sharedEnvJsonZip (Join-Path $scratch 'out-shared-env-json') 'shared'
    Assert-True ($sharedEnvJson.Code -eq 0) "shared profile must accept environment.json without schemaVersion (got $($sharedEnvJson.Code): $($sharedEnvJson.Lines -join ' | '))"

    # 5. Malformed and version negatives in shared profile
    $idx = 0
    foreach ($badVersionLine in @('schema_version=2', 'schema_version=0', 'schema_version=1.0', 'schema_version=abc', 'schema_version=')) {
        $idx++
        $z = Join-Path $scratch "shared-bad-ver-$idx.zip"
        New-ZipFromMap $z @{
            'environment.txt' = "$badVersionLine`napp_version=26.1213.0900"
            'app.log'         = 'OK'
        }
        $r = Invoke-Ingest $z (Join-Path $scratch "out-shared-bad-ver-$idx") 'shared'
        Assert-True ($r.Code -eq 1) "shared profile must reject environment.txt with '$badVersionLine'"
    }

    $colonZip = Join-Path $scratch 'shared-colon-env.zip'
    New-ZipFromMap $colonZip @{
        'environment.txt' = "app_version: 26.1213.0900"
        'app.log'         = 'OK'
    }
    $r = Invoke-Ingest $colonZip (Join-Path $scratch 'out-shared-colon') 'shared'
    Assert-True ($r.Code -eq 1) 'shared profile must reject key: value syntax in environment.txt'

    $noEnvZip = Join-Path $scratch 'shared-no-env.zip'
    New-ZipFromMap $noEnvZip @{ 'app.log' = 'OK' }
    $r = Invoke-Ingest $noEnvZip (Join-Path $scratch 'out-shared-no-env') 'shared'
    Assert-True ($r.Code -eq 1) 'shared profile must reject archive with no environment summary'

    foreach ($badOptEnv in @('{broken', '{"schemaVersion":2}', '{"schemaVersion":1.4}', '{"schemaVersion":"1"}', '{"schemaVersion":true}', '{"app":{"id":"x"}}')) {
        $idx++
        $z = Join-Path $scratch "shared-bad-opt-env-$idx.zip"
        New-ZipFromMap $z @{
            'environment.txt'          = $refEnvText
            'diagnostic-envelope.json' = $badOptEnv
            'app.log'                  = 'OK'
        }
        $r = Invoke-Ingest $z (Join-Path $scratch "out-shared-bad-opt-$idx") 'shared'
        Assert-True ($r.Code -eq 1) "shared profile must reject invalid optional diagnostic-envelope.json: $badOptEnv"
    }

    # 6. Path, size, and redaction gates remain undiluted in both profiles
    $leakZip = Join-Path $scratch 'leak-knc.zip'
    New-ZipFromMap $leakZip @{
        'environment.txt'          = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
        'desktop-session.log'      = 'Failed C:\Users\Alice\AppData\Roaming\KnC accessPin="4821"'
    }
    $leakRes = Invoke-Ingest $leakZip (Join-Path $scratch 'out-leak-knc')
    Assert-True ($leakRes.Code -eq 1) 'knc profile must fail unredacted leak bundle (exit 1)'

    $sharedLeakZip = Join-Path $scratch 'leak-shared.zip'
    New-ZipFromMap $sharedLeakZip @{
        'environment.txt' = $refEnvText
        'session.log'     = 'Failed C:\Users\Alice\AppData\Roaming\StreamsPlayer accessPin="4821"'
    }
    $sharedLeakRes = Invoke-Ingest $sharedLeakZip (Join-Path $scratch 'out-leak-shared') 'shared'
    Assert-True ($sharedLeakRes.Code -eq 1) 'shared profile must fail unredacted leak bundle (exit 1)'

    $slipZip = Join-Path $scratch 'zipslip.zip'
    New-ZipFromMap $slipZip @{
        '../escape.txt'            = 'hostile'
        'environment.txt'          = $cleanEnv
        'diagnostic-envelope.json' = $cleanEnvelope
    }
    $slipRes = Invoke-Ingest $slipZip (Join-Path $scratch 'out-slip-knc')
    Assert-True ($slipRes.Code -eq 1) 'knc profile must reject ZipSlip traversal archive (exit 1)'

    $sharedSlipZip = Join-Path $scratch 'zipslip-shared.zip'
    New-ZipFromMap $sharedSlipZip @{
        '../escape.txt'   = 'hostile'
        'environment.txt' = $refEnvText
    }
    $sharedSlipRes = Invoke-Ingest $sharedSlipZip (Join-Path $scratch 'out-slip-shared') 'shared'
    Assert-True ($sharedSlipRes.Code -eq 1) 'shared profile must reject ZipSlip traversal archive (exit 1)'

    $capArchiveRes = Invoke-Ingest $refOnlyZip (Join-Path $scratch 'out-cap-archive') 'shared' @{ MaxArchiveBytes = 64 }
    Assert-True ($capArchiveRes.Code -eq 1) 'shared profile must enforce MaxArchiveBytes'

    $capEntriesRes = Invoke-Ingest $refOnlyZip (Join-Path $scratch 'out-cap-entries') 'shared' @{ MaxEntries = 1 }
    Assert-True ($capEntriesRes.Code -eq 1) 'shared profile must enforce MaxEntries'

    $capUnpackedRes = Invoke-Ingest $refOnlyZip (Join-Path $scratch 'out-cap-unpacked') 'shared' @{ MaxUnpackedBytes = 32 }
    Assert-True ($capUnpackedRes.Code -eq 1) 'shared profile must enforce MaxUnpackedBytes'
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

Write-Output 'test-diagnostic-intake: PASS (vectors, knc strict profile, shared catalog reference intake, malformed/version negatives, path/size/redaction gates)'
exit 0
