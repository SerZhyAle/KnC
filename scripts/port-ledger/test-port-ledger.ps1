#requires -Version 7.0
<#
.SYNOPSIS
    Self-test suite for PORT-LEDGER 0.1 rules 1-9 and 13 and prerelease verdict wiring.

.DESCRIPTION
    Exercises every PORT-LEDGER rule 13 scenario on isolated throw-away directories:
    unchanged source, changed source, removed source, missing destination, decision
    pinned to current hash, decision made stale by a second change, file added inside
    and outside scope, excluded new source, partial row, locally edited destination,
    empty ledger, missing source root (explicitly distinct from a clean empty ledger),
    rule 8 source-root resolution precedence, read-only source invariant, CLI exit codes
    (0/1/2), and write-prerelease-verdict.ps1 portDrift gate (PASS/FAIL/COULD NOT VERIFY).

    Exit codes:
      0  All self-test cases passed.
      1  One or more self-test assertions failed.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

. (Join-Path $PSScriptRoot '_ledger.ps1')

$repoRoot = Get-PortRepoRoot
$checkScript = Join-Path $PSScriptRoot 'check-port-drift.ps1'
$verdictScript = Join-Path $repoRoot 'scripts\quality\write-prerelease-verdict.ps1'

$scratchRoot = Join-Path $repoRoot ("temp\pl-test-" + [Guid]::NewGuid().ToString('N').Substring(0, 8))
$savedEnvSourceRoot = $env:SZA_PORT_SOURCE_ROOT

$passed = 0
$failed = [System.Collections.Generic.List[string]]::new()

function Assert-True {
    param([bool] $Condition, [string] $Message)
    if (-not $Condition) {
        $script:failed.Add($Message)
        Write-Output "FAIL: $Message"
    } else {
        $script:passed++
    }
}

function Write-Utf8File {
    param([string] $Path, [string] $Content)
    $dir = Split-Path -Parent $Path
    if ($dir -and -not (Test-Path -LiteralPath $dir)) {
        $null = [IO.Directory]::CreateDirectory($dir)
    }
    [IO.File]::WriteAllText($Path, $Content, [Text.UTF8Encoding]::new($false))
}

function New-LedgerLine {
    param([hashtable] $Obj)
    return ($Obj | ConvertTo-Json -Compress -Depth 6)
}

function New-FixturePair {
    param([string] $Name)
    $base = Join-Path $scratchRoot $Name
    $src = Join-Path $base 'src'
    $dst = Join-Path $base 'dst'
    $null = [IO.Directory]::CreateDirectory($src)
    $null = [IO.Directory]::CreateDirectory($dst)
    Write-Utf8File (Join-Path $dst '.sza-profile.json') (@{
        version    = '1'
        extraction = @{
            ledger = 'docs/port-ledger.jsonl'
            scope  = 'docs/port-scope.json'
        }
    } | ConvertTo-Json -Depth 4)
    Write-Utf8File (Join-Path $dst 'docs\port-scope.json') (@{
        include = @('src/game/**')
        exclude = @(
            @{ glob = 'src/game/Excluded.kt'; reason = 'Intentionally excluded in fixture' }
        )
    } | ConvertTo-Json -Depth 4)
    return @{
        Base    = $base
        Src     = $src
        Dst     = $dst
        Ledger  = Join-Path $dst 'docs\port-ledger.jsonl'
        Scope   = Join-Path $dst 'docs\port-scope.json'
        FakeReg = Join-Path $base 'missing-repos.json'
    }
}

