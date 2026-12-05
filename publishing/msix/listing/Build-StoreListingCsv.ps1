#requires -Version 7.0
<#
.SYNOPSIS
    Build or round-trip verify a Microsoft Partner Center listing CSV from KnC copy decks (WINDOWS-STORE 0.7).

.DESCRIPTION
    Matches columns by header name, keeps Field/ID/Type, asset URLs and unknown language columns
    untouched, enforces character and search-term word caps before writing, and writes UTF-8
    without BOM using CRLF line breaks (inside quoted cells and between rows) with no trailing newline.

    Exit codes:
      0  Listing CSV built (or byte-identical round trip verified under -FillNothing).
      1  Validation or cap check failed; nothing written.
      2  Invalid arguments or missing input files.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)]
    [string] $ExportPath,
    [string] $ListingDir = $PSScriptRoot,
    [string] $OutputPath = '',
    [switch] $FillNothing,
    [switch] $ReplaceExisting
)

$ErrorActionPreference = 'Stop'

function ConvertFrom-Rfc4180Csv {
    param([string] $Text)
    $rows = [System.Collections.Generic.List[string[]]]::new()
    $currentRow = [System.Collections.Generic.List[string]]::new()
    $cell = [System.Text.StringBuilder]::new()
    $inQuotes = $false
    $i = 0
    $len = $Text.Length
    while ($i -lt $len) {
        $ch = $Text[$i]
        if ($inQuotes) {
            if ($ch -eq '"') {
                if ($i + 1 -lt $len -and $Text[$i + 1] -eq '"') {
                    [void]$cell.Append('"')
                    $i += 2
                    continue
                }
                $inQuotes = $false
                $i++
                continue
            }
            [void]$cell.Append($ch)
            $i++
            continue
        }
        if ($ch -eq '"') {
            $inQuotes = $true
            $i++
            continue
        }
        if ($ch -eq ',') {
            $currentRow.Add($cell.ToString())
            $cell.Clear() | Out-Null
            $i++
            continue
        }
        if ($ch -eq "`r") {
            if ($i + 1 -lt $len -and $Text[$i + 1] -eq "`n") { $i++ }
            $currentRow.Add($cell.ToString())
            $cell.Clear() | Out-Null
            $rows.Add($currentRow.ToArray())
            $currentRow = [System.Collections.Generic.List[string]]::new()
            $i++
            continue
        }
        if ($ch -eq "`n") {
            $currentRow.Add($cell.ToString())
            $cell.Clear() | Out-Null
            $rows.Add($currentRow.ToArray())
            $currentRow = [System.Collections.Generic.List[string]]::new()
            $i++
            continue
        }
        [void]$cell.Append($ch)
        $i++
    }
    if ($inQuotes) { throw 'Malformed CSV: unclosed quoted cell.' }
    $currentRow.Add($cell.ToString())
    $rows.Add($currentRow.ToArray())
    return ,$rows
}

function Format-CsvCell {
    param([string] $Value)
    if ($null -eq $Value) { $Value = '' }
    $normalized = ($Value -replace "`r`n", "`n") -replace "`n", "`r`n"
    if ($normalized.IndexOfAny(@(',', '"', "`r", "`n")) -ge 0) {
        return '"' + ($normalized -replace '"', '""') + '"'
    }
    return $normalized
}

function Get-NormalizedLength {
    param([string] $Value)
    if ($null -eq $Value) { return 0 }
    return (($Value -replace "`r`n", "`n") -replace "`n", "`r`n").Length
}

if (-not (Test-Path -LiteralPath $ExportPath -PathType Leaf)) {
    Write-Output "Build-StoreListingCsv: COULD NOT VERIFY (missing export file '$ExportPath')"
    exit 2
}

$exportBytes = [IO.File]::ReadAllBytes($ExportPath)
if ($exportBytes.Length -ge 3 -and $exportBytes[0] -eq 0xEF -and $exportBytes[1] -eq 0xBB -and $exportBytes[2] -eq 0xBF) {
    $exportText = [Text.Encoding]::UTF8.GetString($exportBytes, 3, $exportBytes.Length - 3)
} else {
    $exportText = [Text.Encoding]::UTF8.GetString($exportBytes)
}

