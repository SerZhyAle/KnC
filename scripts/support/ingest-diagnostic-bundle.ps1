#requires -Version 7.0
<#
.SYNOPSIS
    Repeatable support intake and redaction verification for KnC diagnostic ZIP bundles.

.DESCRIPTION
    Applies SECURITY_AND_PRIVACY s9 untrusted-input bounds (max archive bytes, entry cap,
    path-traversal refusal, unpacked byte cap), extracts into a scratch directory, verifies
    environment.txt and diagnostic-envelope.json schema fields, and fails if any extracted
    file leaks unredacted credentials, private keys or personal profile paths.

    Exit codes:
      0  Archive is structurally safe, schema-valid and clean of unredacted leaks.
      1  Contract, safety or redaction violation detected.
      2  Invalid invocation or missing input file.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)]
    [string] $BundlePath,
    [string] $OutputDir = '',
    [int] $MaxArchiveBytes = 10485760,
    [int] $MaxEntries = 64,
    [int] $MaxUnpackedBytes = 33554432
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $BundlePath -PathType Leaf)) {
    Write-Output "ingest-diagnostic-bundle: COULD NOT VERIFY (bundle not found: $BundlePath)"
    exit 2
}

$archiveInfo = Get-Item -LiteralPath $BundlePath
if ($archiveInfo.Length -le 0 -or $archiveInfo.Length -gt $MaxArchiveBytes) {
    Write-Output "ingest-diagnostic-bundle: FAIL (archive size $($archiveInfo.Length) outside 1..$MaxArchiveBytes bytes)"
    exit 1
}

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $stem = [IO.Path]::GetFileNameWithoutExtension($archiveInfo.Name)
    $OutputDir = Join-Path $repoRoot "temp\support-intake\$stem"
}
if (Test-Path -LiteralPath $OutputDir) {
    Remove-Item -LiteralPath $OutputDir -Recurse -Force
}
[void][IO.Directory]::CreateDirectory($OutputDir)
$resolvedOutputRoot = [IO.Path]::GetFullPath($OutputDir)
if (-not $resolvedOutputRoot.EndsWith([IO.Path]::DirectorySeparatorChar)) {
    $resolvedOutputRoot += [IO.Path]::DirectorySeparatorChar
}

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$extractedFiles = [System.Collections.Generic.List[string]]::new()
try {
    $zip = [IO.Compression.ZipFile]::OpenRead($archiveInfo.FullName)
} catch {
    Write-Output "ingest-diagnostic-bundle: FAIL (invalid zip archive: $($_.Exception.Message))"
    exit 1
}

