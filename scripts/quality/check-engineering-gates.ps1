#requires -Version 7.0
<#
.SYNOPSIS
    Fast engineering-discipline gate covering file-size ceiling, machine-generated smells,
    platform-specific defects, secret/token leaks, and SZA-SEC05 ignored-code hygiene.

.DESCRIPTION
    Checks declared source, script, resource, and config trees against KnC engineering
    discipline rules (`DEVELOPMENT.md`, `REPOSITORY_LAYOUT.md`, `NEW_PROJECT_CHECKLIST.md` s4).
    Supports diff-scoping via -ChangedFiles so unrelated WIP emits advisories (exit 3) while
    defects in changed files fail (exit 1).

    Exit codes:
      0  All engineering-discipline gates passed.
      1  One or more defects found in scope (or repo-wide when unscoped).
      2  Required inputs or allowlist could not be read or verified.
      3  Findings exist only outside -ChangedFiles (advisories).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $RepoRoot = '',
    [string[]] $ChangedFiles = @()
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
trap {
    Write-Output $_.Exception.Message
    Write-Output 'check-engineering-gates: COULD NOT VERIFY (unexpected gate error)'
    exit 2
}

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
} else {
    if (-not (Test-Path -LiteralPath $RepoRoot -PathType Container)) {
        Write-Output "Repository root not found: $RepoRoot"
        Write-Output 'check-engineering-gates: COULD NOT VERIFY (missing RepoRoot)'
        exit 2
    }
    $RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)
}

