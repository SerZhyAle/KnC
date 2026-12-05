#requires -Version 7.0
<#
.SYNOPSIS
    Self-test suite for scripts/quality/check-engineering-gates.ps1 using isolated temp fixtures.

.DESCRIPTION
    Exercises passing and failing fixtures in-process for size ceiling, machine-generated smells,
    platform-specific recurring defects, secret/token leaks, SZA-SEC05 ignored-code hygiene,
    diff-scoping advisories, and missing-input COULD NOT VERIFY handling.

    Exit codes:
      0  All fixture cases passed.
      1  One or more fixture assertions failed.
      2  Test harness failed unexpectedly.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-engineering-gates: COULD NOT VERIFY (fixture setup error)'
    exit 2
}

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..'))
$gateScript = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\check-engineering-gates.ps1'))
if (-not (Test-Path -LiteralPath $gateScript -PathType Leaf)) {
    Write-Output "Missing gate script: $gateScript"
    Write-Output 'test-engineering-gates: COULD NOT VERIFY (missing gate script)'
    exit 2
}

$tempBase = Join-Path $repoRoot "temp\scratch\eng-gates-test-$PID"
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$failures = [System.Collections.Generic.List[string]]::new()
$cases = 0

Write-Output 'subject = KnC engineering-discipline gate fixture assertions'

function New-CleanFixture([string]$dir, [string]$allowlistJson = '') {
    $null = [System.IO.Directory]::CreateDirectory($dir)
    $null = [System.IO.Directory]::CreateDirectory((Join-Path $dir 'scripts\quality'))
    $null = [System.IO.Directory]::CreateDirectory((Join-Path $dir 'core\src\commonMain\kotlin'))
    $null = [System.IO.Directory]::CreateDirectory((Join-Path $dir 'android\src\main\res\layout'))
    [System.IO.File]::WriteAllText((Join-Path $dir '.gitignore'), "*.jks`n*.keystore`n*.p12`n*.pfx`n*.snk`n.env`n*token*`n*secret*`n", $utf8NoBom)
    if (-not $allowlistJson) {
        $allowlistJson = '{"schemaVersion":"1","sizeCeilingExceptions":[],"syntheticSecretFixtures":[],"loggingAbstractions":[]}'
    }
    [System.IO.File]::WriteAllText((Join-Path $dir 'scripts\quality\engineering-gates-allowlist.json'), $allowlistJson, $utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $dir 'core\src\commonMain\kotlin\Clean.kt'), "package com.sza.knc.core`nclass Clean`n", $utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $dir 'android\src\main\res\layout\clean.xml'), "<FrameLayout android:background=`"@color/knc_primary`" />`n", $utf8NoBom)
}

function Assert-GateExit {
    param(
        [string] $CaseName,
        [int] $ExpectedExit,
        [string] $ExpectedPattern,
        [string] $FixtureRoot,
        [string[]] $ChangedFiles = @()
    )
    $script:cases++
    $global:LASTEXITCODE = $null
    $params = @{ RepoRoot = $FixtureRoot }
    if ($ChangedFiles.Count -gt 0) { $params.ChangedFiles = $ChangedFiles }
    $out = @(& $gateScript @params *>&1 | ForEach-Object { [string]$_ })
    $actualExit = $LASTEXITCODE
    $tail = if ($out.Count -gt 0) { $out[-1] } else { '' }
    $joined = $out -join "`n"
    if ($actualExit -ne $ExpectedExit -or ($ExpectedPattern -and $joined -notmatch $ExpectedPattern)) {
        $script:failures.Add("$CaseName expected exit=$ExpectedExit pattern='$ExpectedPattern', got exit=$actualExit tail='$tail'")
    }
}

