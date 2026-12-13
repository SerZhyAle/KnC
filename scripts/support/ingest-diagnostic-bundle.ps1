#requires -Version 7.0
<#
.SYNOPSIS
    Repeatable support intake and redaction verification for KnC and portable diagnostic ZIP bundles.

.DESCRIPTION
    Applies SECURITY_AND_PRIVACY s9 untrusted-input bounds (max archive bytes, entry cap,
    path-traversal refusal, unpacked byte cap), extracts into a scratch directory, verifies
    carrier and schema rules for the selected -Profile, and fails if any extracted file leaks
    unredacted credentials, private keys or personal profile paths.

    Profiles:
      knc     (default) Strict KnC dual-carrier check: requires both environment.txt (with
              explicit schema_version=1, app_version, app_edition, rules_version, content_version)
              and diagnostic-envelope.json (schemaVersion: 1).
      shared  Portable DIAGNOSTIC-REPORT 0.16 section 8 A/B check: requires environment.txt or
              environment.json (absent schema_version/schemaVersion defaults to 1, non-empty
              app_version, unknown per-product metrics ignored), and treats
              diagnostic-envelope.json as optional (strictly integer schemaVersion 1 when present).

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
    [ValidateSet('knc', 'shared')]
    [string] $Profile = 'knc',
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
    [long]$totalWritten = 0
    foreach ($entry in $zip.Entries) {
        $entryName = $entry.FullName
        if ($entryName.StartsWith('/') -or $entryName.StartsWith('\') -or $entryName.Contains('..') -or $entryName.Contains(':')) {
            Write-Output "ingest-diagnostic-bundle: FAIL (unsafe archive entry path '$entryName')"
            exit 1
        }
        if ($entryName.EndsWith('/')) { continue }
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

        $streamCapExceeded = $false
        $inStream = $entry.Open()
        try {
            $outStream = [IO.File]::Create($destPath)
            try {
                $buffer = New-Object byte[] 8192
                while (($read = $inStream.Read($buffer, 0, $buffer.Length)) -gt 0) {
                    $totalWritten += $read
                    if ($totalWritten -gt $MaxUnpackedBytes) {
                        $streamCapExceeded = $true
                        break
                    }
                    $outStream.Write($buffer, 0, $read)
                }
            } finally {
                $outStream.Dispose()
            }
        } finally {
            $inStream.Dispose()
        }
        if ($streamCapExceeded) {
            Write-Output "ingest-diagnostic-bundle: FAIL (unpacked byte ceiling exceeded during extraction: $totalWritten > $MaxUnpackedBytes)"
            exit 1
        }
        $extractedFiles.Add($entryName)
    }
} finally {
    $zip.Dispose()
}

if ($extractedFiles.Count -eq 0) {
    Write-Output 'ingest-diagnostic-bundle: FAIL (archive contains no files)'
    exit 1
}

function Test-StrictSchemaVersionString {
    param([string] $RawValue)
    if ([string]::IsNullOrWhiteSpace($RawValue)) { return $false }
    if ($RawValue -cnotmatch '^\d+$') { return $false }
    [int]$parsed = 0
    if (-not [int]::TryParse($RawValue, [Globalization.NumberStyles]::None, [Globalization.CultureInfo]::InvariantCulture, [ref]$parsed)) {
        return $false
    }
    return ($parsed -eq 1)
}

function Read-EnvironmentTxt {
    param([string] $Path)
    $lines = [IO.File]::ReadAllLines($Path, [Text.Encoding]::UTF8)
    $map = @{}
    $schemaCount = 0
    $schemaRaw = $null
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        if ($line -cnotmatch '^([A-Za-z0-9_]+)=(.*)$') {
            return @{ Ok = $false; Error = "environment.txt malformed line $($i + 1): expected KEY=value" }
        }
        $key = $Matches[1]
        $val = $Matches[2]
        if ($key -ceq 'schema_version') {
            $schemaCount++
            if ($schemaCount -gt 1) {
                return @{ Ok = $false; Error = "environment.txt contains duplicate 'schema_version'" }
            }
            $schemaRaw = $val
        }
        $map[$key] = $val
    }
    if ($map.Count -eq 0) {
        return @{ Ok = $false; Error = 'environment.txt contains no entries' }
    }
    return @{
        Ok = $true
        Map = $map
        HasSchemaVersion = ($schemaCount -eq 1)
        SchemaVersionRaw = $schemaRaw
    }
}

