#requires -Version 7.0
<#
.SYNOPSIS
    Fast gate validating KnC canonical content sources, data-only mods, manifest hash, and generated platform parity.

.DESCRIPTION
    Validates content/svg/*.svg, content/strings/strings.json (13 locales, parity, house style),
    content/mods/*.json (allow-listed data-only schema, zero code/script), recomputes the canonical
    knc-content-manifest/1 and knc-rules-content/1 SHA-256 hashes, verifies zero hand-copied game
    assets/strings in platform src/ trees, and when generated build outputs exist checks cross-platform
    manifestHash parity across Android, Wear, Desktop, and Web.

    Exit codes:
      0  All content pipeline checks passed (and -SelfTest negative probes passed when requested).
      1  One or more validation or parity checks failed.
      2  A required input could not be inspected.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $UpdateHash,
    [switch] $SelfTest,
    [switch] $SourceOnly,
    [string] $ContentRootOverride = ''
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'check-content-pipeline: COULD NOT VERIFY (content inputs)'
    exit 2
}
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)

function Get-NormalizedText([string]$filePath) {
    $raw = [System.IO.File]::ReadAllText($filePath, $utf8NoBom)
    if ($raw.Length -gt 0 -and $raw[0] -eq [char]0xFEFF) {
        $raw = $raw.Substring(1)
    }
    return ($raw -replace "`r`n", "`n" -replace "`r", "`n")
}

function Get-Sha256Hex([string]$text) {
    $bytes = $utf8NoBom.GetBytes($text)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        return ([System.BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Invoke-ContentValidation {
    param(
        [string] $ContentDir,
        [string] $RepoRootForGenerated,
        [switch] $AllowHashUpdate,
        [switch] $SkipPlatformChecks,
        [switch] $SkipGeneratedChecks
    )

    $failures = [System.Collections.Generic.List[string]]::new()
    $svgDir = Join-Path $ContentDir 'svg'
    $stringsFile = Join-Path $ContentDir 'strings\strings.json'
    $modsDir = Join-Path $ContentDir 'mods'
    $propsFile = Join-Path $ContentDir 'content-version.properties'

    if (-not (Test-Path -LiteralPath $svgDir -PathType Container)) {
        $failures.Add("Missing directory: $svgDir")
        return @{ Failures = $failures; ManifestHash = ''; RulesContentHash = ''; AssetCount = 0; StringKeyCount = 0; ModCount = 0 }
    }
    if (-not (Test-Path -LiteralPath $stringsFile -PathType Leaf)) {
        $failures.Add("Missing strings table: $stringsFile")
        return @{ Failures = $failures; ManifestHash = ''; RulesContentHash = ''; AssetCount = 0; StringKeyCount = 0; ModCount = 0 }
    }
    if (-not (Test-Path -LiteralPath $modsDir -PathType Container)) {
        $failures.Add("Missing directory: $modsDir")
        return @{ Failures = $failures; ManifestHash = ''; RulesContentHash = ''; AssetCount = 0; StringKeyCount = 0; ModCount = 0 }
    }
    if (-not (Test-Path -LiteralPath $propsFile -PathType Leaf)) {
        $failures.Add("Missing properties file: $propsFile")
        return @{ Failures = $failures; ManifestHash = ''; RulesContentHash = ''; AssetCount = 0; StringKeyCount = 0; ModCount = 0 }
    }

    # Parse content-version.properties
    $propsLines = (Get-NormalizedText $propsFile) -split "`n"
    $declaredVersion = $null
    $declaredHash = $null
    foreach ($line in $propsLines) {
        if ($line -match '^contentVersion=(\d+)$') { $declaredVersion = [int]$Matches[1] }
        elseif ($line -match '^manifestHash=([0-9a-f]{64}|.+)$') { $declaredHash = $Matches[1].Trim() }
    }
    if ($null -eq $declaredVersion -or $declaredVersion -lt 1) {
        $failures.Add('content-version.properties must declare integer contentVersion >= 1')
    }
    if ([string]::IsNullOrWhiteSpace($declaredHash)) {
        $failures.Add('content-version.properties must declare manifestHash')
    }

    $canonicalEntries = [System.Collections.Generic.List[object]]::new()

    # Hash predecessor runtime assets as bytes, matching the Gradle generator.
    $legacyAssets = Join-Path $ContentDir 'knc26/public/assets'
    if (-not (Test-Path -LiteralPath $legacyAssets -PathType Container)) {
        $failures.Add("Missing legacy assets: $legacyAssets")
    } else {
        foreach ($file in (Get-ChildItem -LiteralPath $legacyAssets -Recurse -File)) {
            $rel = [IO.Path]::GetRelativePath($legacyAssets, $file.FullName).Replace('\', '/')
            $canonicalEntries.Add([pscustomobject]@{ rel = "knc26/assets/$rel"; sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant() })
        }
    }
    foreach ($name in @('visual-modes.json', 'stomp-sound.json')) {
        $file = Join-Path $ContentDir "knc26/$name"
        if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { $failures.Add("Missing legacy data: $file"); continue }
        try { $null = Get-Content -Raw -LiteralPath $file | ConvertFrom-Json } catch { $failures.Add("Invalid legacy JSON: $file") }
        $canonicalEntries.Add([pscustomobject]@{ rel = "knc26/$name"; sha256 = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() })
    }

    # 1. Validate SVGs
    $allSvgAreaFiles = Get-ChildItem -LiteralPath $svgDir -File | Sort-Object Name
    foreach ($f in $allSvgAreaFiles) {
        if ($f.Extension -ne '.svg') {
            $failures.Add("Non-SVG file in content/svg: $($f.Name)")
        }
    }
    $svgFiles = @($allSvgAreaFiles | Where-Object { $_.Extension -eq '.svg' })
    $svgIds = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
    if ($svgFiles.Count -eq 0) {
        $failures.Add('No .svg files found in content/svg')
    }

    $xmlSettings = [System.Xml.XmlReaderSettings]::new()
    $xmlSettings.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit

    foreach ($sf in $svgFiles) {
        $id = [System.IO.Path]::GetFileNameWithoutExtension($sf.Name)
        $null = $svgIds.Add($id)
        $norm = Get-NormalizedText $sf.FullName
        $sha = Get-Sha256Hex $norm
        $canonicalEntries.Add([pscustomobject]@{ rel = "svg/$($sf.Name)"; sha256 = $sha })

        try {
            $sr = [System.IO.StringReader]::new($norm)
            $xr = [System.Xml.XmlReader]::Create($sr, $xmlSettings)
            $doc = [System.Xml.XmlDocument]::new()
            $doc.Load($xr)
            $xr.Dispose()
            $sr.Dispose()

            $root = $doc.DocumentElement
            if ($null -eq $root -or $root.LocalName -ne 'svg') {
                $failures.Add("SVG $($sf.Name) root element must be <svg>")
                continue
            }
            $vb = $root.GetAttribute('viewBox')
            $vbParts = @($vb -split '[\s,]+' | Where-Object { $_ -ne '' })
            if ($vbParts.Count -ne 4) {
                $failures.Add("SVG $($sf.Name) missing 4-number viewBox")
            }

            $nodes = $doc.SelectNodes('//*')
            foreach ($node in $nodes) {
                $tag = $node.LocalName.ToLowerInvariant()
                if ($tag -in @('script', 'foreignobject')) {
                    $failures.Add("Forbidden <$tag> element in SVG $($sf.Name)")
                }
                foreach ($attr in $node.Attributes) {
                    $an = $attr.Name.ToLowerInvariant()
                    $av = $attr.Value.ToLowerInvariant()
                    if ($an.StartsWith('on')) {
                        $failures.Add("Forbidden event handler '$an' in SVG $($sf.Name)")
                    }
                    if ($av.Contains('javascript:') -or $av.Contains('data:text/html')) {
                        $failures.Add("Forbidden script URI in SVG $($sf.Name)")
                    }
                    if ($an -in @('href', 'xlink:href') -and ($av.StartsWith('http://') -or $av.StartsWith('https://'))) {
                        $failures.Add("Forbidden external URL in SVG $($sf.Name)")
                    }
                }
            }
        } catch {
            $failures.Add("Invalid XML in SVG $($sf.Name): $($_.Exception.Message)")
        }
    }

    # 2. Validate strings.json
    $stringsNorm = Get-NormalizedText $stringsFile
    $stringsSha = Get-Sha256Hex $stringsNorm
    $canonicalEntries.Add([pscustomobject]@{ rel = 'strings/strings.json'; sha256 = $stringsSha })

    $stringKeySet = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
    try {
        $stringsJson = $stringsNorm | ConvertFrom-Json -AsHashtable
        if ([int]$stringsJson['schemaVersion'] -ne 1) {
            $failures.Add("Unsupported strings.json schemaVersion: $($stringsJson['schemaVersion'])")
        }
        $defaultLocale = [string]$stringsJson['defaultLocale']
        $locales = @($stringsJson['locales'])
        $localeCodes = @($locales | ForEach-Object { [string]$_['code'] })
        if ($localeCodes.Count -lt 13) {
            $failures.Add("Expected at least 13 locales in strings.json, found $($localeCodes.Count)")
        }
        foreach ($reqLoc in @('en', 'ru', 'uk')) {
            if ($reqLoc -notin $localeCodes) {
                $failures.Add("strings.json missing required locale '$reqLoc'")
            }
        }
        if ($defaultLocale -notin $localeCodes) {
            $failures.Add("strings.json defaultLocale '$defaultLocale' not in locales")
        }

        $strTable = $stringsJson['strings']
        if ($null -eq $strTable -or $strTable.Count -eq 0) {
            $failures.Add('strings.json has empty strings map')
        } else {
            $placeholderRx = [regex]'%\d+\$[sd]'
            $sortedStringKeys = [string[]]@($strTable.Keys | ForEach-Object { [string]$_ })
            [Array]::Sort($sortedStringKeys, [System.StringComparer]::Ordinal)
            foreach ($key in $sortedStringKeys) {
                $null = $stringKeySet.Add([string]$key)
                $locMap = $strTable[$key]
                $baseText = [string]$locMap[$defaultLocale]
                $basePh = @($placeholderRx.Matches($baseText) | ForEach-Object { $_.Value } | Sort-Object) -join ','
                foreach ($lc in $localeCodes) {
                    if (-not $locMap.ContainsKey($lc) -or [string]::IsNullOrWhiteSpace([string]$locMap[$lc])) {
                        $failures.Add("strings.json missing or blank value for '$key' [$lc]")
                        continue
                    }
                    $val = [string]$locMap[$lc]
                    $locPh = @($placeholderRx.Matches($val) | ForEach-Object { $_.Value } | Sort-Object) -join ','
                    if ($locPh -ne $basePh) {
                        $failures.Add("Placeholder mismatch for '$key' [$lc]: expected [$basePh], got [$locPh]")
                    }
                    if ($lc -in @('en', 'ru', 'uk')) {
                        if ($val.Contains('...')) {
                            $failures.Add("House style violation (ellipsis '...') in '$key' [$lc]")
                        }
                        if ($val.IndexOf([char]0x2014) -ge 0 -or $val.IndexOf([char]0x2013) -ge 0) {
                            $failures.Add("House style violation (long dash) in '$key' [$lc]")
                        }
                    }
                }
            }
        }
    } catch {
        $failures.Add("Invalid JSON in strings.json: $($_.Exception.Message)")
    }

    # 3. Validate data-only mods
    $allModAreaFiles = Get-ChildItem -LiteralPath $modsDir -File | Sort-Object Name
    foreach ($f in $allModAreaFiles) {
        if ($f.Extension -ne '.json') {
            $failures.Add("Non-JSON file in content/mods (code/binary forbidden): $($f.Name)")
        }
    }
    $modFiles = @($allModAreaFiles | Where-Object { $_.Extension -eq '.json' })
    if ($modFiles.Count -eq 0) {
        $failures.Add('No mod .json files found in content/mods')
    }

    $allowedTopKeys = @(
        'schemaVersion', 'id', 'kind', 'official', 'affectsRules',
        'gameMode', 'nameKey', 'descriptionKey', 'theme', 'assets', 'helpStringKeys', 'provenance'
    )
    $forbiddenKeys = @(
        'code', 'script', 'eval', 'command', 'exec', 'wasm',
        'js', 'kotlin', 'class', 'jar', 'dex', 'plugin', 'hook', 'handler'
    )
    $forbiddenTokens = @('<script', 'javascript:', 'data:text/html')
    $forbiddenSuffixes = @('.kt', '.java', '.js', '.mjs', '.cjs', '.wasm', '.jar', '.dex', '.class', '.exe', '.dll', '.so', '.ps1', '.sh', '.bat', '.cmd')

    function Test-ModNode($node, [string]$fileName) {
        if ($node -is [System.Collections.IDictionary]) {
            foreach ($k in $node.Keys) {
                $ks = [string]$k
                if ($ks.ToLowerInvariant() -in $forbiddenKeys) {
                    $failures.Add("Forbidden code/script key '$ks' in mod $fileName")
                }
                Test-ModNode $node[$k] $fileName
            }
        } elseif ($node -is [System.Collections.IEnumerable] -and -not ($node -is [string])) {
            foreach ($item in $node) {
                Test-ModNode $item $fileName
            }
        } elseif ($node -is [string]) {
            $low = $node.ToLowerInvariant()
            foreach ($tok in $forbiddenTokens) {
                if ($low.Contains($tok)) {
                    $failures.Add("Forbidden script token '$tok' in mod $fileName")
                }
            }
            foreach ($suf in $forbiddenSuffixes) {
                if ($low.EndsWith($suf)) {
                    $failures.Add("Forbidden executable reference '$node' in mod $fileName")
                }
            }
        }
    }

    $ruleModEntries = [System.Collections.Generic.List[object]]::new()
    foreach ($mf in $modFiles) {
        $norm = Get-NormalizedText $mf.FullName
        $sha = Get-Sha256Hex $norm
        $rel = "mods/$($mf.Name)"
        $canonicalEntries.Add([pscustomobject]@{ rel = $rel; sha256 = $sha })

        try {
            $modObj = $norm | ConvertFrom-Json -AsHashtable
            foreach ($topKey in $modObj.Keys) {
                if ([string]$topKey -notin $allowedTopKeys) {
                    $failures.Add("Unsupported top-level key '$topKey' in mod $($mf.Name)")
                }
            }
            Test-ModNode $modObj $mf.Name

            if ([int]$modObj['schemaVersion'] -ne 1) {
                $failures.Add("Mod $($mf.Name) unsupported schemaVersion")
            }
            $modId = [string]$modObj['id']
            if ($modId -ne [System.IO.Path]::GetFileNameWithoutExtension($mf.Name)) {
                $failures.Add("Mod $($mf.Name) id '$modId' does not match file name")
            }
            if ([bool]$modObj['affectsRules']) {
                $ruleModEntries.Add([pscustomobject]@{ rel = $rel; sha256 = $sha })
            }
            foreach ($sk in @($modObj['nameKey'], $modObj['descriptionKey'])) {
                if (-not $stringKeySet.Contains([string]$sk)) {
                    $failures.Add("Mod $($mf.Name) references missing string '$sk'")
                }
            }
            if ($modObj['helpStringKeys'] -is [System.Collections.IDictionary]) {
                foreach ($hk in $modObj['helpStringKeys'].Values) {
                    if (-not $stringKeySet.Contains([string]$hk)) {
                        $failures.Add("Mod $($mf.Name) references missing help string '$hk'")
                    }
                }
            }
            if ($modObj['assets'] -is [System.Collections.IDictionary]) {
                foreach ($av in $modObj['assets'].Values) {
                    if ($null -ne $av -and -not $svgIds.Contains([string]$av)) {
                        $failures.Add("Mod $($mf.Name) references missing SVG asset '$av'")
                    }
                }
            }
        } catch {
            $failures.Add("Invalid JSON in mod $($mf.Name): $($_.Exception.Message)")
        }
    }

    # 4. Canonical manifestHash and rulesContentHash
    $sortedEntries = @($canonicalEntries)
    [Array]::Sort($sortedEntries, [System.Comparison[object]]{ param($a, $b) [System.StringComparer]::Ordinal.Compare($a.rel, $b.rel) })
    $effVersion = if ($null -ne $declaredVersion -and $declaredVersion -ge 1) { $declaredVersion } else { 1 }
    $preimage = "knc-content-manifest/1`ncontentVersion=$effVersion`n"
    foreach ($e in $sortedEntries) {
        $preimage += "$($e.rel) $($e.sha256)`n"
    }
    $computedManifestHash = Get-Sha256Hex $preimage

    $rulesPreimage = "knc-rules-content/1`ncontentVersion=$effVersion`n"
    if ($ruleModEntries.Count -eq 0) {
        $rulesPreimage += "rulesMods=none`n"
    } else {
        $sortedRuleMods = @($ruleModEntries)
        [Array]::Sort($sortedRuleMods, [System.Comparison[object]]{ param($a, $b) [System.StringComparer]::Ordinal.Compare($a.rel, $b.rel) })
        foreach ($rm in $sortedRuleMods) {
            $rulesPreimage += "$($rm.rel) $($rm.sha256)`n"
        }
    }
    $computedRulesHash = Get-Sha256Hex $rulesPreimage

    if ($AllowHashUpdate) {
        $newProps = "contentVersion=$effVersion`nmanifestHash=$computedManifestHash`n"
        [System.IO.File]::WriteAllText($propsFile, $newProps, $utf8NoBom)
        $declaredHash = $computedManifestHash
    } elseif ($declaredHash -ne $computedManifestHash) {
        $failures.Add("manifestHash mismatch: content-version.properties has '$declaredHash', computed '$computedManifestHash'")
    }

    # 5. Platform checks: zero hand-copied game assets/strings + cross-platform generated hash parity
    if (-not $SkipPlatformChecks -and $RepoRootForGenerated) {
        foreach ($client in @('android', 'wear', 'desktop', 'web')) {
            $clientSrc = Join-Path $RepoRootForGenerated "$client\src"
            if (Test-Path -LiteralPath $clientSrc) {
                $dupAssets = Get-ChildItem -LiteralPath $clientSrc -Recurse -File -ErrorAction SilentlyContinue |
                    Where-Object {
                        $_.Name -match '^(bg_game_|ic_game_|ic_widget_game_|ic_app_game|strings_game\.xml|strings_knc_content\.xml)' -or
                        $_.FullName -match '[\\/](knc-content)[\\/]'
                    }
                foreach ($da in $dupAssets) {
                    $failures.Add("Hand-copied content file outside content/: $($da.FullName)")
                }
            }
        }

        # Check generated outputs when present (skip when updating hash before compile)
        if (-not $AllowHashUpdate -and -not $SkipGeneratedChecks) {
        $generatedInfo = Join-Path $RepoRootForGenerated 'content\build\generated\kncContent\commonMain\kotlin\com\sza\knc\content\ContentBuildInfo.kt'
        if (Test-Path -LiteralPath $generatedInfo) {
            $infoText = Get-NormalizedText $generatedInfo
            if ($infoText -notmatch "CONTENT_MANIFEST_HASH: String = `"$computedManifestHash`"") {
                $failures.Add("ContentBuildInfo.kt manifestHash does not match $computedManifestHash")
            }
            if ($infoText -notmatch "RULES_CONTENT_HASH: String = `"$computedRulesHash`"") {
                $failures.Add("ContentBuildInfo.kt rulesContentHash does not match $computedRulesHash")
            }
        }

        $manifestPaths = @()
        $contentBuildRoot = Join-Path $RepoRootForGenerated 'content\build'
        if (Test-Path -LiteralPath $contentBuildRoot) {
            $manifestPaths += Get-ChildItem -LiteralPath $contentBuildRoot -Recurse -File -Filter 'manifest.json' -ErrorAction SilentlyContinue |
                Where-Object { $_.Directory.Name -eq 'knc-content' }
        }
        $webBuildRoot = Join-Path $RepoRootForGenerated 'web\build'
        if (Test-Path -LiteralPath $webBuildRoot) {
            $manifestPaths += Get-ChildItem -LiteralPath $webBuildRoot -Recurse -File -Filter 'manifest.json' -ErrorAction SilentlyContinue |
                Where-Object { $_.Directory.Name -eq 'knc-content' }
        }
        foreach ($mp in $manifestPaths) {
            try {
                $mObj = (Get-NormalizedText $mp.FullName) | ConvertFrom-Json -AsHashtable
                if ([string]$mObj['manifestHash'] -ne $computedManifestHash) {
                    $failures.Add("Generated manifestHash mismatch in $($mp.FullName): $($mObj['manifestHash'])")
                }
                if ([int]$mObj['contentVersion'] -ne $effVersion) {
                    $failures.Add("Generated contentVersion mismatch in $($mp.FullName): $($mObj['contentVersion'])")
                }
            } catch {
                $failures.Add("Unreadable generated manifest $($mp.FullName): $($_.Exception.Message)")
            }
        }

        # Check Android generated VectorDrawables and 13-locale strings if present
        $androidGenRes = Join-Path $RepoRootForGenerated 'content\build\generated\res'
        if (Test-Path -LiteralPath $androidGenRes) {
            $drawables = @(Get-ChildItem -LiteralPath $androidGenRes -Recurse -File -Filter '*.xml' | Where-Object { $_.Directory.Name -eq 'drawable' })
            $strFiles = @(Get-ChildItem -LiteralPath $androidGenRes -Recurse -File -Filter 'strings_knc_content.xml')
            if ($drawables.Count -ne $svgFiles.Count) {
                $failures.Add("Expected $($svgFiles.Count) generated Android VectorDrawables under content/build/generated/res, found $($drawables.Count)")
            }
            if ($strFiles.Count -ne 13) {
                $failures.Add("Expected 13 generated Android locale strings_knc_content.xml files, found $($strFiles.Count)")
            }
        }

        foreach ($bcRel in @(
            'android\build\generated\source\buildConfig\debug\com\sza\knc\android\BuildConfig.java',
            'wear\build\generated\source\buildConfig\debug\com\sza\knc\wear\BuildConfig.java'
        )) {
            $bcPath = Join-Path $RepoRootForGenerated $bcRel
            if (Test-Path -LiteralPath $bcPath) {
                $bcText = Get-NormalizedText $bcPath
                if ($bcText -notmatch "CONTENT_MANIFEST_HASH = `"$computedManifestHash`"") {
                    $failures.Add("$bcRel missing or mismatched CONTENT_MANIFEST_HASH")
                }
            }
        }

        $desktopInfo = Join-Path $RepoRootForGenerated 'desktop\build\generated\kncDesktop\kotlin\com\sza\knc\desktop\DesktopBuildInfo.kt'
        if (Test-Path -LiteralPath $desktopInfo) {
            $dText = Get-NormalizedText $desktopInfo
            if ($dText -notmatch "CONTENT_MANIFEST_HASH: String = `"$computedManifestHash`"") {
                $failures.Add('DesktopBuildInfo.kt missing or mismatched CONTENT_MANIFEST_HASH')
            }
        }

        $webInfo = Join-Path $RepoRootForGenerated 'web\build\generated\kncWeb\jsMain\kotlin\com\sza\knc\web\WebBuildInfo.kt'
        if (Test-Path -LiteralPath $webInfo) {
            $wText = Get-NormalizedText $webInfo
            if ($wText -notmatch "CONTENT_MANIFEST_HASH: String = `"$computedManifestHash`"") {
                $failures.Add('WebBuildInfo.kt missing or mismatched CONTENT_MANIFEST_HASH')
            }
        }
        }
    }

    return @{
        Failures = $failures
        ManifestHash = $computedManifestHash
        RulesContentHash = $computedRulesHash
        AssetCount = $svgFiles.Count
        StringKeyCount = $stringKeySet.Count
        ModCount = $modFiles.Count
    }
}

$targetContentDir = if ($ContentRootOverride) { $ContentRootOverride } else { Join-Path $repoRoot 'content' }
if ($SourceOnly) {
    Write-Output 'subject = KnC canonical content and four client source trees'
} else {
    Write-Output 'subject = KnC canonical content, four client source trees and available generated outputs'
}
$mainResult = Invoke-ContentValidation -ContentDir $targetContentDir -RepoRootForGenerated $repoRoot -AllowHashUpdate:$UpdateHash -SkipGeneratedChecks:$SourceOnly

if ($mainResult.Failures.Count -gt 0) {
    foreach ($f in $mainResult.Failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "check-content-pipeline: FAIL ($($mainResult.Failures.Count) findings)"
    exit 1
}

if ($SelfTest) {
    $selfTestRoot = Join-Path $repoRoot 'temp\KNCGAM-0004\selftest'
    if (Test-Path -LiteralPath $selfTestRoot) {
        Remove-Item -LiteralPath $selfTestRoot -Recurse -Force
    }
    try {
        New-Item -ItemType Directory -Force -Path $selfTestRoot | Out-Null
        foreach ($sub in @('svg', 'strings', 'mods')) {
            Copy-Item -LiteralPath (Join-Path $targetContentDir $sub) -Destination (Join-Path $selfTestRoot $sub) -Recurse -Force
        }
        New-Item -ItemType Directory -Force -Path (Join-Path $selfTestRoot 'knc26/public') | Out-Null
        Copy-Item -LiteralPath (Join-Path $targetContentDir 'knc26/public/assets') -Destination (Join-Path $selfTestRoot 'knc26/public/assets') -Recurse
        Copy-Item -LiteralPath (Join-Path $targetContentDir 'knc26/visual-modes.json'), (Join-Path $targetContentDir 'knc26/stomp-sound.json') -Destination (Join-Path $selfTestRoot 'knc26')
        Copy-Item -LiteralPath (Join-Path $targetContentDir 'content-version.properties') -Destination (Join-Path $selfTestRoot 'content-version.properties') -Force

        # Inject forbidden mod script key
        $evilMod = '{"schemaVersion":1,"id":"evil","kind":"visual-skin","official":false,"affectsRules":false,"gameMode":"CLASSIC","nameKey":"game_mode_classic","descriptionKey":"game_help_intro","script":"alert(1)"}'
        [System.IO.File]::WriteAllText((Join-Path $selfTestRoot 'mods\evil.json'), $evilMod, $utf8NoBom)

        # Inject forbidden SVG <script> element
        $evilSvg = '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24"><script>alert(1)</script><path d="M0,0 L24,24" fill="#000000"/></svg>'
        [System.IO.File]::WriteAllText((Join-Path $selfTestRoot 'svg\evil.svg'), $evilSvg, $utf8NoBom)

        $negResult = Invoke-ContentValidation -ContentDir $selfTestRoot -RepoRootForGenerated '' -SkipPlatformChecks
        $sawModScriptFail = $negResult.Failures | Where-Object { $_ -match 'Forbidden code/script key' }
        $sawSvgScriptFail = $negResult.Failures | Where-Object { $_ -match 'Forbidden <script> element' }
        if (-not $sawModScriptFail -or -not $sawSvgScriptFail) {
            Write-Output 'check-content-pipeline: FAIL (negative probes did not trigger expected mod/SVG script rejections)'
            exit 1
        }
        Write-Host 'check-content-pipeline SelfTest: PASS (rejected injected mod script key and SVG <script>)' -ForegroundColor Green
    } finally {
        if (Test-Path -LiteralPath $selfTestRoot) {
            Remove-Item -LiteralPath $selfTestRoot -Recurse -Force
        }
    }
}

Write-Output "check-content-pipeline: PASS ($($mainResult.AssetCount) SVGs, $($mainResult.StringKeyCount) strings x 13 locales, $($mainResult.ModCount) data-only mods, hash=$($mainResult.ManifestHash.Substring(0, 12)))"
exit 0
