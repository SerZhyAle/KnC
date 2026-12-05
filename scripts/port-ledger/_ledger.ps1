#requires -Version 7.0
<#
    Shared read-only functions for PORT-LEDGER 0.1 drift checking and self-tests.
    Dot-source only; never writes to the source repository (PORT-LEDGER rule 7).
#>

Set-StrictMode -Version Latest

$script:FailingStatuses = @('DRIFT', 'SOURCE GONE', 'NO DEST', 'NEW SOURCE')
$script:DefaultLedgerPath = 'docs/port-ledger.jsonl'

function Get-PortRepoRoot {
    Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
}

function ConvertTo-PortSlashPath {
    param([string] $Path)
    ($Path -replace '\\', '/').Trim()
}

function Test-PortRelativePath {
    param([string] $Path)
    if ([string]::IsNullOrWhiteSpace($Path)) { return $false }
    if ($Path.Contains('\')) { return $false }
    if ($Path.StartsWith('/')) { return $false }
    if ($Path -match '^[A-Za-z]:') { return $false }
    $segments = $Path.Split('/')
    if ($segments -contains '..' -or $segments -contains '.') { return $false }
    if ($segments -contains '') { return $false }
    return $true
}

function Get-PortSha256Hex {
    param([string] $Path)
    $stream = [IO.File]::OpenRead($Path)
    try {
        $bytes = [Security.Cryptography.SHA256]::HashData($stream)
    } finally {
        $stream.Dispose()
    }
    ([BitConverter]::ToString($bytes) -replace '-', '').ToLowerInvariant()
}

function Get-PortObjectProperty {
    param($Object, [string] $Name)
    if ($null -eq $Object) { return $null }
    $prop = $Object.PSObject.Properties[$Name]
    if ($null -eq $prop) { return $null }
    return $prop.Value
}

# HARNESS-PROFILE extraction block; falls back to PORT-LEDGER rule 1 default when absent.
function Get-PortExtractionConfig {
    param([string] $RepoRoot)
    $config = @{
        Ledger        = $script:DefaultLedgerPath
        Scope         = $null
        SourceProject = $null
    }
    $profilePath = Join-Path $RepoRoot '.sza-profile.json'
    if (-not (Test-Path -LiteralPath $profilePath -PathType Leaf)) {
        return $config
    }
    $profile = [IO.File]::ReadAllText($profilePath, [Text.UTF8Encoding]::new($false)) | ConvertFrom-Json
    $block = Get-PortObjectProperty $profile 'extraction'
    if ($null -eq $block) {
        return $config
    }
    foreach ($key in 'ledger', 'scope', 'sourceProject') {
        $val = Get-PortObjectProperty $block $key
        if ($null -ne $val -and -not [string]::IsNullOrWhiteSpace([string]$val)) {
            $name = $key.Substring(0, 1).ToUpperInvariant() + $key.Substring(1)
            $config[$name] = [string]$val
        }
    }
    return $config
}

function Get-PortRegistryPath {
    param([string] $RegistryPath = '')
    if (-not [string]::IsNullOrWhiteSpace($RegistryPath)) {
        return $RegistryPath
    }
    $root = $env:SZA_PORTFOLIO_ROOT
    if ([string]::IsNullOrWhiteSpace($root)) {
        $userDir = if ($env:USERPROFILE) { $env:USERPROFILE } else { [Environment]::GetFolderPath('UserProfile') }
        $root = Join-Path (Join-Path $userDir '.sza') 'portfolio'
    }
    return (Join-Path $root 'repos.json')
}

# PORT-LEDGER rule 8 order: explicit argument -> SZA_PORT_SOURCE_ROOT -> portfolio registry key.
# Never reads a source root from a tracked file; never falls through a set-but-invalid override.
function Resolve-PortSourceRoot {
    param(
        [string] $Explicit = '',
        [string] $SourceProject = '',
        [string] $RegistryPath = ''
    )
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        if (Test-Path -LiteralPath $Explicit -PathType Container) {
            return @{ Root = (Resolve-Path -LiteralPath $Explicit).Path; From = 'argument' }
        }
        return $null
    }
    if (-not [string]::IsNullOrWhiteSpace($env:SZA_PORT_SOURCE_ROOT)) {
        if (Test-Path -LiteralPath $env:SZA_PORT_SOURCE_ROOT -PathType Container) {
            return @{ Root = (Resolve-Path -LiteralPath $env:SZA_PORT_SOURCE_ROOT).Path; From = 'SZA_PORT_SOURCE_ROOT' }
        }
        return $null
    }
    if (-not [string]::IsNullOrWhiteSpace($SourceProject)) {
        $regFile = Get-PortRegistryPath -RegistryPath $RegistryPath
        if (Test-Path -LiteralPath $regFile -PathType Leaf) {
            $registry = [IO.File]::ReadAllText($regFile, [Text.UTF8Encoding]::new($false)) | ConvertFrom-Json
            $repos = @(Get-PortObjectProperty $registry 'repos')
            $entry = @($repos | Where-Object { (Get-PortObjectProperty $_ 'key') -eq $SourceProject }) | Select-Object -First 1
            if ($null -ne $entry) {
                $entryPath = [string](Get-PortObjectProperty $entry 'path')
                if (-not [string]::IsNullOrWhiteSpace($entryPath) -and (Test-Path -LiteralPath $entryPath -PathType Container)) {
                    return @{ Root = (Resolve-Path -LiteralPath $entryPath).Path; From = "registry:$SourceProject" }
                }
            }
        }
    }
    return $null
}

# PORT-LEDGER rules 1-2: UTF-8 JSONL, blank lines ignored, required fields by name, unknown fields ignored.
function Read-PortLedger {
    param(
        [string] $Path,
        [System.Collections.Generic.List[string]] $Diagnostics = $null
    )
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "LedgerMissing: $Path"
    }
    $rows = [System.Collections.Generic.List[object]]::new()
    $lineNumber = 0
    foreach ($line in [IO.File]::ReadAllLines($Path, [Text.UTF8Encoding]::new($false))) {
        $lineNumber++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try {
            $row = $line | ConvertFrom-Json
        } catch {
            throw "LedgerMalformed: ${Path}:$lineNumber is not valid JSON"
        }
        if ($row -isnot [pscustomobject]) {
            throw "LedgerMalformed: ${Path}:$lineNumber is not a JSON object"
        }
        foreach ($field in 'source', 'sourceSha256', 'destination', 'portedOn') {
            $val = Get-PortObjectProperty $row $field
            if ($null -eq $val -or [string]::IsNullOrWhiteSpace([string]$val)) {
                throw "LedgerMalformed: ${Path}:$lineNumber lacks '$field'"
            }
        }
        $src = [string]$row.source
        $dst = [string]$row.destination
        if (-not (Test-PortRelativePath $src)) {
            throw "LedgerMalformed: ${Path}:$lineNumber invalid relative source path '$src'"
        }
        if (-not (Test-PortRelativePath $dst)) {
            throw "LedgerMalformed: ${Path}:$lineNumber invalid relative destination path '$dst'"
        }
        $kindVal = Get-PortObjectProperty $row 'kind'
        if ($null -ne $kindVal -and [string]$kindVal -notin 'full', 'partial') {
            if ($null -ne $Diagnostics) {
                $Diagnostics.Add("Row ${lineNumber} ($src): unknown kind '$kindVal', using default 'full'.")
            }
        }
        $rows.Add($row)
    }
    return $rows.ToArray()
}