$allowlistRel = 'scripts/quality/engineering-gates-allowlist.json'
$allowlistPath = Join-Path $RepoRoot ($allowlistRel -replace '/', '\')
if (-not (Test-Path -LiteralPath $allowlistPath -PathType Leaf)) {
    Write-Output "Missing allowlist file: $allowlistPath"
    Write-Output 'check-engineering-gates: COULD NOT VERIFY (missing allowlist)'
    exit 2
}

try {
    $allowlist = Get-Content -LiteralPath $allowlistPath -Raw | ConvertFrom-Json
} catch {
    Write-Output "Invalid allowlist JSON: $($_.Exception.Message)"
    Write-Output 'check-engineering-gates: COULD NOT VERIFY (invalid allowlist)'
    exit 2
}

$sizeExceptions = @{}
foreach ($item in @($allowlist.sizeCeilingExceptions)) {
    if ($item.path) { $sizeExceptions[([string]$item.path -replace '\\', '/')] = [int]$item.maxLines }
}
$syntheticSecretSet = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
foreach ($item in @($allowlist.syntheticSecretFixtures)) {
    if ($item.path) { $null = $syntheticSecretSet.Add(([string]$item.path -replace '\\', '/')) }
}
$loggingAbstractionSet = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
foreach ($item in @($allowlist.loggingAbstractions)) {
    if ($item.path) { $null = $loggingAbstractionSet.Add(([string]$item.path -replace '\\', '/')) }
}
$localPathFixtureSet = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
foreach ($item in @($allowlist.localPathTestFixtures)) {
    if ($item.path) { $null = $localPathFixtureSet.Add(([string]$item.path -replace '\\', '/')) }
}

$normalizedChanged = @(
    $ChangedFiles |
        ForEach-Object { "$_" -split ',' } |
        ForEach-Object { ($_.Trim() -replace '\\', '/').TrimStart('./') } |
        Where-Object { $_ } |
        Sort-Object -Unique
)

Write-Output 'subject = KnC engineering gates (size ceiling, smells, platform defects, secrets, SZA-SEC05)'

$findings = [System.Collections.Generic.List[object]]::new()
function Add-GateFinding {
    param(
        [string] $Rule,
        [string] $Path,
        [string] $Message
    )
    $findings.Add([pscustomobject]@{
        Rule = $Rule
        Path = ($Path -replace '\\', '/')
        Message = $Message
    })
}

$isGit = Test-Path -LiteralPath (Join-Path $RepoRoot '.git')
$allRelFiles = [System.Collections.Generic.List[string]]::new()
$excludedDirRx = '(^|/)(build|\.gradle|\.kotlin|node_modules|dist|\.git|PLAN|temp|dev|logs|DOWNLOADS|\.secrets|content/knc26/OLD)(/|$)'

if ($isGit) {
    $gitFiles = @(& git -c core.quotepath=false -C $RepoRoot ls-files --cached --others --exclude-standard 2>$null)
    if ($LASTEXITCODE -ne 0) {
        Write-Output 'git ls-files failed'
        Write-Output 'check-engineering-gates: COULD NOT VERIFY (git index)'
        exit 2
    }
    foreach ($gf in $gitFiles) {
        $rel = ($gf -replace '\\', '/').Trim()
        if ($rel -and $rel -notmatch $excludedDirRx) {
            $allRelFiles.Add($rel)
        }
    }
} else {
    $skipDirs = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($d in @('build', '.gradle', '.kotlin', 'node_modules', 'dist', '.git', 'PLAN', 'temp', 'dev', 'logs', 'DOWNLOADS', '.secrets')) {
        $null = $skipDirs.Add($d)
    }
    $stack = [System.Collections.Generic.Stack[string]]::new()
    $stack.Push($RepoRoot)
    while ($stack.Count -gt 0) {
        $dir = $stack.Pop()
        foreach ($sub in [System.IO.Directory]::EnumerateDirectories($dir)) {
            $name = [System.IO.Path]::GetFileName($sub)
            if ($skipDirs.Contains($name)) { continue }
            $subRel = [System.IO.Path]::GetRelativePath($RepoRoot, $sub).Replace('\', '/')
            if ($subRel -eq 'content/knc26/OLD') { continue }
            $stack.Push($sub)
        }
        foreach ($f in [System.IO.Directory]::EnumerateFiles($dir)) {
            $rel = [System.IO.Path]::GetRelativePath($RepoRoot, $f).Replace('\', '/')
            $allRelFiles.Add($rel)
        }
    }
}

$allRelFiles = @($allRelFiles | Sort-Object -Unique)

# Build dynamic regexes so this gate script never flags itself on scans.
$emDashChar = [char]0x2014
$enDashChar = [char]0x2013
$longDashRx = "[$emDashChar$enDashChar]"
$drivePathRx = [regex]::new('(?i)(?:^|[^A-Za-z0-9_])[A-Z]:\\(?:' + 'Users|M' + 'IX|W' + 'EB|WIN' + 'DOWS)\\')
$secretRegex = [regex]::new(
    '(?:' +
    ('ghp_' + '[A-Za-z0-9]{36}') + '|' +
    ('github_pat_' + '[A-Za-z0-9_]{40,}') + '|' +
    ('AKIA' + '[0-9A-Z]{16}') + '|' +
    ('xox[baprs]-' + '[A-Za-z0-9-]{10,}') + '|' +
    ('AIza' + '[0-9A-Za-z_-]{35}') + '|' +
    ('-----BEGIN ' + '[A-Z ]*PRIVATE KEY-----') +
    ')',
    [System.Text.RegularExpressions.RegexOptions]::Compiled
)

$codeScopeRx = '^(?:(?:core|content|android|wear|desktop|web|scripts|tools)/|[^/]+$)'
$codeExtRx = '\.(kt|kts|java|ps1|py|js|ts)$'
$textExtRx = '\.(kt|kts|java|ps1|py|js|ts|json|yml|yaml|md|html|xml|properties)$'
$secretArtifactRx = '\.(jks|keystore|p12|pfx|pem|snk)$|(^|/)\.env$|(^|/)local\.properties$|(^|/)secrets?\.(json|ya?ml|txt)$'
$testPathRx = '/(?:commonTest|test|jsTest|androidHostTest|androidTest)/'

# Check 4a: .gitignore required leak globs
$giPath = Join-Path $RepoRoot '.gitignore'
if (-not (Test-Path -LiteralPath $giPath -PathType Leaf)) {
    Add-GateFinding -Rule 'SEC-GITIGNORE' -Path '.gitignore' -Message 'Missing .gitignore file.'
} else {
    $giText = [System.IO.File]::ReadAllText($giPath)
    foreach ($reqGlob in @('*.jks', '*.keystore', '*.p12', '*.pfx', '*.snk', '.env', '*token*', '*secret*')) {
        if ($giText -notmatch [regex]::Escape($reqGlob)) {
            Add-GateFinding -Rule 'SEC-GITIGNORE' -Path '.gitignore' -Message "Missing required secret leak glob '$reqGlob'."
        }
    }
}

foreach ($rel in $allRelFiles) {
    # Check 4b: tracked or non-ignored secret/signing artifacts
    if ($rel -match $secretArtifactRx) {
        Add-GateFinding -Rule 'SEC-ARTIFACT' -Path $rel -Message 'Secret or signing material must stay gitignored outside source.'
    }

    $isText = $rel -match $textExtRx
    $isCode = ($rel -match $codeExtRx) -and ($rel -match $codeScopeRx)
    if (-not $isText -and -not $isCode) { continue }

    $full = Join-Path $RepoRoot ($rel -replace '/', '\')
    if (-not [System.IO.File]::Exists($full)) { continue }

    $rawText = [System.IO.File]::ReadAllText($full)

    # Check 4c: credential literal scan
    if ($isText -and -not $syntheticSecretSet.Contains($rel)) {
        $secMatch = $secretRegex.Match($rawText)
        if ($secMatch.Success) {
            Add-GateFinding -Rule 'SEC-LITERAL' -Path $rel -Message 'Potential live secret literal detected.'
        }
    }

    # Check 3a: Android / Wear XML layout hardcoded colors
    if ($rel -match '^(?:android|wear)/src/main/res/layout/[^/]+\.xml$') {
        $xmlLines = $rawText -split "`r?`n"
        for ($li = 0; $li -lt $xmlLines.Count; $li++) {
            if ($xmlLines[$li] -match '#[0-9A-Fa-f]{6,8}\b') {
                Add-GateFinding -Rule 'PLAT-XML-COLOR' -Path $rel -Message "Line $($li + 1): hardcoded hex color literal in layout XML; use a named @color or ?attr resource."
                break
            }
        }
    }

    if (-not $isCode) { continue }

    $lineCount = if ($rawText.Length -eq 0) {
        0
    } else {
        $nlCount = $rawText.Length - $rawText.Replace("`n", '').Length
        if ($rawText.EndsWith("`n")) { $nlCount } else { $nlCount + 1 }
    }

    # Check 1: 1,500-line file-size ceiling
    $limit = if ($sizeExceptions.ContainsKey($rel)) { $sizeExceptions[$rel] } else { 1500 }
    if ($lineCount -gt $limit) {
        Add-GateFinding -Rule 'SIZE-CEILING' -Path $rel -Message "$lineCount lines exceeds $limit-line ceiling."
    }

    # Check 2e: typographic long dashes in code
    if ($rawText -match $longDashRx) {
        Add-GateFinding -Rule 'SMELL-DASH' -Path $rel -Message 'Typographic em/en-dash found in code file; use ASCII hyphen.'
    }

    # Kotlin-specific smells & platform checks
    if ($rel.EndsWith('.kt')) {
        $isTest = $rel -match $testPathRx
        if (-not $isTest -and $rawText -match '\b(?:TODO\s*\(|NotImplementedError\b)') {
            Add-GateFinding -Rule 'SMELL-STUB' -Path $rel -Message 'Shipped runtime stub (TODO() or NotImplementedError) in production Kotlin source.'
        }
        if ($rawText -match '(?s)\bcatch\s*\([^)]*\)\s*\{\s*\}') {
            Add-GateFinding -Rule 'SMELL-CATCH' -Path $rel -Message 'Empty catch block without recovery or logging.'
        }
        if ($rawText -match '\bGlobalScope\b') {
            Add-GateFinding -Rule 'SMELL-SCOPE' -Path $rel -Message 'Ambient GlobalScope usage; bind coroutines to an explicit lifecycle or scope.'
        }
        if (-not $loggingAbstractionSet.Contains($rel)) {
            if ($rawText -match 'android\.util\.Log') {
                Add-GateFinding -Rule 'SMELL-LOG' -Path $rel -Message 'Direct android.util.Log usage outside the project logging abstraction.'
            }
            if ($rawText -match '(?:\bSystem\.(?:out|err)\b|\.printStackTrace\s*\()') {
                Add-GateFinding -Rule 'SMELL-LOG' -Path $rel -Message 'Direct System.out/err or printStackTrace outside the project logging abstraction.'
            }
        }
        if ($rel -match '(?:Activity|Fragment)\.kt$' -and
            $rawText -match 'lifecycleScope\.launch' -and
            $rawText -match '\.collect(?:Latest)?\s*\{' -and
            $rawText -notmatch 'repeatOnLifecycle|flowWithLifecycle') {
            Add-GateFinding -Rule 'PLAT-LIFECYCLE-COLLECT' -Path $rel -Message 'lifecycleScope.launch collects a Flow without repeatOnLifecycle or flowWithLifecycle.'
        }
        if ($rawText -match '(?m)^\s*//\s*(?:increment|decrement|return|set)\s+[A-Za-z_][A-Za-z0-9_]*\s*$') {
            $lines = $rawText -split "`r?`n"
            for ($i = 0; $i -lt ($lines.Count - 1); $i++) {
                if ($lines[$i] -match '^\s*//\s*(?:increment|decrement|return|set)\s+([A-Za-z_][A-Za-z0-9_]*)\s*$') {
                    $id = [regex]::Escape($Matches[1])
                    if ($lines[$i + 1] -match "^\s*(?:$id\s*\+\+|\+\+\s*$id|$id\s*--|--\s*$id|return\s+$id\b|$id\s*=)") {
                        Add-GateFinding -Rule 'SMELL-TRIVIAL-COMMENT' -Path $rel -Message "Line $($i + 1): trivial comment restates adjacent statement."
                        break
                    }
                }
            }
        }
    }

    # PowerShell & tracked-script defects
    if ($rel -match '^(?:scripts|tools)/.*\.ps1$|^a\.ps1$') {
        $weToken = 'Write-' + 'Error'
        $weRx = '\b' + $weToken + '\b'
        if ($rawText.Contains($weToken) -and $rawText -match "(?m)^\s*\`$ErrorActionPreference\s*=\s*['`"]Stop['`"]") {
            $lines = $rawText -split "`r?`n"
            for ($i = 0; $i -lt $lines.Count; $i++) {
                $ln = $lines[$i]
                if ($ln -match '^\s*#') { continue }
                if ($ln -match $weRx -and $ln -notmatch '-ErrorAction\s+Continue') {
                    Add-GateFinding -Rule 'PLAT-PS-EXIT' -Path $rel -Message "Line $($i + 1): Write-Error under ErrorActionPreference=Stop without '-ErrorAction Continue' makes following exit unreachable."
                    break
                }
            }
        }
        if ($rawText -match '(?m)^\s*#\s*(?:increment|decrement|return|set)\s+\$?[A-Za-z_][A-Za-z0-9_]*\s*$') {
            $lines = $rawText -split "`r?`n"
            for ($i = 0; $i -lt ($lines.Count - 1); $i++) {
                if ($lines[$i] -match '^\s*#\s*(?:increment|decrement|return|set)\s+\$?([A-Za-z_][A-Za-z0-9_]*)\s*$') {
                    $id = [regex]::Escape($Matches[1])
                    if ($lines[$i + 1] -match "^\s*(?:\`$$id\s*\+\+|\+\+\s*\`$$id|\`$$id\s*--|--\s*\`$$id|return\s+\`$$id\b|\`$$id\s*=)") {
                        Add-GateFinding -Rule 'SMELL-TRIVIAL-COMMENT' -Path $rel -Message "Line $($i + 1): trivial comment restates adjacent statement."
                        break
                    }
                }
            }
        }
    }

    if (($rel -match '^(?:scripts|tools)/.*\.(?:ps1|py)$|^a\.ps1$') -and (-not $localPathFixtureSet.Contains($rel))) {
        if ($drivePathRx.IsMatch($rawText)) {
            $lines = $rawText -split "`r?`n"
            for ($i = 0; $i -lt $lines.Count; $i++) {
                if ($drivePathRx.IsMatch($lines[$i])) {
                    Add-GateFinding -Rule 'PLAT-LOCAL-PATH' -Path $rel -Message "Line $($i + 1): hardcoded local drive path in tracked script; compute from script location."
                    break
                }
            }
        }
    }
}

# Check 4d: SZA-SEC05 - ignored source file hidden by *token* or *secret* glob
if ($isGit) {
    $ignoredEntries = @(& git -c core.quotepath=false -C $RepoRoot ls-files --others --ignored --exclude-standard --directory 2>$null)
    if ($LASTEXITCODE -ne 0) {
        Write-Output 'git ls-files --ignored failed'
        Write-Output 'check-engineering-gates: COULD NOT VERIFY (git ignored scan)'
        exit 2
    }
    $hiddenCode = @($ignoredEntries | Where-Object { $_ -notmatch '/$' -and $_ -match $codeExtRx })
    if ($hiddenCode.Count -gt 0) {
        $ignoreRows = [System.Collections.Generic.List[string]]::new()
        for ($i = 0; $i -lt $hiddenCode.Count; $i += 40) {
            $batch = @($hiddenCode[$i..([Math]::Min($i + 39, $hiddenCode.Count - 1))])
            foreach ($row in @(& git -c core.quotepath=false -C $RepoRoot check-ignore -v -- @batch 2>$null)) {
                $ignoreRows.Add([string]$row)
            }
        }
        foreach ($row in $ignoreRows) {
            if ($row -match '^(?<src>[^:]*):(?<n>\d+):(?<pat>[^\t]*)\t(?<path>.*)$') {
                $ruleSrc = $Matches.src
                $ruleLine = $Matches.n
                $rulePat = $Matches.pat
                $hiddenPath = $Matches.path
                if ($ruleSrc -match '(^|[\\/])\.gitignore$' -and $rulePat -match '(?i)token|secret') {
                    Add-GateFinding -Rule 'SZA-SEC05' -Path $hiddenPath -Message "Source file hidden by '$rulePat' ($($ruleSrc):$ruleLine); add a narrow '!$hiddenPath' negation with a why-comment while keeping the broad glob."
                }
            }
        }
    }
}

$gateSelfEdited = ($normalizedChanged -contains 'scripts/quality/check-engineering-gates.ps1') -or
    ($normalizedChanged -contains $allowlistRel)
$useScoped = ($normalizedChanged.Count -gt 0) -and (-not $gateSelfEdited)

$inScope = [System.Collections.Generic.List[object]]::new()
$outOfScope = [System.Collections.Generic.List[object]]::new()
foreach ($f in $findings) {
    if (-not $useScoped -or ($f.Path -in $normalizedChanged)) {
        $inScope.Add($f)
    } else {
        $outOfScope.Add($f)
    }
}

if ($inScope.Count -gt 0) {
    foreach ($f in $inScope) {
        Write-Output "FAIL [$($f.Rule)] $($f.Path): $($f.Message)"
    }
    foreach ($f in $outOfScope) {
        Write-Output "ADVISORY [$($f.Rule)] $($f.Path): $($f.Message)"
    }
    Write-Output "check-engineering-gates: FAIL ($($inScope.Count) findings across $($allRelFiles.Count) files)"
    exit 1
}

if ($outOfScope.Count -gt 0) {
    foreach ($f in $outOfScope) {
        Write-Output "ADVISORY [$($f.Rule)] $($f.Path): $($f.Message)"
    }
    Write-Output "check-engineering-gates: PASS WITH ADVISORIES ($($outOfScope.Count) findings outside changed set)"
    exit 3
}

Write-Output "check-engineering-gates: PASS ($($allRelFiles.Count) files checked)"
exit 0