$rows = ConvertFrom-Rfc4180Csv -Text $exportText
if ($rows.Count -lt 2) {
    Write-Output 'Build-StoreListingCsv: FAIL (export CSV has fewer than 2 rows)'
    exit 1
}

$headers = $rows[0]
$fieldCol = [Array]::IndexOf($headers, 'Field')
$idCol = [Array]::IndexOf($headers, 'ID')
$typeCol = [Array]::IndexOf($headers, 'Type')
if ($fieldCol -lt 0 -or $idCol -lt 0 -or $typeCol -lt 0) {
    Write-Output 'Build-StoreListingCsv: FAIL (export CSV missing Field, ID or Type column)'
    exit 1
}

$shippedLangs = @('en-us', 'ru', 'uk')
foreach ($lang in $shippedLangs) {
    if ([Array]::IndexOf($headers, $lang) -lt 0) {
        Write-Output "Build-StoreListingCsv: FAIL (export CSV missing column for shipped language '$lang')"
        exit 1
    }
}

$deckValues = @{}
if (-not $FillNothing) {
    $commonPath = Join-Path $ListingDir 'common.json'
    if (-not (Test-Path -LiteralPath $commonPath -PathType Leaf)) {
        Write-Output "Build-StoreListingCsv: COULD NOT VERIFY (missing '$commonPath')"
        exit 2
    }
    $common = Get-Content -LiteralPath $commonPath -Raw -Encoding utf8 | ConvertFrom-Json
    $forbidden = @($common.ForbiddenSearchTerms | ForEach-Object { [string]$_ })

    foreach ($lang in $shippedLangs) {
        $deckPath = Join-Path $ListingDir "$lang.json"
        if (-not (Test-Path -LiteralPath $deckPath -PathType Leaf)) {
            Write-Output "Build-StoreListingCsv: COULD NOT VERIFY (missing '$deckPath')"
            exit 2
        }
        $deck = Get-Content -LiteralPath $deckPath -Raw -Encoding utf8 | ConvertFrom-Json
        $map = @{
            Title = [string]$common.Title
            CopyrightTrademarkInformation = [string]$common.CopyrightTrademarkInformation
            ShortDescription = [string]$deck.ShortDescription
            Description = [string]$deck.Description
            ReleaseNotes = [string]$deck.ReleaseNotes
        }

        if ((Get-NormalizedLength $map.ShortDescription) -gt 1000) {
            Write-Output "Build-StoreListingCsv: FAIL ($lang ShortDescription exceeds 1000 chars in $deckPath)"
            exit 1
        }
        if ((Get-NormalizedLength $map.Description) -gt 10000) {
            Write-Output "Build-StoreListingCsv: FAIL ($lang Description exceeds 10000 chars in $deckPath)"
            exit 1
        }
        if ((Get-NormalizedLength $map.ReleaseNotes) -gt 1500) {
            Write-Output "Build-StoreListingCsv: FAIL ($lang ReleaseNotes exceeds 1500 chars in $deckPath)"
            exit 1
        }

        $features = @($deck.Features)
        for ($idx = 0; $idx -lt $features.Count; $idx++) {
            $fKey = "Feature$($idx + 1)"
            $fVal = [string]$features[$idx]
            if ((Get-NormalizedLength $fVal) -gt 200) {
                Write-Output "Build-StoreListingCsv: FAIL ($lang $fKey length $(Get-NormalizedLength $fVal) exceeds 200 chars in $deckPath)"
                exit 1
            }
            $map[$fKey] = $fVal
        }

        $terms = @($deck.SearchTerms | ForEach-Object { [string]$_ })
        if ($terms.Count -gt 7) {
            Write-Output "Build-StoreListingCsv: FAIL ($lang SearchTerms count $($terms.Count) exceeds 7 in $deckPath)"
            exit 1
        }
        $wordCount = 0
        $seenTerms = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::OrdinalIgnoreCase)
        for ($idx = 0; $idx -lt $terms.Count; $idx++) {
            $term = $terms[$idx].Trim()
            if (-not $seenTerms.Add($term)) {
                Write-Output "Build-StoreListingCsv: FAIL ($lang duplicate SearchTerm '$term' in $deckPath)"
                exit 1
            }
            foreach ($ban in $forbidden) {
                if ($ban -and $term.IndexOf($ban, [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
                    Write-Output "Build-StoreListingCsv: FAIL ($lang SearchTerm contains forbidden term '$ban' in $deckPath)"
                    exit 1
                }
            }
            $words = @($term -split '\s+' | Where-Object { $_ })
            $wordCount += $words.Count
            $map["SearchTerm$($idx + 1)"] = $term
        }
        if ($wordCount -gt 21) {
            Write-Output "Build-StoreListingCsv: FAIL ($lang SearchTerms total words $wordCount exceeds 21 in $deckPath)"
            exit 1
        }
        $deckValues[$lang] = $map
    }

    for ($r = 1; $r -lt $rows.Count; $r++) {
        $row = $rows[$r]
        $fieldName = $row[$fieldCol]
        $rowType = $row[$typeCol]
        if ($rowType -ne 'Text' -or $fieldName -like '*Screenshot*' -or $fieldName -like '*Logo*') {
            continue
        }
        foreach ($lang in $shippedLangs) {
            $col = [Array]::IndexOf($headers, $lang)
            if ($col -lt 0 -or $col -ge $row.Count) { continue }
            $map = $deckValues[$lang]
            if (-not $map.ContainsKey($fieldName)) { continue }
            $existing = $row[$col]
            $incoming = $map[$fieldName]
            if ([string]::IsNullOrEmpty($existing)) {
                $row[$col] = $incoming
            } elseif ($ReplaceExisting -and $existing -cne $incoming) {
                Write-Output "Replaced $lang/$fieldName (old length: $($existing.Length))"
                $row[$col] = $incoming
            }
        }
    }
}

$formattedRows = [System.Collections.Generic.List[string]]::new()
foreach ($row in $rows) {
    $cells = foreach ($c in $row) { Format-CsvCell -Value $c }
    $formattedRows.Add(($cells -join ','))
}
$outText = $formattedRows -join "`r`n"

# WINDOWS-STORE rule 8 safety guard: refuse bare LF or trailing newline.
for ($idx = 0; $idx -lt $outText.Length; $idx++) {
    if ($outText[$idx] -eq "`n" -and ($idx -eq 0 -or $outText[$idx - 1] -ne "`r")) {
        Write-Output 'Build-StoreListingCsv: FAIL (bare LF detected in output)'
        exit 1
    }
}
if ($outText.EndsWith("`r`n") -or $outText.EndsWith("`n")) {
    Write-Output 'Build-StoreListingCsv: FAIL (trailing newline detected in output)'
    exit 1
}

$outBytes = [Text.UTF8Encoding]::new($false).GetBytes($outText)
if (-not [string]::IsNullOrWhiteSpace($OutputPath)) {
    $outDir = Split-Path -Parent $OutputPath
    if ($outDir) { [void][IO.Directory]::CreateDirectory($outDir) }
    [IO.File]::WriteAllBytes($OutputPath, $outBytes)
}

if ($FillNothing) {
    $same = ($outBytes.Length -eq $exportBytes.Length)
    if ($same) {
        for ($i = 0; $i -lt $outBytes.Length; $i++) {
            if ($outBytes[$i] -ne $exportBytes[$i]) { $same = $false; break }
        }
    }
    if (-not $same) {
        Write-Output 'Build-StoreListingCsv: FAIL (-FillNothing round trip is not byte-identical)'
        exit 1
    }
    Write-Output 'Round trip is byte-identical'
} else {
    Write-Output "Build-StoreListingCsv: PASS (languages=$($shippedLangs -join ','))"
}
exit 0
