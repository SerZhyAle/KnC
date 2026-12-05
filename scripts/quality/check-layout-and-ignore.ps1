#requires -Version 7.0
<#
.SYNOPSIS
    Fast gate checking KnC module layout, root files, zero rules outside core/, and .gitignore coverage.

.DESCRIPTION
    Verifies AC-LAYOUT (six modules included, KMP targets in core/, zero game-rule symbols
    outside core/), root contributor files, and every REPO-LAYOUT local-only role row via
    `git check-ignore -v --no-index` and `git ls-files`.

    Exit codes:
      0  All layout and ignore checks passed.
      1  One or more checks failed.
      2  A required input could not be inspected.
      3  Rule placement findings outside the explicitly named change.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string[]] $ChangedFiles,
    [switch] $RefreshBaseline
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
trap {
    Write-Output $_.Exception.Message
    Write-Output 'check-layout-and-ignore: COULD NOT VERIFY (layout inputs)'
    exit 2
}
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$failures = [System.Collections.Generic.List[string]]::new()
$advisories = [System.Collections.Generic.List[string]]::new()
Write-Output 'subject = KnC core, content and four client modules; source and ignore boundary'

# 1. Root contributor files
$requiredRootFiles = @(
    'README.md',
    'README_ru.md',
    'README_uk.md',
    'LICENSE',
    'CHANGELOG.md',
    '.gitignore',
    '.gitattributes',
    'a.ps1',
    'gradlew',
    'gradlew.bat',
    'settings.gradle.kts',
    'build.gradle.kts',
    'gradle.properties',
    'gradle/libs.versions.toml',
    'gradle/build-version-stamp.gradle.kts',
    'docs/README.md',
    'docs/document-corpus.json',
    'docs/DOCS_MAP.md'
)
foreach ($rel in $requiredRootFiles) {
    $full = Join-Path $repoRoot ($rel -replace '/', '\')
    if (-not (Test-Path -LiteralPath $full)) {
        $failures.Add("Missing root/build file: $rel")
    }
}

# 2. Six modules exist and are included in settings.gradle.kts
$settingsText = Get-Content -LiteralPath (Join-Path $repoRoot 'settings.gradle.kts') -Raw
$modules = @('core', 'content', 'android', 'wear', 'desktop', 'web')
foreach ($mod in $modules) {
    if (-not (Test-Path -LiteralPath (Join-Path $repoRoot $mod))) {
        $failures.Add("Missing module directory: $mod/")
    }
    if ($settingsText -notmatch [regex]::Escape("include("":$mod"")")) {
        $failures.Add("settings.gradle.kts does not include :$mod")
    }
}

# 3. core/ declares jvm, android, and js targets
$coreBuild = Get-Content -LiteralPath (Join-Path $repoRoot 'core\build.gradle.kts') -Raw
foreach ($target in @('android {', 'jvm {', 'js {')) {
    if ($coreBuild -notmatch [regex]::Escape($target)) {
        $failures.Add("core/build.gradle.kts missing KMP target block: $target")
    }
}

# 4. Zero game-rule files or symbols outside core/
$forbiddenRuleDeclarationPattern = '\b(class|object|interface|enum\s+class|sealed\s+interface)\s+(GameEngine|GameRulesEngine|GameBoardGenerator|BoardGenerator|TurnRules|GameScoring|GameLevelProgression|GameType|GameCell)\b'
$forbiddenRuleFileNames = @(
    'GameRulesEngine.kt',
    'GameBoardGenerator.kt',
    'GameScoring.kt',
    'GameLevelProgression.kt',
    'GameModels.kt',
    'GameStateSnapshot.kt'
)
$rulePaths = [System.Collections.Generic.List[string]]::new()
foreach ($clientMod in @('android', 'wear', 'desktop', 'web')) {
    $srcDir = Join-Path $repoRoot "$clientMod\src"
    if (Test-Path -LiteralPath $srcDir) {
        $codeFiles = Get-ChildItem -LiteralPath $srcDir -Recurse -File -Include '*.kt', '*.java'
        foreach ($cf in $codeFiles) {
            if ($cf.Name -in $forbiddenRuleFileNames -or
                (Select-String -LiteralPath $cf.FullName -Pattern $forbiddenRuleDeclarationPattern -Quiet)) {
                $rulePaths.Add(([IO.Path]::GetRelativePath($repoRoot, $cf.FullName) -replace '\\', '/'))
            }
        }
    }
}

# 5. Prove every REPO-LAYOUT local-only role row is ignored
$ignoreProbePaths = @(
    'CLAUDE.md',
    'AGENTS.md',
    'GEMINI.md',
    '.claude/probe',
    '.agents/probe',
    '.codex/probe',
    '.gemini/probe',
    'memory/MEMORY.md',
    '.scratchpad/probe',
    '.sza-canon.json',
    '.sza-profile.json',
    'docs/contracts/probe.md',
    'docs/DOCUMENT_REGISTRY.jsonl',
    'docs/releases/channels.json',
    'PLAN/probe.md',
    'dev/probe.md',
    'temp/probe.txt',
    'logs/probe.log',
    'DOWNLOADS/probe.apk',
    '.secrets/keystore.jks',
    'r0.ps1',
    'tools/harness.ps1',
    'test_media/probe.bin',
    'local.properties',
    '.env',
    'build/probe',
    '.gradle/probe',
    'node_modules/probe',
    'dist/probe'
)

Push-Location $repoRoot
try {
    $baselineRelative = 'scripts/quality/check-layout-and-ignore.baseline'
    $baselinePath = Join-Path $repoRoot $baselineRelative
    $accepted = @(Get-Content -LiteralPath $baselinePath)
    if (($accepted -join "`n") -cne (@($accepted | Sort-Object -Unique -CaseSensitive) -join "`n")) {
        $failures.Add('The rule-placement baseline must contain sorted unique paths.')
    }

    $committedRevision = & git rev-parse --verify --quiet 'HEAD^{commit}'
    $committed = @()
    if ($LASTEXITCODE -eq 0) {
        $baselineEntry = & git ls-tree --name-only $committedRevision -- $baselineRelative
        if ($LASTEXITCODE -ne 0) { throw 'git ls-tree could not locate the committed baseline.' }
        if ($baselineEntry) {
            $committed = @(& git show "${committedRevision}:$baselineRelative")
            if ($LASTEXITCODE -ne 0) { throw 'git show could not read the committed baseline.' }
        }
    } else {
        $branch = & git symbolic-ref --quiet HEAD
        if ($LASTEXITCODE -ne 0) { throw 'Could not resolve a commit or an unborn branch.' }
        & git show-ref --verify --quiet $branch
        if ($LASTEXITCODE -ne 1) { throw 'Could not establish an empty history for baseline bootstrap.' }
    }
    foreach ($path in $accepted) {
        if ($path -cnotin $committed) {
            $failures.Add("Rule-placement baseline added '$path'. Remove it or record explicitly reviewed debt in the committed baseline.")
        }
    }

    $scopeAll = -not $ChangedFiles -or
        @($ChangedFiles | Where-Object { $_ -in $baselineRelative, 'scripts/quality/check-layout-and-ignore.ps1' }).Count -gt 0
    foreach ($path in ($rulePaths | Sort-Object)) {
        if ($path -cin $accepted) {
            Write-Output "Accepted game-rule placement finding: $path"
        } elseif ($scopeAll -or $path -cin $ChangedFiles) {
            $failures.Add("Game-rule placement outside core/: $path")
        } else {
            $advisories.Add("Game-rule placement outside the named change: $path")
        }
    }

    # -n emits a row even for an unmatched path. Negative patterns also mean "not ignored".
    $ignoreRows = @(& git check-ignore -v -n --no-index -- @ignoreProbePaths)
    if ($LASTEXITCODE -notin 0,1 -or $ignoreRows.Count -ne $ignoreProbePaths.Count) {
        throw 'git check-ignore did not return one row per required probe.'
    }
    foreach ($row in $ignoreRows) {
        if ($row -match '^(::|.*?:[0-9]+:!)' -and $row -match "`t(.+)$") {
            $failures.Add("Not ignored by .gitignore: $($Matches[1])")
        }
    }
    $trackedLocal = & git ls-files -- CLAUDE.md AGENTS.md GEMINI.md .claude .agents .codex .gemini memory .scratchpad .sza-canon.json .sza-profile.json docs/contracts docs/DOCUMENT_REGISTRY.jsonl docs/releases PLAN dev temp logs DOWNLOADS .secrets r0.ps1 tools/harness.ps1 test_media
    if ($LASTEXITCODE -ne 0) { throw 'git ls-files could not verify the local-only boundary.' }
    if ($trackedLocal) {
        foreach ($tl in $trackedLocal) {
            $failures.Add("Local-only file is tracked in git index: $tl")
        }
    }
    if ($RefreshBaseline -and $failures.Count -eq 0 -and $advisories.Count -eq 0) {
        $remaining = @($accepted | Where-Object { $_ -cin $rulePaths })
        if ($remaining.Count -lt $accepted.Count) {
            $accepted | Where-Object { $_ -cnotin $remaining } | ForEach-Object { Write-Output "Pruned baseline: $_" }
            [IO.File]::WriteAllLines($baselinePath, [string[]]$remaining)
        }
    }
} finally {
    Pop-Location
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    $advisories | Write-Output
    Write-Output "check-layout-and-ignore: FAIL ($($failures.Count) findings)"
    exit 1
}

if ($advisories.Count -gt 0) {
    $advisories | Write-Output
    Write-Output "check-layout-and-ignore: PASS WITH ADVISORIES ($($advisories.Count) findings)"
    exit 3
}
Write-Output "check-layout-and-ignore: PASS ($($modules.Count) modules, $($ignoreProbePaths.Count) ignore probes verified)"
exit 0