try {
    if (Test-Path -LiteralPath $tempBase) { Remove-Item -LiteralPath $tempBase -Recurse -Force }

    # 1. Clean baseline
    $d1 = Join-Path $tempBase 'clean'
    New-CleanFixture $d1
    Assert-GateExit -CaseName 'clean-baseline' -ExpectedExit 0 -ExpectedPattern 'check-engineering-gates: PASS' -FixtureRoot $d1

    # 2. Size ceiling: 1500 pass, 1501 fail, 1501 allowlisted pass
    $d2 = Join-Path $tempBase 'size'
    New-CleanFixture $d2
    $bigPath = Join-Path $d2 'core\src\commonMain\kotlin\Big.kt'
    [System.IO.File]::WriteAllLines($bigPath, [string[]]@('package com.sza.knc.core') + (1..1499 | ForEach-Object { "val x$_ = $_" }), $utf8NoBom)
    Assert-GateExit -CaseName 'size-1500-pass' -ExpectedExit 0 -ExpectedPattern 'check-engineering-gates: PASS' -FixtureRoot $d2
    [System.IO.File]::WriteAllLines($bigPath, [string[]]@('package com.sza.knc.core') + (1..1500 | ForEach-Object { "val x$_ = $_" }), $utf8NoBom)
    Assert-GateExit -CaseName 'size-1501-fail' -ExpectedExit 1 -ExpectedPattern 'SIZE-CEILING' -FixtureRoot $d2
    $allowSize = '{"schemaVersion":"1","sizeCeilingExceptions":[{"path":"core/src/commonMain/kotlin/Big.kt","maxLines":1505,"reason":"fixture"}],"syntheticSecretFixtures":[],"loggingAbstractions":[]}'
    [System.IO.File]::WriteAllText((Join-Path $d2 'scripts\quality\engineering-gates-allowlist.json'), $allowSize, $utf8NoBom)
    Assert-GateExit -CaseName 'size-1501-allowlist-pass' -ExpectedExit 0 -ExpectedPattern 'check-engineering-gates: PASS' -FixtureRoot $d2

    # 3. Smells: TODO(), empty catch, GlobalScope, android.util.Log, em-dash, trivial comment
    $smells = @(
        @{ Name = 'smell-todo'; Body = "fun f() { TO" + "DO(`"x`") }"; Pat = 'SMELL-STUB' },
        @{ Name = 'smell-catch'; Body = "fun f() { try { } catch (e: Exception) { } }"; Pat = 'SMELL-CATCH' },
        @{ Name = 'smell-globalscope'; Body = "fun f() { val s = Global" + "Scope }"; Pat = 'SMELL-SCOPE' },
        @{ Name = 'smell-log'; Body = "import android.util." + "Log`nfun f() { Log.d(`"a`", `"b`") }"; Pat = 'SMELL-LOG' },
        @{ Name = 'smell-emdash'; Body = ("// note " + [char]0x2014 + " bad`nclass A"); Pat = 'SMELL-DASH' },
        @{ Name = 'smell-trivial-comment'; Body = "fun f() {`n  var count = 0`n  // increment count`n  count++`n}"; Pat = 'SMELL-TRIVIAL-COMMENT' }
    )
    foreach ($sm in $smells) {
        $ds = Join-Path $tempBase $sm.Name
        New-CleanFixture $ds
        [System.IO.File]::WriteAllText((Join-Path $ds 'core\src\commonMain\kotlin\Smell.kt'), "package com.sza.knc.core`n$($sm.Body)`n", $utf8NoBom)
        Assert-GateExit -CaseName $sm.Name -ExpectedExit 1 -ExpectedPattern $sm.Pat -FixtureRoot $ds
    }

    # 4. Platform defects: XML hex color, PS1 unreachable exit, local drive path
    $dp1 = Join-Path $tempBase 'plat-xml'
    New-CleanFixture $dp1
    [System.IO.File]::WriteAllText((Join-Path $dp1 'android\src\main\res\layout\bad.xml'), "<FrameLayout android:background=`"#FF112233`" />`n", $utf8NoBom)
    Assert-GateExit -CaseName 'plat-xml-color-fail' -ExpectedExit 1 -ExpectedPattern 'PLAT-XML-COLOR' -FixtureRoot $dp1

    $dp2 = Join-Path $tempBase 'plat-ps'
    New-CleanFixture $dp2
    $psStop = "`$ErrorActionPreference = 'Stop'`n"
    $weCmd = 'Write-' + 'Error'
    [System.IO.File]::WriteAllText((Join-Path $dp2 'scripts\bad.ps1'), ($psStop + "$weCmd 'boom'`nexit 1`n"), $utf8NoBom)
    Assert-GateExit -CaseName 'plat-ps-exit-fail' -ExpectedExit 1 -ExpectedPattern 'PLAT-PS-EXIT' -FixtureRoot $dp2
    [System.IO.File]::WriteAllText((Join-Path $dp2 'scripts\bad.ps1'), ($psStop + "$weCmd 'boom' -ErrorAction Continue`nexit 1`n"), $utf8NoBom)
    Assert-GateExit -CaseName 'plat-ps-exit-pass' -ExpectedExit 0 -ExpectedPattern 'check-engineering-gates: PASS' -FixtureRoot $dp2

    $dp3 = Join-Path $tempBase 'plat-path'
    New-CleanFixture $dp3
    $badDrive = 'C:\' + 'Users\' + 'demo\file.txt'
    [System.IO.File]::WriteAllText((Join-Path $dp3 'scripts\local.ps1'), "`$p = '$badDrive'`n", $utf8NoBom)
    Assert-GateExit -CaseName 'plat-local-path-fail' -ExpectedExit 1 -ExpectedPattern 'PLAT-LOCAL-PATH' -FixtureRoot $dp3

    # 5. Secrets & SZA-SEC05
    $ds1 = Join-Path $tempBase 'sec-lit'
    New-CleanFixture $ds1
    $fakePat = 'ghp_' + ('A1b2C3d4E5f6' * 3)
    [System.IO.File]::WriteAllText((Join-Path $ds1 'core\src\commonMain\kotlin\Leak.kt'), "const val K = `"$fakePat`"`n", $utf8NoBom)
    Assert-GateExit -CaseName 'sec-literal-fail' -ExpectedExit 1 -ExpectedPattern 'SEC-LITERAL' -FixtureRoot $ds1

    $ds2 = Join-Path $tempBase 'sec-art'
    New-CleanFixture $ds2
    [System.IO.File]::WriteAllText((Join-Path $ds2 'release.keystore'), "dummy`n", $utf8NoBom)
    Assert-GateExit -CaseName 'sec-artifact-fail' -ExpectedExit 1 -ExpectedPattern 'SEC-ARTIFACT' -FixtureRoot $ds2

    # SZA-SEC05 git fixture (single git init)
    $dg = Join-Path $tempBase 'sec05-git'
    New-CleanFixture $dg
    $null = & git init -q $dg
    [System.IO.File]::WriteAllText((Join-Path $dg 'core\src\commonMain\kotlin\UiSizeTokens.kt'), "package com.sza.knc.core`nobject UiSizeTokens`n", $utf8NoBom)
    Assert-GateExit -CaseName 'sec05-hidden-code-fail' -ExpectedExit 1 -ExpectedPattern 'SZA-SEC05' -FixtureRoot $dg
    [System.IO.File]::AppendAllText((Join-Path $dg '.gitignore'), "# Design tokens belong to product source`n!core/src/commonMain/kotlin/UiSizeTokens.kt`n", $utf8NoBom)
    Assert-GateExit -CaseName 'sec05-negated-code-pass' -ExpectedExit 0 -ExpectedPattern 'check-engineering-gates: PASS' -FixtureRoot $dg

    # 6. Diff-scoping: advisory exit 3 when untouched file fails, exit 1 when touched
    $dd = Join-Path $tempBase 'diff-scope'
    New-CleanFixture $dd
    [System.IO.File]::WriteAllText((Join-Path $dd 'core\src\commonMain\kotlin\Untouched.kt'), "package com.sza.knc.core`nfun f() { TO" + "DO(`"x`") }`n", $utf8NoBom)
    Assert-GateExit -CaseName 'diff-scope-advisory' -ExpectedExit 3 -ExpectedPattern 'PASS WITH ADVISORIES' -FixtureRoot $dd -ChangedFiles @('core/src/commonMain/kotlin/Clean.kt')
    Assert-GateExit -CaseName 'diff-scope-fail' -ExpectedExit 1 -ExpectedPattern 'check-engineering-gates: FAIL' -FixtureRoot $dd -ChangedFiles @('core/src/commonMain/kotlin/Untouched.kt')

    # 7. Missing RepoRoot -> COULD NOT VERIFY (exit 2)
    Assert-GateExit -CaseName 'missing-root-exit2' -ExpectedExit 2 -ExpectedPattern 'COULD NOT VERIFY' -FixtureRoot (Join-Path $tempBase 'does-not-exist')
} finally {
    if (Test-Path -LiteralPath $tempBase) {
        Remove-Item -LiteralPath $tempBase -Recurse -Force -ErrorAction SilentlyContinue
    }
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "test-engineering-gates: FAIL ($($failures.Count) of $cases cases failed)"
    exit 1
}

Write-Output "test-engineering-gates: PASS ($cases fixture assertions)"
exit 0