# PORT-LEDGER rules 3, 4, 6:
# Precedence: SOURCE GONE > NO DEST > DRIFT > DECIDED > LOCAL EDIT > OK.
# DECIDED retains its primary status even when destinationSha256 differs, while recording LocalEdit=$true.
function Get-PortRowStatus {
    param(
        $Row,
        [string] $SourceRoot,
        [string] $RepoRoot
    )
    $srcRel = [string]$Row.source
    $dstRel = [string]$Row.destination
    $sourcePath = Join-Path $SourceRoot ($srcRel -replace '/', '\')
    $destPath = Join-Path $RepoRoot ($dstRel -replace '/', '\')
    $current = $null
    $localEdit = $false

    if (-not (Test-Path -LiteralPath $sourcePath -PathType Leaf)) {
        $status = 'SOURCE GONE'
    } elseif (-not (Test-Path -LiteralPath $destPath -PathType Leaf)) {
        $status = 'NO DEST'
    } else {
        $current = Get-PortSha256Hex $sourcePath
        $decision = Get-PortObjectProperty $Row 'decision'
        $decidedSha = if ($null -ne $decision) { [string](Get-PortObjectProperty $decision 'sourceSha256') } else { '' }
        if ($current -eq [string]$Row.sourceSha256) {
            $status = 'OK'
        } elseif (-not [string]::IsNullOrWhiteSpace($decidedSha) -and $decidedSha -eq $current) {
            $status = 'DECIDED'
        } else {
            $status = 'DRIFT'
        }
        $destHash = [string](Get-PortObjectProperty $Row 'destinationSha256')
        if (-not [string]::IsNullOrWhiteSpace($destHash)) {
            if ((Get-PortSha256Hex $destPath) -ne $destHash) {
                $localEdit = $true
                if ($status -eq 'OK') {
                    $status = 'LOCAL EDIT'
                }
            }
        }
    }

    $rawKind = [string](Get-PortObjectProperty $Row 'kind')
    $kind = if ($rawKind -in 'full', 'partial') { $rawKind } else { 'full' }
    $region = Get-PortObjectProperty $Row 'region'

    return [pscustomobject]@{
        Status        = $status
        LocalEdit     = $localEdit
        Source        = $srcRel
        Destination   = $dstRel
        CurrentSha256 = $current
        Kind          = $kind
        Region        = if ($null -ne $region) { [string]$region } else { $null }
    }
}

function ConvertTo-PortGlobRegex {
    param([string] $Glob)
    $g = (ConvertTo-PortSlashPath $Glob).TrimStart('/')
    $sb = [Text.StringBuilder]::new('^')
    for ($i = 0; $i -lt $g.Length; $i++) {
        $c = $g[$i]
        if ($c -eq '*' -and $i + 1 -lt $g.Length -and $g[$i + 1] -eq '*') {
            if ($i + 2 -lt $g.Length -and $g[$i + 2] -eq '/') {
                [void]$sb.Append('(?:.*/)?')
                $i += 2
            } else {
                [void]$sb.Append('.*')
                $i += 1
            }
        } elseif ($c -eq '*') {
            [void]$sb.Append('[^/]*')
        } elseif ($c -eq '?') {
            [void]$sb.Append('[^/]')
        } else {
            [void]$sb.Append([regex]::Escape([string]$c))
        }
    }
    [void]$sb.Append('$')
    return [regex]::new($sb.ToString(), [Text.RegularExpressions.RegexOptions]::IgnoreCase)
}

function Get-PortGlobBase {
    param([string] $Glob)
    $segments = (ConvertTo-PortSlashPath $Glob).TrimStart('/').Split('/')
    $kept = [System.Collections.Generic.List[string]]::new()
    foreach ($segment in $segments) {
        if ($segment -match '[*?]') { break }
        $kept.Add($segment)
    }
    if ($kept.Count -eq $segments.Count -and $kept.Count -gt 0) {
        $kept.RemoveAt($kept.Count - 1)
    }
    return ($kept -join '/')
}

# PORT-LEDGER rule 5: files in SourceRoot matching `include`, not matching `exclude`, and absent from ledger.
function Get-PortNewSources {
    param(
        [string] $ScopePath,
        [string] $SourceRoot,
        [object[]] $Rows
    )
    $scope = [IO.File]::ReadAllText($ScopePath, [Text.UTF8Encoding]::new($false)) | ConvertFrom-Json
    $includes = @(@(Get-PortObjectProperty $scope 'include') | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) })
    if ($includes.Count -eq 0) {
        throw "ScopeMalformed: $ScopePath has no 'include' patterns"
    }
    $excludeItems = @(Get-PortObjectProperty $scope 'exclude') | Where-Object { $null -ne $_ }
    $excludeRegexes = [System.Collections.Generic.List[regex]]::new()
    foreach ($ex in $excludeItems) {
        $g = [string](Get-PortObjectProperty $ex 'glob')
        $r = [string](Get-PortObjectProperty $ex 'reason')
        if ([string]::IsNullOrWhiteSpace($g) -or [string]::IsNullOrWhiteSpace($r)) {
            throw "ScopeMalformed: $ScopePath has an exclusion missing 'glob' or 'reason'"
        }
        $excludeRegexes.Add((ConvertTo-PortGlobRegex $g))
    }

    $known = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($row in $Rows) {
        [void]$known.Add((ConvertTo-PortSlashPath ([string]$row.source)))
    }

    $found = [System.Collections.Generic.SortedSet[string]]::new([StringComparer]::Ordinal)
    $normalizedRoot = $SourceRoot.TrimEnd('\', '/')
    $rootLength = $normalizedRoot.Length + 1

    foreach ($glob in $includes) {
        $regex = ConvertTo-PortGlobRegex ([string]$glob)
        $baseRel = Get-PortGlobBase ([string]$glob)
        $base = if ([string]::IsNullOrEmpty($baseRel)) { $normalizedRoot } else { Join-Path $normalizedRoot ($baseRel -replace '/', '\') }
        if (-not (Test-Path -LiteralPath $base -PathType Container)) { continue }
        foreach ($file in [IO.Directory]::EnumerateFiles($base, '*', [IO.SearchOption]::AllDirectories)) {
            $relative = ConvertTo-PortSlashPath $file.Substring($rootLength)
            if ($relative.StartsWith('.git/')) { continue }
            if (-not $regex.IsMatch($relative)) { continue }
            if ($known.Contains($relative)) { continue }
            $isExcluded = $false
            foreach ($exRegex in $excludeRegexes) {
                if ($exRegex.IsMatch($relative)) {
                    $isExcluded = $true
                    break
                }
            }
            if (-not $isExcluded) {
                [void]$found.Add($relative)
            }
        }
    }
    return @($found)
}

function Invoke-PortDriftCheck {
    param(
        [string] $RepoRoot,
        [string] $SourceRootArg = '',
        [string] $LedgerPath = '',
        [string] $ScopePath = '',
        [string] $RegistryPath = ''
    )
    $diagnostics = [System.Collections.Generic.List[string]]::new()
    $result = [pscustomobject]@{
        Exit          = 2
        Message       = ''
        Rows          = @()
        NewSource     = @()
        Counts        = [ordered]@{}
        SourceFrom    = ''
        SourceRoot    = ''
        ScopeDeclared = $false
        LedgerRows    = 0
        Diagnostics   = @()
    }
    try {
        if ([string]::IsNullOrWhiteSpace($RepoRoot) -or -not (Test-Path -LiteralPath $RepoRoot -PathType Container)) {
            $result.Message = "repository root not found: $RepoRoot"
            return $result
        }
        $resolvedRepoRoot = (Resolve-Path -LiteralPath $RepoRoot).Path
        $config = Get-PortExtractionConfig $resolvedRepoRoot
        $ledger = if (-not [string]::IsNullOrWhiteSpace($LedgerPath)) { $LedgerPath } else { Join-Path $resolvedRepoRoot ($config.Ledger -replace '/', '\') }
        $scope = if (-not [string]::IsNullOrWhiteSpace($ScopePath)) { $ScopePath } elseif ($config.Scope) { Join-Path $resolvedRepoRoot ($config.Scope -replace '/', '\') } else { $null }

        # Rule 7: check source root before short-circuiting on empty ledger so missing source root always returns 2.
        $source = Resolve-PortSourceRoot -Explicit $SourceRootArg -SourceProject $config.SourceProject -RegistryPath $RegistryPath
        if ($null -eq $source) {
            $result.Message = 'source root could not be found (checked -SourceRoot, SZA_PORT_SOURCE_ROOT, portfolio registry)'
            return $result
        }
        $result.SourceFrom = $source.From
        $result.SourceRoot = $source.Root

        $rows = @(Read-PortLedger -Path $ledger -Diagnostics $diagnostics)
        $result.LedgerRows = $rows.Count
        $result.Rows = @(foreach ($row in $rows) { Get-PortRowStatus -Row $row -SourceRoot $source.Root -RepoRoot $resolvedRepoRoot })

        if ($null -ne $scope) {
            if (-not (Test-Path -LiteralPath $scope -PathType Leaf)) {
                throw "ScopeMissing: $scope"
            }
            $result.ScopeDeclared = $true
            $result.NewSource = @(Get-PortNewSources -ScopePath $scope -SourceRoot $source.Root -Rows $rows)
        }

        $counts = [ordered]@{}
        foreach ($status in 'OK', 'DECIDED', 'LOCAL EDIT', 'DRIFT', 'SOURCE GONE', 'NO DEST') {
            $counts[$status] = @($result.Rows | Where-Object { $_.Status -eq $status }).Count
        }
        if ($result.ScopeDeclared) {
            $counts['NEW SOURCE'] = @($result.NewSource).Count
        }
        $result.Counts = $counts
        $result.Diagnostics = @($diagnostics)

        $uncovered = @($result.Rows | Where-Object { $_.Status -in $script:FailingStatuses }).Count + @($result.NewSource).Count
        $result.Exit = if ($uncovered -gt 0) { 1 } else { 0 }
    } catch {
        $result.Exit = 2
        $result.Message = $_.Exception.Message
        $result.Diagnostics = @($diagnostics)
    }
    return $result
}

function Format-PortDriftReport {
    param(
        $Check,
        [switch] $ShowAll,
        [switch] $Json
    )
    $verdict = switch ($Check.Exit) {
        0 { 'PASS' }
        1 { 'FAIL' }
        default { 'COULD NOT VERIFY' }
    }
    $summary = if ($Check.Exit -eq 2) {
        $Check.Message
    } else {
        $parts = foreach ($name in $Check.Counts.Keys) { "$name $($Check.Counts[$name])" }
        $scopeNote = if ($Check.ScopeDeclared) { 'scope declared' } else { 'scope NOT DECLARED: new source files are invisible' }
        "$($Check.LedgerRows) rows, " + ($parts -join ', ') + "; $scopeNote; source root from $($Check.SourceFrom)"
    }

    if ($Json) {
        $visibleRows = @($Check.Rows | Where-Object { $ShowAll -or $_.Status -ne 'OK' })
        return ([ordered]@{
            subject       = 'KnC port ledger drift check'
            verdict       = $verdict
            exit          = $Check.Exit
            message       = $Check.Message
            ledgerRows    = $Check.LedgerRows
            scopeDeclared = $Check.ScopeDeclared
            sourceFrom    = $Check.SourceFrom
            counts        = $Check.Counts
            rows          = $visibleRows
            newSource     = @($Check.NewSource)
            diagnostics   = @($Check.Diagnostics)
        } | ConvertTo-Json -Depth 6)
    }

    $out = [System.Collections.Generic.List[string]]::new()
    $out.Add('subject = KnC port ledger drift check')
    foreach ($diag in @($Check.Diagnostics)) {
        $out.Add("DIAGNOSTIC  $diag")
    }
    if ($Check.Exit -ne 2) {
        foreach ($row in @($Check.Rows)) {
            if (-not $ShowAll -and $row.Status -eq 'OK') { continue }
            $partial = if ($row.Kind -eq 'partial') { " (partial: $($row.Region); only part of the file is carried)" } else { '' }
            $localTag = if ($row.Status -eq 'DECIDED' -and $row.LocalEdit) { ' [local edit]' } else { '' }
            $out.Add(('{0,-11} {1} -> {2}{3}{4}' -f $row.Status, $row.Source, $row.Destination, $partial, $localTag))
        }
        foreach ($path in @($Check.NewSource)) {
            $out.Add(('{0,-11} {1}' -f 'NEW SOURCE', $path))
        }
    }
    $out.Add("check-port-drift: $verdict ($summary)")
    return $out.ToArray()
}
