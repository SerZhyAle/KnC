#requires -Version 7.0
<#
    Add or update one canonical shared string from a UTF-8 JSON object keyed by locale.
    Example: pwsh -NoProfile -File scripts/utils/set-content-string.ps1 -Key game_title -TranslationsFile temp/translations.json
    Exit 0: saved or already current. Exit 1: the update was refused or failed.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)][ValidatePattern('^[a-z][a-z0-9_]*$', Options = 'None')][string] $Key,
    [Parameter(Mandatory)][string] $TranslationsFile,
    [string] $ContentRoot
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).ProviderPath
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$lock = $null
$stage = $null

try {
    if (-not $ContentRoot) { $ContentRoot = Join-Path $repo 'content' }
    $content = (Resolve-Path -LiteralPath $ContentRoot).ProviderPath
    $tablePath = Join-Path $content 'strings/strings.json'
    $hashPath = Join-Path $content 'content-version.properties'
    $temp = (New-Item -ItemType Directory -Force -Path (Join-Path $repo 'temp')).FullName
    $lock = [IO.File]::Open((Join-Path $temp 'set-content-string.lock'), 'OpenOrCreate', 'ReadWrite', 'None')

    $original = [IO.File]::ReadAllText($tablePath, $utf8)
    $table = ConvertFrom-Json -AsHashtable -InputObject $original
    $hashBefore = [IO.File]::ReadAllBytes($hashPath)
    $localeCodes = @($table.locales | ForEach-Object { $_.code })
    $inputPath = (Resolve-Path -LiteralPath $TranslationsFile).ProviderPath
    $translations = ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText($inputPath, $utf8))
    if ($translations -isnot [System.Collections.IDictionary]) { throw 'Translations must be a JSON object.' }
    $localesDiffer = Compare-Object -CaseSensitive -ReferenceObject $localeCodes -DifferenceObject @($translations.Keys)
    if ($localesDiffer) { throw "Supply exactly these locales: $($localeCodes -join ', ')." }

    $row = [ordered]@{}
    foreach ($code in $localeCodes) {
        $translation = $translations[$code]
        if ($translation -isnot [string] -or [string]::IsNullOrWhiteSpace($translation)) {
            throw "Translation for '$code' must be a non-empty string."
        }
        $row[$code] = $translation
    }

    $newline = if ($original.Contains("`r`n")) { "`r`n" } else { "`n" }
    $normalized = $original.Replace("`r`n", "`n")
    $formatted = (ConvertTo-Json -Depth 10 -InputObject $table).Replace("`r`n", "`n") + "`n"
    if ($normalized -cne $formatted) {
        throw 'The catalog has unexpected JSON formatting. Preserve its existing formatting before editing a key.'
    }
    $table.strings[$Key] = $row
    $updated = ((ConvertTo-Json -Depth 10 -InputObject $table).Replace("`r`n", "`n") + "`n").Replace("`n", $newline)
    if ($updated -ceq $original) {
        Write-Output "set-content-string: PASS ($Key already current)"
        exit 0
    }

    $stage = (New-Item -ItemType Directory -Path (Join-Path $temp "string-edit-$([guid]::NewGuid().ToString('N'))")).FullName
    Copy-Item -LiteralPath (Join-Path $content 'svg'), (Join-Path $content 'mods') -Destination $stage -Recurse
    $stageLegacy = (New-Item -ItemType Directory -Force -Path (Join-Path $stage 'knc26')).FullName
    $stageLegacyPublic = (New-Item -ItemType Directory -Force -Path (Join-Path $stageLegacy 'public')).FullName
    Copy-Item -LiteralPath (Join-Path $content 'knc26/public/assets') -Destination $stageLegacyPublic -Recurse
    Copy-Item -LiteralPath (Join-Path $content 'knc26/visual-modes.json'), (Join-Path $content 'knc26/stomp-sound.json') -Destination $stageLegacy
    $stageStrings = (New-Item -ItemType Directory -Path (Join-Path $stage 'strings')).FullName
    $stagedTable = Join-Path $stageStrings 'strings.json'
    $stagedHash = Join-Path $stage 'content-version.properties'
    [IO.File]::WriteAllText($stagedTable, $updated, $utf8)
    [IO.File]::WriteAllBytes($stagedHash, $hashBefore)

    & (Join-Path $repo 'scripts/quality/check-content-pipeline.ps1') -SourceOnly -UpdateHash -ContentRootOverride $stage
    if ($LASTEXITCODE -ne 0) { throw 'The staged strings failed content validation.' }
    if ([IO.File]::ReadAllText($tablePath, $utf8) -cne $original -or
        [Convert]::ToBase64String([IO.File]::ReadAllBytes($hashPath)) -cne [Convert]::ToBase64String($hashBefore)) {
        throw 'The live catalog or manifest hash changed during validation. Retry against the current files.'
    }

    [IO.File]::Move($stagedHash, $hashPath, $true)
    try {
        [IO.File]::Move($stagedTable, $tablePath, $true)
    } catch {
        [IO.File]::WriteAllBytes($stagedHash, $hashBefore)
        [IO.File]::Move($stagedHash, $hashPath, $true)
        throw
    }
    Write-Output "set-content-string: PASS ($Key saved)"
    exit 0
} catch {
    Write-Output "set-content-string: FAIL ($($_.Exception.Message))"
    exit 1
} finally {
    if ($stage -and (Split-Path -Parent $stage) -eq $temp) {
        Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction SilentlyContinue
    }
    if ($lock) { $lock.Dispose() }
}