function Test-StrictJsonSchemaVersion {
    param(
        [System.Text.Json.JsonElement] $Root,
        [bool] $Required,
        [string] $FileName
    )
    $schemaMatches = [System.Collections.Generic.List[System.Text.Json.JsonProperty]]::new()
    foreach ($prop in $Root.EnumerateObject()) {
        if ($prop.Name -ceq 'schemaVersion') {
            $schemaMatches.Add($prop)
        }
    }
    if ($schemaMatches.Count -gt 1) {
        return @{ Ok = $false; Error = "$FileName contains duplicate 'schemaVersion'" }
    }
    if ($schemaMatches.Count -eq 0) {
        if ($Required) {
            return @{ Ok = $false; Error = "$FileName missing 'schemaVersion'" }
        }
        return @{ Ok = $true; Version = 1; Defaulted = $true }
    }
    $sv = $schemaMatches[0].Value
    if ($sv.ValueKind -ne [System.Text.Json.JsonValueKind]::Number) {
        return @{ Ok = $false; Error = "$FileName schemaVersion expected integer 1, got $($sv.ValueKind)" }
    }
    $rawText = $sv.GetRawText()
    if ($rawText -cnotmatch '^\d+$') {
        return @{ Ok = $false; Error = "$FileName schemaVersion expected integer 1, got '$rawText'" }
    }
    [int]$parsed = 0
    if (-not $sv.TryGetInt32([ref]$parsed) -or $parsed -ne 1) {
        return @{ Ok = $false; Error = "$FileName schemaVersion expected integer 1, got '$rawText'" }
    }
    return @{ Ok = $true; Version = 1; Defaulted = $false }
}

function Get-OptionalJsonString {
    param(
        [System.Text.Json.JsonElement] $Obj,
        [string] $PropName
    )
    [System.Text.Json.JsonElement]$el = [System.Text.Json.JsonElement]::new()
    if ($Obj.TryGetProperty($PropName, [ref]$el) -and $el.ValueKind -eq [System.Text.Json.JsonValueKind]::String) {
        $val = $el.GetString()
        if (-not [string]::IsNullOrWhiteSpace($val)) { return $val }
    }
    return ''
}