try {
    if ($zip.Entries.Count -eq 0 -or $zip.Entries.Count -gt $MaxEntries) {
        Write-Output "ingest-diagnostic-bundle: FAIL (entry count $($zip.Entries.Count) outside 1..$MaxEntries)"
        exit 1
    }

    [long]$totalUnpacked = 0
    foreach ($entry in $zip.Entries) {
        $entryName = $entry.FullName
        if ($entryName.EndsWith('/')) { continue }
        if ($entryName.StartsWith('/') -or $entryName.StartsWith('\') -or $entryName.Contains('..') -or $entryName.Contains(':')) {
            Write-Output "ingest-diagnostic-bundle: FAIL (unsafe archive entry path '$entryName')"
            exit 1
        }
        if ($entry.Length -lt 0) {
            Write-Output "ingest-diagnostic-bundle: FAIL (negative entry size on '$entryName')"
            exit 1
        }
        $totalUnpacked += $entry.Length
        if ($totalUnpacked -gt $MaxUnpackedBytes) {
            Write-Output "ingest-diagnostic-bundle: FAIL (unpacked byte ceiling exceeded: $totalUnpacked > $MaxUnpackedBytes)"
            exit 1
        }

        $destPath = [IO.Path]::GetFullPath((Join-Path $OutputDir ($entryName -replace '/', '\')))
        if (-not $destPath.StartsWith($resolvedOutputRoot, [StringComparison]::OrdinalIgnoreCase)) {
            Write-Output "ingest-diagnostic-bundle: FAIL (resolved entry escaped target dir: '$entryName')"
            exit 1
        }
        $destParent = Split-Path -Parent $destPath
        if ($destParent) { [void][IO.Directory]::CreateDirectory($destParent) }

        $inStream = $entry.Open()
        try {
            $outStream = [IO.File]::Create($destPath)
            try {
                $buffer = New-Object byte[] 8192
                [long]$writtenEntry = 0
                while (($read = $inStream.Read($buffer, 0, $buffer.Length)) -gt 0) {
                    $writtenEntry += $read
                    if ($writtenEntry -gt $MaxUnpackedBytes) {
                        throw "Entry '$entryName' exceeded unpacked size ceiling during extraction."
                    }
                    $outStream.Write($buffer, 0, $read)
                }
            } finally {
                $outStream.Dispose()
            }
        } finally {
            $inStream.Dispose()
        }
        $extractedFiles.Add($entryName)
    }
} finally {
    $zip.Dispose()
}

$envTxtPath = Join-Path $OutputDir 'environment.txt'
$envelopeJsonPath = Join-Path $OutputDir 'diagnostic-envelope.json'
if (-not (Test-Path -LiteralPath $envTxtPath -PathType Leaf)) {
    Write-Output 'ingest-diagnostic-bundle: FAIL (missing environment.txt)'
    exit 1
}
if (-not (Test-Path -LiteralPath $envelopeJsonPath -PathType Leaf)) {
    Write-Output 'ingest-diagnostic-bundle: FAIL (missing diagnostic-envelope.json)'
    exit 1
}

$envLines = Get-Content -LiteralPath $envTxtPath -Encoding utf8
$envMap = @{}
foreach ($line in $envLines) {
    if ($line -match '^([A-Za-z0-9_]+)=(.*)$') {
        $envMap[$Matches[1]] = $Matches[2]
    }
}
foreach ($reqKey in @('schema_version', 'app_version', 'app_edition', 'rules_version', 'content_version')) {
    if (-not $envMap.ContainsKey($reqKey) -or [string]::IsNullOrWhiteSpace($envMap[$reqKey])) {
        Write-Output "ingest-diagnostic-bundle: FAIL (environment.txt missing '$reqKey')"
        exit 1
    }
}

try {
    $envelope = Get-Content -LiteralPath $envelopeJsonPath -Raw -Encoding utf8 | ConvertFrom-Json -ErrorAction Stop
    if ([int]$envelope.schemaVersion -ne 1) {
        Write-Output "ingest-diagnostic-bundle: FAIL (diagnostic-envelope.json schemaVersion expected 1, got '$($envelope.schemaVersion)')"
        exit 1
    }
} catch {
    Write-Output "ingest-diagnostic-bundle: FAIL (invalid diagnostic-envelope.json: $($_.Exception.Message))"
    exit 1
}

$leakPatterns = @(
    @{ Name = 'unredacted accessPin JSON'; Regex = '"accessPin"\s*:\s*"(?!\[REDACTED\])[^"]+"' },
    @{ Name = 'unredacted password JSON'; Regex = '"(?:password|pwd|secret|token|apiKey|api_key|client_secret|refresh_token|deviceToken|pairingCode)"\s*:\s*"(?!\[REDACTED\])[^"]+"' },
    @{ Name = 'unredacted key=value secret'; Regex = '(?i)\b(?:Password|Pwd|Secret|Token|ApiKey|api_key|client_secret|refresh_token|accessPin|deviceToken|pairingCode|certFingerprint)=(?!\[REDACTED\])[^;\s"''&]+' },
    @{ Name = 'private key block'; Regex = '-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----' },
    @{ Name = 'Windows user profile path'; Regex = '(?i)(?:[A-Za-z]:\\{1,2}Users\\|[A-Za-z]:/Users/)' },
    @{ Name = 'Unix/Android profile path'; Regex = '(?:/Users/|/home/|/data/user/\d+/|/data/data/)' },
    @{ Name = 'URL userinfo secret'; Regex = 'https?://(?!\[REDACTED\]@)[^\s"''<>:/]+:[^\s"''<>]+@' }
)

$leaks = [System.Collections.Generic.List[string]]::new()
$diagMarkers = [System.Collections.Generic.List[string]]::new()
foreach ($rel in $extractedFiles) {
    $full = Join-Path $OutputDir ($rel -replace '/', '\')
    $text = [IO.File]::ReadAllText($full, [Text.Encoding]::UTF8)
    foreach ($lp in $leakPatterns) {
        if ($text -match $lp.Regex) {
            $leaks.Add("${rel}: $($lp.Name)")
        }
    }
    foreach ($line in ($text -split "`r?`n")) {
        if ($line -match '^\[Diag\] ') {
            $diagMarkers.Add("${rel}: $line")
        }
    }
}

if ($leaks.Count -gt 0) {
    foreach ($l in $leaks) {
        Write-Output "LEAK: $l"
    }
    Write-Output "ingest-diagnostic-bundle: FAIL ($($leaks.Count) unredacted leak(s) detected)"
    exit 1
}

Write-Output "intake app=$($envMap['app_edition']) version=$($envMap['app_version']) entries=$($extractedFiles.Count) markers=$($diagMarkers.Count)"
foreach ($m in $diagMarkers) {
    Write-Output "marker: $m"
}
Write-Output "ingest-diagnostic-bundle: PASS ($($extractedFiles.Count) entries clean, extracted to $OutputDir)"
exit 0