try {
    $env:SZA_PORT_SOURCE_ROOT = ''

    # 1. Unchanged source -> OK, exit 0; also test extra unknown fields and missing kind default + read-only source
    $f1 = New-FixturePair 'case01-ok'
    $sFile1 = Join-Path $f1.Src 'src\game\A.kt'
    $dFile1 = Join-Path $f1.Dst 'core\A.kt'
    Write-Utf8File $sFile1 'class A { val v = 1 }'
    Write-Utf8File $dFile1 'class A { val v = 1 }'
    $sHash1 = Get-PortSha256Hex $sFile1
    $dHash1 = Get-PortSha256Hex $dFile1
    Write-Utf8File $f1.Ledger ((New-LedgerLine @{
        source            = 'src/game/A.kt'
        sourceSha256      = $sHash1
        destination       = 'core/A.kt'
        destinationSha256 = $dHash1
        portedOn          = '2026-12-03'
        unknownExtraField = 'ignored-by-reader'
    }) + "`n`n")
    $r1 = Invoke-PortDriftCheck -RepoRoot $f1.Dst -SourceRootArg $f1.Src -RegistryPath $f1.FakeReg
    Assert-True ($r1.Exit -eq 0) "Case 1 expected exit 0, got $($r1.Exit): $($r1.Message)"
    Assert-True ($r1.Counts['OK'] -eq 1 -and $r1.Rows[0].Kind -eq 'full') 'Case 1 expected OK=1 and default kind=full'
    Assert-True ((Get-PortSha256Hex $sFile1) -eq $sHash1) 'Case 1 read-only source invariant'

    # 2. Changed source -> DRIFT, exit 1
    $f2 = New-FixturePair 'case02-drift'
    $sFile2 = Join-Path $f2.Src 'src\game\A.kt'
    $dFile2 = Join-Path $f2.Dst 'core\A.kt'
    Write-Utf8File $sFile2 'v1'
    Write-Utf8File $dFile2 'v1'
    $oldHash2 = Get-PortSha256Hex $sFile2
    Write-Utf8File $sFile2 'v2'
    Write-Utf8File $f2.Ledger ((New-LedgerLine @{
        source       = 'src/game/A.kt'
        sourceSha256 = $oldHash2
        destination  = 'core/A.kt'
        portedOn     = '2026-12-03'
    }) + "`n")
    $r2 = Invoke-PortDriftCheck -RepoRoot $f2.Dst -SourceRootArg $f2.Src -RegistryPath $f2.FakeReg
    Assert-True ($r2.Exit -eq 1 -and $r2.Counts['DRIFT'] -eq 1) 'Case 2 expected exit 1 and DRIFT=1'

    # 3. Removed source -> SOURCE GONE, exit 1
    $f3 = New-FixturePair 'case03-gone'
    Write-Utf8File (Join-Path $f3.Dst 'core\A.kt') 'v1'
    Write-Utf8File $f3.Ledger ((New-LedgerLine @{
        source       = 'src/game/A.kt'
        sourceSha256 = $oldHash2
        destination  = 'core/A.kt'
        portedOn     = '2026-12-03'
    }) + "`n")
    $r3 = Invoke-PortDriftCheck -RepoRoot $f3.Dst -SourceRootArg $f3.Src -RegistryPath $f3.FakeReg
    Assert-True ($r3.Exit -eq 1 -and $r3.Counts['SOURCE GONE'] -eq 1) 'Case 3 expected exit 1 and SOURCE GONE=1'

    # 4. Missing destination -> NO DEST, exit 1
    $f4 = New-FixturePair 'case04-nodest'
    $sFile4 = Join-Path $f4.Src 'src\game\A.kt'
    Write-Utf8File $sFile4 'v1'
    Write-Utf8File $f4.Ledger ((New-LedgerLine @{
        source       = 'src/game/A.kt'
        sourceSha256 = (Get-PortSha256Hex $sFile4)
        destination  = 'core/Missing.kt'
        portedOn     = '2026-12-03'
    }) + "`n")
    $r4 = Invoke-PortDriftCheck -RepoRoot $f4.Dst -SourceRootArg $f4.Src -RegistryPath $f4.FakeReg
    Assert-True ($r4.Exit -eq 1 -and $r4.Counts['NO DEST'] -eq 1) 'Case 4 expected exit 1 and NO DEST=1'

    # 5. Decision pinned to current source version -> DECIDED, exit 0 (even with local edit on shared dest)
    $f5 = New-FixturePair 'case05-decided'
    $sFile5 = Join-Path $f5.Src 'src\game\A.kt'
    $dFile5 = Join-Path $f5.Dst 'core\A.kt'
    Write-Utf8File $sFile5 'v1'
    $orig5 = Get-PortSha256Hex $sFile5
    Write-Utf8File $sFile5 'v2'
    $v2Hash5 = Get-PortSha256Hex $sFile5
    Write-Utf8File $dFile5 'local-edited'
    Write-Utf8File $f5.Ledger ((New-LedgerLine @{
        source            = 'src/game/A.kt'
        sourceSha256      = $orig5
        destination       = 'core/A.kt'
        destinationSha256 = $orig5
        portedOn          = '2026-12-03'
        decision          = @{ sourceSha256 = $v2Hash5; note = 'Unrelated change'; decidedOn = '2026-12-03' }
    }) + "`n")
    $r5 = Invoke-PortDriftCheck -RepoRoot $f5.Dst -SourceRootArg $f5.Src -RegistryPath $f5.FakeReg
    Assert-True ($r5.Exit -eq 0 -and $r5.Counts['DECIDED'] -eq 1 -and $r5.Rows[0].LocalEdit) 'Case 5 expected exit 0 and DECIDED=1 with LocalEdit metadata'

    # 6. Decision made stale by a second source change -> DRIFT, exit 1
    Write-Utf8File $sFile5 'v3'
    $r6 = Invoke-PortDriftCheck -RepoRoot $f5.Dst -SourceRootArg $f5.Src -RegistryPath $f5.FakeReg
    Assert-True ($r6.Exit -eq 1 -and $r6.Counts['DRIFT'] -eq 1 -and $r6.Counts['DECIDED'] -eq 0) 'Case 6 expected stale decision -> exit 1 and DRIFT=1'

    # 7 & 8. File added inside scope -> NEW SOURCE (exit 1); excluded file -> exit 0; outside scope -> exit 0
    $f7 = New-FixturePair 'case07-scope'
    $sFile7 = Join-Path $f7.Src 'src\game\A.kt'
    $dFile7 = Join-Path $f7.Dst 'core\A.kt'
    Write-Utf8File $sFile7 'a'
    Write-Utf8File $dFile7 'a'
    Write-Utf8File (Join-Path $f7.Src 'src\game\Excluded.kt') 'excluded'
    Write-Utf8File (Join-Path $f7.Src 'src\other\Outside.kt') 'outside'
    Write-Utf8File $f7.Ledger ((New-LedgerLine @{
        source       = 'src/game/A.kt'
        sourceSha256 = (Get-PortSha256Hex $sFile7)
        destination  = 'core/A.kt'
        portedOn     = '2026-12-03'
    }) + "`n")
    $r7clean = Invoke-PortDriftCheck -RepoRoot $f7.Dst -SourceRootArg $f7.Src -RegistryPath $f7.FakeReg
    Assert-True ($r7clean.Exit -eq 0 -and $r7clean.Counts['NEW SOURCE'] -eq 0) 'Case 7/8 excluded and outside-scope files must not trigger NEW SOURCE'

    Write-Utf8File (Join-Path $f7.Src 'src\game\NewAdded.kt') 'new'
    $r7new = Invoke-PortDriftCheck -RepoRoot $f7.Dst -SourceRootArg $f7.Src -RegistryPath $f7.FakeReg
    Assert-True ($r7new.Exit -eq 1 -and $r7new.Counts['NEW SOURCE'] -eq 1 -and ($r7new.NewSource -contains 'src/game/NewAdded.kt')) 'Case 7 expected NEW SOURCE for in-scope unported file'

    # 9. Partial row: unchanged OK (exit 0) and changed DRIFT with region wording in report (exit 1)
    $f9 = New-FixturePair 'case09-partial'
    $sFile9 = Join-Path $f9.Src 'src\game\Part.kt'
    $dFile9 = Join-Path $f9.Dst 'core\Part.kt'
    Write-Utf8File $sFile9 'part-v1'
    Write-Utf8File $dFile9 'part-v1'
    $h9 = Get-PortSha256Hex $sFile9
    Write-Utf8File $f9.Ledger ((New-LedgerLine @{
        source       = 'src/game/Part.kt'
        sourceSha256 = $h9
        destination  = 'core/Part.kt'
        portedOn     = '2026-12-03'
        kind         = 'partial'
        region       = 'Only helper foo'
    }) + "`n")
    $r9ok = Invoke-PortDriftCheck -RepoRoot $f9.Dst -SourceRootArg $f9.Src -RegistryPath $f9.FakeReg
    Assert-True ($r9ok.Exit -eq 0 -and $r9ok.Counts['OK'] -eq 1) 'Case 9 unchanged partial row expected exit 0'
    Write-Utf8File $sFile9 'part-v2'
    $r9drift = Invoke-PortDriftCheck -RepoRoot $f9.Dst -SourceRootArg $f9.Src -RegistryPath $f9.FakeReg
    $rep9 = (Format-PortDriftReport -Check $r9drift) -join "`n"
    Assert-True ($r9drift.Exit -eq 1 -and $rep9 -match 'partial: Only helper foo; only part of the file is carried') 'Case 9 changed partial row expected DRIFT and region wording'

    # 10. Destination edited by hand -> LOCAL EDIT (exit 0); absent destinationSha256 -> OK (exit 0)
    $f10 = New-FixturePair 'case10-localedit'
    $sFile10 = Join-Path $f10.Src 'src\game\A.kt'
    $dFile10 = Join-Path $f10.Dst 'core\A.kt'
    Write-Utf8File $sFile10 'same'
    Write-Utf8File $dFile10 'modified-locally'
    $sHash10 = Get-PortSha256Hex $sFile10
    Write-Utf8File $f10.Ledger ((New-LedgerLine @{
        source            = 'src/game/A.kt'
        sourceSha256      = $sHash10
        destination       = 'core/A.kt'
        destinationSha256 = $sHash10
        portedOn          = '2026-12-03'
    }) + "`n")
    $r10 = Invoke-PortDriftCheck -RepoRoot $f10.Dst -SourceRootArg $f10.Src -RegistryPath $f10.FakeReg
    Assert-True ($r10.Exit -eq 0 -and $r10.Counts['LOCAL EDIT'] -eq 1) 'Case 10 expected exit 0 and LOCAL EDIT=1'

    Write-Utf8File $f10.Ledger ((New-LedgerLine @{
        source       = 'src/game/A.kt'
        sourceSha256 = $sHash10
        destination  = 'core/A.kt'
        portedOn     = '2026-12-03'
    }) + "`n")
    $r10noDestHash = Invoke-PortDriftCheck -RepoRoot $f10.Dst -SourceRootArg $f10.Src -RegistryPath $f10.FakeReg
    Assert-True ($r10noDestHash.Exit -eq 0 -and $r10noDestHash.Counts['OK'] -eq 1 -and $r10noDestHash.Counts['LOCAL EDIT'] -eq 0) 'Case 10 absent destinationSha256 expected OK=1 and LOCAL EDIT=0'

    # 11 & 12. Empty ledger (valid root -> exit 0) vs missing source root (empty or populated ledger -> exit 2 COULD NOT VERIFY)
    $f11 = New-FixturePair 'case11-empty'
    Write-Utf8File $f11.Ledger ''
    $r11clean = Invoke-PortDriftCheck -RepoRoot $f11.Dst -SourceRootArg $f11.Src -RegistryPath $f11.FakeReg
    $rep11clean = (Format-PortDriftReport -Check $r11clean)[-1]
    Assert-True ($r11clean.Exit -eq 0 -and $r11clean.LedgerRows -eq 0 -and $rep11clean -match '^check-port-drift: PASS \(0 rows,') 'Case 11 empty ledger with valid source root expected exit 0 PASS'

    $r12emptyMissingRoot = Invoke-PortDriftCheck -RepoRoot $f11.Dst -RegistryPath $f11.FakeReg
    $rep12emptyMissingRoot = (Format-PortDriftReport -Check $r12emptyMissingRoot)[-1]
    Assert-True ($r12emptyMissingRoot.Exit -eq 2 -and $rep12emptyMissingRoot -match '^check-port-drift: COULD NOT VERIFY ') 'Case 12 empty ledger with missing source root MUST return exit 2 COULD NOT VERIFY'

    $r12popMissingRoot = Invoke-PortDriftCheck -RepoRoot $f1.Dst -SourceRootArg (Join-Path $scratchRoot 'nonexistent-src') -RegistryPath $f1.FakeReg
    Assert-True ($r12popMissingRoot.Exit -eq 2) 'Case 12 populated ledger with nonexistent explicit SourceRoot expected exit 2'

    # 13. Rule 8 precedence: SZA_PORT_SOURCE_ROOT overrides registry; explicit SourceRoot overrides SZA_PORT_SOURCE_ROOT
    $reg13 = Join-Path $scratchRoot 'repos13.json'
    Write-Utf8File $reg13 (@{ repos = @(@{ key = 'sample'; path = $f1.Src }) } | ConvertTo-Json -Depth 4)
    Write-Utf8File (Join-Path $f1.Dst '.sza-profile.json') (@{
        version    = '1'
        extraction = @{ ledger = 'docs/port-ledger.jsonl'; scope = 'docs/port-scope.json'; sourceProject = 'sample' }
    } | ConvertTo-Json -Depth 4)
    $r13reg = Invoke-PortDriftCheck -RepoRoot $f1.Dst -RegistryPath $reg13
    Assert-True ($r13reg.Exit -eq 0 -and $r13reg.SourceFrom -eq 'registry:sample') 'Case 13 expected resolution from registry:sample'

    $env:SZA_PORT_SOURCE_ROOT = $f1.Src
    $r13env = Invoke-PortDriftCheck -RepoRoot $f1.Dst -RegistryPath $reg13
    Assert-True ($r13env.Exit -eq 0 -and $r13env.SourceFrom -eq 'SZA_PORT_SOURCE_ROOT') 'Case 13 expected SZA_PORT_SOURCE_ROOT precedence'

    $r13arg = Invoke-PortDriftCheck -RepoRoot $f1.Dst -SourceRootArg $f1.Src -RegistryPath $reg13
    Assert-True ($r13arg.Exit -eq 0 -and $r13arg.SourceFrom -eq 'argument') 'Case 13 expected argument precedence'
    $env:SZA_PORT_SOURCE_ROOT = ''

    # 14. Malformed scope exclusion (missing reason) -> exit 2; no scope declared -> exit 0 with blindness note
    $f14 = New-FixturePair 'case14-scope-errors'
    $sFile14 = Join-Path $f14.Src 'src\game\A.kt'
    $dFile14 = Join-Path $f14.Dst 'core\A.kt'
    Write-Utf8File $sFile14 'a'
    Write-Utf8File $dFile14 'a'
    Write-Utf8File $f14.Ledger ((New-LedgerLine @{
        source = 'src/game/A.kt'; sourceSha256 = (Get-PortSha256Hex $sFile14); destination = 'core/A.kt'; portedOn = '2026-12-03'
    }) + "`n")
    Write-Utf8File $f14.Scope (@{
        include = @('src/game/**')
        exclude = @(@{ glob = 'src/game/X.kt' })
    } | ConvertTo-Json -Depth 4)
    $r14badScope = Invoke-PortDriftCheck -RepoRoot $f14.Dst -SourceRootArg $f14.Src -RegistryPath $f14.FakeReg
    Assert-True ($r14badScope.Exit -eq 2) 'Case 14 exclusion missing reason expected exit 2'

    Write-Utf8File (Join-Path $f14.Dst '.sza-profile.json') (@{ version = '1'; extraction = @{ ledger = 'docs/port-ledger.jsonl' } } | ConvertTo-Json -Depth 4)
    $r14noScope = Invoke-PortDriftCheck -RepoRoot $f14.Dst -SourceRootArg $f14.Src -RegistryPath $f14.FakeReg
    $rep14noScope = (Format-PortDriftReport -Check $r14noScope)[-1]
    Assert-True ($r14noScope.Exit -eq 0 -and (-not $r14noScope.ScopeDeclared) -and $rep14noScope -match 'scope NOT DECLARED') 'Case 14 undeclared scope expected explicit blindness note'

    # 15. Real CLI subprocess exit codes (0, 1, 2)
    $cliPassOut = & pwsh -NoProfile -File $checkScript -RepoRoot $f1.Dst -SourceRoot $f1.Src -RegistryPath $f1.FakeReg
    Assert-True ($LASTEXITCODE -eq 0 -and $cliPassOut[-1] -cmatch '^check-port-drift: PASS \(.+\)$') 'CLI exit 0 PASS verdict'

    $cliFailOut = & pwsh -NoProfile -File $checkScript -RepoRoot $f2.Dst -SourceRoot $f2.Src -RegistryPath $f2.FakeReg
    Assert-True ($LASTEXITCODE -eq 1 -and $cliFailOut[-1] -cmatch '^check-port-drift: FAIL \(.+\)$') 'CLI exit 1 FAIL verdict'

    $cliMissingOut = & pwsh -NoProfile -File $checkScript -RepoRoot $f11.Dst -RegistryPath $f11.FakeReg
    Assert-True ($LASTEXITCODE -eq 2 -and $cliMissingOut[-1] -cmatch '^check-port-drift: COULD NOT VERIFY \(.+\)$') 'CLI exit 2 COULD NOT VERIFY verdict'

    # 16. write-prerelease-verdict.ps1 portDrift gate (PASS exit 0, FAIL exit 1, missing/exit 2 -> exit 2)
    $pvDir = Join-Path $scratchRoot 'prerelease'
    $null = [IO.Directory]::CreateDirectory($pvDir)
    $artifactPath = Join-Path $pvDir 'KnC-Windows-26.1203.1000.zip'
    Write-Utf8File $artifactPath 'synthetic-zip'
    $artifactSha = (Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash.ToLowerInvariant()
    Write-Utf8File (Join-Path $pvDir 'fast.log') "fast checks: PASS (4 checks)`n"
    Write-Utf8File (Join-Path $pvDir 'parity.log') "parity tests: PASS (run=25 skipped=0 groups=10)`n"
    Write-Utf8File (Join-Path $pvDir 'build.log') "BUILD SUCCESSFUL in 1s`n"
    Write-Utf8File (Join-Path $pvDir 'drift-pass.log') "check-port-drift: PASS (88 rows, OK 56, DECIDED 3, LOCAL EDIT 29, DRIFT 0, SOURCE GONE 0, NO DEST 0, NEW SOURCE 0; scope declared; source root from registry:fms-a)`n"
    Write-Utf8File (Join-Path $pvDir 'drift-fail.log') "check-port-drift: FAIL (1 rows, DRIFT 1)`n"

    $obs = @(
        foreach ($chk in 'clean-install', 'prior-update', 'resources', 'first-run', 'gameplay', 'performance') {
            @{ surface = 'desktop'; check = $chk; result = 'PASS'; detail = "ok $chk" }
        }
    )

    $evPassPath = Join-Path $pvDir 'ev-pass.json'
    Write-Utf8File $evPassPath (@{
        edition = 'Windows'; version = '26.1203.1000'; observedVersion = '26.1203.1000'; artifactSha256 = $artifactSha
        automation = @{
            fast      = @{ exitCode = 0; log = 'fast.log' }
            parity    = @{ exitCode = 0; log = 'parity.log' }
            build     = @{ exitCode = 0; log = 'build.log' }
            portDrift = @{ exitCode = 0; log = 'drift-pass.log' }
        }
        observations = $obs
    } | ConvertTo-Json -Depth 6)
    $verdictPass = Join-Path $pvDir 'verdict-pass.md'
    $null = & pwsh -NoProfile -File $verdictScript -Edition Windows -Version '26.1203.1000' -Artifact $artifactPath -Evidence $evPassPath -VerdictPath $verdictPass
    $pvPassExit = $LASTEXITCODE
    $pvPassText = [IO.File]::ReadAllText($verdictPass)
    Assert-True ($pvPassExit -eq 0 -and $pvPassText -match 'Verdict: PASS' -and $pvPassText -match 'portDrift: True \(exit 0\)') 'Prerelease verdict expected exit 0 and portDrift PASS'

    $evFailPath = Join-Path $pvDir 'ev-fail.json'
    Write-Utf8File $evFailPath (@{
        edition = 'Windows'; version = '26.1203.1000'; observedVersion = '26.1203.1000'; artifactSha256 = $artifactSha
        automation = @{
            fast      = @{ exitCode = 0; log = 'fast.log' }
            parity    = @{ exitCode = 0; log = 'parity.log' }
            build     = @{ exitCode = 0; log = 'build.log' }
            portDrift = @{ exitCode = 1; log = 'drift-fail.log' }
        }
        observations = $obs
    } | ConvertTo-Json -Depth 6)
    $verdictFail = Join-Path $pvDir 'verdict-fail.md'
    $null = & pwsh -NoProfile -File $verdictScript -Edition Windows -Version '26.1203.1000' -Artifact $artifactPath -Evidence $evFailPath -VerdictPath $verdictFail
    $pvFailExit = $LASTEXITCODE
    $pvFailText = [IO.File]::ReadAllText($verdictFail)
    Assert-True ($pvFailExit -eq 1 -and $pvFailText -match 'Verdict: FAIL' -and $pvFailText -match 'portDrift failed with exit 1') 'Prerelease verdict expected exit 1 when portDrift fails'

    $evMissingPath = Join-Path $pvDir 'ev-missing.json'
    Write-Utf8File $evMissingPath (@{
        edition = 'Windows'; version = '26.1203.1000'; observedVersion = '26.1203.1000'; artifactSha256 = $artifactSha
        automation = @{
            fast   = @{ exitCode = 0; log = 'fast.log' }
            parity = @{ exitCode = 0; log = 'parity.log' }
            build  = @{ exitCode = 0; log = 'build.log' }
        }
        observations = $obs
    } | ConvertTo-Json -Depth 6)
    $verdictMissing = Join-Path $pvDir 'verdict-missing.md'
    $null = & pwsh -NoProfile -File $verdictScript -Edition Windows -Version '26.1203.1000' -Artifact $artifactPath -Evidence $evMissingPath -VerdictPath $verdictMissing
    $pvMissExit = $LASTEXITCODE
    $pvMissText = [IO.File]::ReadAllText($verdictMissing)
    Assert-True ($pvMissExit -eq 2 -and $pvMissText -match 'Verdict: FAIL' -and $pvMissText -match 'portDrift is missing') 'Prerelease verdict expected exit 2 when portDrift is omitted'
} finally {
    $env:SZA_PORT_SOURCE_ROOT = $savedEnvSourceRoot
    if (Test-Path -LiteralPath $scratchRoot) {
        [IO.Directory]::Delete($scratchRoot, $true)
    }
}

if ($failed.Count -gt 0) {
    Write-Output "test-port-ledger: FAIL ($($failed.Count) failed, $passed passed)"
    exit 1
}
Write-Output "test-port-ledger: PASS ($passed assertions)"
exit 0