function Read-DiagnosticJson {
    param(
        [string] $Path,
        [bool] $RequireSchemaVersion,
        [bool] $RequireAppVersion,
        [string] $FileName
    )
    $raw = [IO.File]::ReadAllText($Path, [Text.Encoding]::UTF8)
    $doc = $null
    try {
        $doc = [System.Text.Json.JsonDocument]::Parse($raw)
    } catch {
        return @{ Ok = $false; Error = "invalid ${FileName}: $($_.Exception.Message)" }
    }
    try {
        $root = $doc.RootElement
        if ($root.ValueKind -ne [System.Text.Json.JsonValueKind]::Object) {
            return @{ Ok = $false; Error = "$FileName root must be a JSON object" }
        }
        $svCheck = Test-StrictJsonSchemaVersion -Root $root -Required $RequireSchemaVersion -FileName $FileName
        if (-not $svCheck.Ok) {
            return @{ Ok = $false; Error = $svCheck.Error }
        }

        $appId = ''
        $appEdition = ''
        $appVersion = ''
        [System.Text.Json.JsonElement]$appEl = [System.Text.Json.JsonElement]::new()
        if ($root.TryGetProperty('app', [ref]$appEl) -and $appEl.ValueKind -eq [System.Text.Json.JsonValueKind]::Object) {
            $appId = Get-OptionalJsonString -Obj $appEl -PropName 'id'
            $appEdition = Get-OptionalJsonString -Obj $appEl -PropName 'edition'
            $appVersion = Get-OptionalJsonString -Obj $appEl -PropName 'version'
        }
        if ([string]::IsNullOrWhiteSpace($appVersion)) {
            $appVersion = Get-OptionalJsonString -Obj $root -PropName 'app_version'
        }
        if ([string]::IsNullOrWhiteSpace($appVersion)) {
            $appVersion = Get-OptionalJsonString -Obj $root -PropName 'appVersion'
        }
        if ([string]::IsNullOrWhiteSpace($appEdition)) {
            $appEdition = Get-OptionalJsonString -Obj $root -PropName 'app_edition'
        }
        if ([string]::IsNullOrWhiteSpace($appId)) {
            $appId = Get-OptionalJsonString -Obj $root -PropName 'app_id'
        }
        if ($RequireAppVersion -and [string]::IsNullOrWhiteSpace($appVersion)) {
            return @{ Ok = $false; Error = "$FileName missing app version" }
        }
        return @{
            Ok = $true
            VersionDefaulted = [bool]$svCheck.Defaulted
            AppId = $appId
            AppEdition = $appEdition
            AppVersion = $appVersion
        }
    } finally {
        if ($null -ne $doc) { $doc.Dispose() }
    }
}

$envTxtPath = Join-Path $OutputDir 'environment.txt'
$envJsonPath = Join-Path $OutputDir 'environment.json'
$envelopeJsonPath = Join-Path $OutputDir 'diagnostic-envelope.json'

$schemaNote = '1'
$envelopeState = 'absent'
$summaryApp = ''
$summaryVersion = ''

if ($Profile -eq 'knc') {
    if (-not (Test-Path -LiteralPath $envTxtPath -PathType Leaf)) {
        Write-Output 'ingest-diagnostic-bundle: FAIL (missing environment.txt)'
        exit 1
    }
    if (-not (Test-Path -LiteralPath $envelopeJsonPath -PathType Leaf)) {
        Write-Output 'ingest-diagnostic-bundle: FAIL (missing diagnostic-envelope.json)'
        exit 1
    }

    $envRes = Read-EnvironmentTxt -Path $envTxtPath
    if (-not $envRes.Ok) {
        Write-Output "ingest-diagnostic-bundle: FAIL ($($envRes.Error))"
        exit 1
    }
    $envMap = $envRes.Map
    foreach ($reqKey in @('schema_version', 'app_version', 'app_edition', 'rules_version', 'content_version')) {
        if (-not $envMap.ContainsKey($reqKey) -or [string]::IsNullOrWhiteSpace($envMap[$reqKey])) {
            Write-Output "ingest-diagnostic-bundle: FAIL (environment.txt missing '$reqKey')"
            exit 1
        }
    }
    if (-not (Test-StrictSchemaVersionString -RawValue $envRes.SchemaVersionRaw)) {
        Write-Output "ingest-diagnostic-bundle: FAIL (environment.txt schema_version expected integer 1, got '$($envRes.SchemaVersionRaw)')"
        exit 1
    }

    $envelopeRes = Read-DiagnosticJson -Path $envelopeJsonPath -RequireSchemaVersion $true -RequireAppVersion $false -FileName 'diagnostic-envelope.json'
    if (-not $envelopeRes.Ok) {
        Write-Output "ingest-diagnostic-bundle: FAIL ($($envelopeRes.Error))"
        exit 1
    }

    $schemaNote = '1'
    $envelopeState = 'present'
    $summaryApp = $envMap['app_edition']
    $summaryVersion = $envMap['app_version']
} else {
    $hasEnvTxt = Test-Path -LiteralPath $envTxtPath -PathType Leaf
    $hasEnvJson = Test-Path -LiteralPath $envJsonPath -PathType Leaf
    if (-not $hasEnvTxt -and -not $hasEnvJson) {
        Write-Output 'ingest-diagnostic-bundle: FAIL (missing environment summary: expected environment.txt or environment.json)'
        exit 1
    }

    $txtAppVersion = ''
    $txtAppEdition = ''
    $txtAppId = ''
    $jsonAppVersion = ''
    $jsonAppEdition = ''
    $jsonAppId = ''
    $envAppVersion = ''
    $envAppEdition = ''
    $envAppId = ''
    $schemaNote = ''

    if ($hasEnvTxt) {
        $envRes = Read-EnvironmentTxt -Path $envTxtPath
        if (-not $envRes.Ok) {
            Write-Output "ingest-diagnostic-bundle: FAIL ($($envRes.Error))"
            exit 1
        }
        $envMap = $envRes.Map
        if ($envRes.HasSchemaVersion) {
            if (-not (Test-StrictSchemaVersionString -RawValue $envRes.SchemaVersionRaw)) {
                Write-Output "ingest-diagnostic-bundle: FAIL (environment.txt schema_version expected integer 1, got '$($envRes.SchemaVersionRaw)')"
                exit 1
            }
            $schemaNote = '1'
        } else {
            $schemaNote = '1(default)'
        }
        if (-not $envMap.ContainsKey('app_version') -or [string]::IsNullOrWhiteSpace($envMap['app_version'])) {
            Write-Output "ingest-diagnostic-bundle: FAIL (environment.txt missing 'app_version')"
            exit 1
        }
        $txtAppVersion = $envMap['app_version']
        if ($envMap.ContainsKey('app_edition')) { $txtAppEdition = $envMap['app_edition'] }
        if ($envMap.ContainsKey('app_id')) { $txtAppId = $envMap['app_id'] }
    }

    if ($hasEnvJson) {
        $envJsonRes = Read-DiagnosticJson -Path $envJsonPath -RequireSchemaVersion $false -RequireAppVersion $true -FileName 'environment.json'
        if (-not $envJsonRes.Ok) {
            Write-Output "ingest-diagnostic-bundle: FAIL ($($envJsonRes.Error))"
            exit 1
        }
        if ([string]::IsNullOrWhiteSpace($schemaNote)) {
            $schemaNote = if ($envJsonRes.VersionDefaulted) { '1(default)' } else { '1' }
        }
        $jsonAppVersion = $envJsonRes.AppVersion
        $jsonAppEdition = $envJsonRes.AppEdition
        $jsonAppId = $envJsonRes.AppId
    }

    if (Test-Path -LiteralPath $envelopeJsonPath -PathType Leaf) {
        $envelopeRes = Read-DiagnosticJson -Path $envelopeJsonPath -RequireSchemaVersion $true -RequireAppVersion $false -FileName 'diagnostic-envelope.json'
        if (-not $envelopeRes.Ok) {
            Write-Output "ingest-diagnostic-bundle: FAIL ($($envelopeRes.Error))"
            exit 1
        }
        $envelopeState = 'present'
        $envAppVersion = $envelopeRes.AppVersion
        $envAppEdition = $envelopeRes.AppEdition
        $envAppId = $envelopeRes.AppId
    }

    $summaryVersion = @($txtAppVersion, $jsonAppVersion, $envAppVersion) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($summaryVersion)) { $summaryVersion = 'unknown' }
    $summaryApp = @($txtAppEdition, $txtAppId, $envAppEdition, $envAppId, $jsonAppEdition, $jsonAppId) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($summaryApp)) { $summaryApp = 'portable' }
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

Write-Output "intake profile=$Profile schema=$schemaNote app=$summaryApp version=$summaryVersion envelope=$envelopeState entries=$($extractedFiles.Count) markers=$($diagMarkers.Count)"
foreach ($m in $diagMarkers) {
    Write-Output "marker: $m"
}
Write-Output "ingest-diagnostic-bundle: PASS (profile=$Profile, $($extractedFiles.Count) entries clean, extracted to $OutputDir)"
exit 0
