#requires -Version 7.0
<#
.SYNOPSIS
    Fast gate proving the per-edition CHANGELOG.md cut on fixtures and the edition markers of the live changelog.

.DESCRIPTION
    Runs scripts/release/cut-changelog.ps1 against temporary fixture changelogs at fixed instants: the cut heading
    is the edition's mechanically derived release tag and clock date, each edition takes only the notes that apply
    to it, the notes still owed to other editions stay under [Unreleased] with a narrowed marker, older sections,
    line endings and the BOM keep their bytes, and every refusal leaves the file byte-identical. Then it validates
    the [Unreleased] section and markers of the repository's CHANGELOG.md without writing it.

    Exit codes:
      0  All changelog cut checks passed.
      1  One or more assertions failed.
      2  The fixtures or the cut script could not be run.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-changelog-cut: COULD NOT VERIFY (fixture changelogs)'
    exit 2
}
Write-Output 'subject = KnC per-edition CHANGELOG [Unreleased] cut and live edition markers'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$cut = Join-Path $repoRoot 'scripts\release\cut-changelog.ps1'
$failures = [System.Collections.Generic.List[string]]::new()
$work = Join-Path ([System.IO.Path]::GetTempPath()) ('knc-changelog-cut-' + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $work
$crlf = "`r`n"
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Invoke-Cut([string[]] $Arguments) {
    # Array splatting passes '-Name' strings as values; build named arguments instead.
    $named = @{}
    for ($i = 0; $i -lt $Arguments.Count; $i++) {
        $name = $Arguments[$i].TrimStart('-')
        if ($name -in 'Preview', 'Validate') { $named[$name] = $true } else { $named[$name] = $Arguments[++$i] }
    }
    $global:LASTEXITCODE = $null
    $lines = @(& $cut @named *>&1 | ForEach-Object { [string]$_ })
    return [pscustomobject]@{ Code = $LASTEXITCODE; Lines = $lines; Last = if ($lines) { $lines[-1] } else { '' } }
}
function Assert-True([string] $Label, [bool] $Condition, [string] $Detail = '') {
    if (-not $Condition) { $failures.Add("${Label}$(if ($Detail) { ": $Detail" })") }
}
function Assert-Unchanged([string] $Label, [string] $File, [byte[]] $Before, $Result, [int] $ExpectedCode) {
    Assert-True "$Label exit" ($Result.Code -eq $ExpectedCode) "expected $ExpectedCode, got $($Result.Code) ($($Result.Last))"
    $after = [System.IO.File]::ReadAllBytes($File)
    Assert-True "$Label left the file byte-identical" ([System.Linq.Enumerable]::SequenceEqual($Before, $after))
}
function Write-Fixture([string] $Name, [string[]] $Lines, [string] $Eol = "`r`n", [bool] $Bom = $false) {
    $file = Join-Path $work $Name
    [System.IO.File]::WriteAllText($file, ($Lines -join $Eol), (New-Object System.Text.UTF8Encoding($Bom)))
    return $file
}

try {
    $older = @('## [v26.1101.0900] - 26-11-01 09:00', '', '### Added', '', '- Older release note.  ', '')
    $fixture = Write-Fixture 'CHANGELOG.md' (@(
            '# Changelog', '',
            '## [Unreleased]', '',
            '### Added', '',
            '- Shared note for all editions.',
            '- Desktop only note. <!-- editions: desktop -->',
            '- Phone and watch note <!-- editions: android, wear -->',
            '  with a continuation line.', '',
            '### Fixed', '',
            '- Web only fix. <!-- editions: web -->', '') + $older)
    $olderText = $older -join $crlf

    # 1. Validation counts the notes per edition and writes nothing
    $before = [System.IO.File]::ReadAllBytes($fixture)
    $r = Invoke-Cut @('-Validate', '-Path', $fixture)
    Assert-Unchanged 'validate' $fixture $before $r 0
    Assert-True 'validate counts' ($r.Last -ceq 'cut-changelog: VALID (4 note(s) under [Unreleased]; per edition: android 2, wear 2, desktop 2, web 2)') $r.Last

    # 2. Preview prints the desktop section under its release tag and writes nothing
    $r = Invoke-Cut @('-Edition', 'desktop', '-Instant', '2612041530', '-Path', $fixture, '-Preview')
    Assert-Unchanged 'preview' $fixture $before $r 0
    Assert-True 'preview heading' ($r.Lines -ccontains '## [desktop-v26.1204.1530] - 26-12-04 15:30') ($r.Lines -join ' | ')

    # 3. The desktop cut takes its notes and narrows the shared one
    $r = Invoke-Cut @('-Edition', 'desktop', '-Instant', '2612041530', '-Path', $fixture)
    Assert-True 'desktop cut exit' ($r.Code -eq 0) "$($r.Code) $($r.Last)"
    $expected = (@(
            '# Changelog', '',
            '## [Unreleased]', '',
            '### Added', '',
            '- Shared note for all editions. <!-- editions: android, wear, web -->',
            '- Phone and watch note <!-- editions: android, wear -->',
            '  with a continuation line.', '',
            '### Fixed', '',
            '- Web only fix. <!-- editions: web -->', '',
            '## [desktop-v26.1204.1530] - 26-12-04 15:30', '',
            '### Added', '',
            '- Shared note for all editions.',
            '- Desktop only note.', '') + $older) -join $crlf
    $actual = [System.IO.File]::ReadAllText($fixture)
    Assert-True 'desktop cut text' ($actual -ceq $expected) "got:`n$actual"
    Assert-True 'desktop cut keeps the older section bytes' $actual.EndsWith($olderText, [StringComparison]::Ordinal)
    Assert-True 'desktop cut keeps CRLF' (-not [regex]::IsMatch($actual, '(?<!\r)\n'))

    # 4. Refusals: the same tag again, and an edition with nothing left
    $before = [System.IO.File]::ReadAllBytes($fixture)
    $r = Invoke-Cut @('-Edition', 'desktop', '-Instant', '2612041530', '-Path', $fixture)
    Assert-Unchanged 'repeated tag' $fixture $before $r 1
    $r = Invoke-Cut @('-Edition', 'desktop', '-Instant', '2612051000', '-Path', $fixture)
    Assert-Unchanged 'no desktop notes left' $fixture $before $r 1

    # 5. Android, Wear and Web cut in turn at the same instant; their tags stay distinct
    foreach ($step in @(@('android', 'v26.1204.1530', 2), @('wear', 'wear-v26.1204.1530', 2), @('web', 'web-v26.1204.1530', 2))) {
        $r = Invoke-Cut @('-Edition', $step[0], '-Instant', '2612041530', '-Path', $fixture)
        Assert-True "$($step[0]) cut exit" ($r.Code -eq 0) "$($r.Code) $($r.Last)"
        Assert-True "$($step[0]) cut verdict" ($r.Last -clike "cut-changelog: CUT ($($step[0]) $($step[1]), $($step[2]) note(s) cut,*") $r.Last
    }
    $actual = [System.IO.File]::ReadAllText($fixture)
    $order = @([regex]::Matches($actual, '(?m)^## \[([^\]]+)\]') | ForEach-Object { $_.Groups[1].Value })
    Assert-True 'section order' (($order -join ',') -ceq 'Unreleased,web-v26.1204.1530,wear-v26.1204.1530,v26.1204.1530,desktop-v26.1204.1530,v26.1101.0900') ($order -join ',')
    $android = [regex]::Match($actual, '(?ms)^## \[v26\.1204\.1530\] - 26-12-04 15:30\r\n\r\n(.*?)(?=^## )').Groups[1].Value
    Assert-True 'android notes' ($android -ceq ("### Added$crlf$crlf- Shared note for all editions.$crlf- Phone and watch note$crlf  with a continuation line.$crlf$crlf")) $android
    Assert-True 'web fix kept its category' ($actual -cmatch '(?ms)^## \[web-v26\.1204\.1530\][^#]*### Added\r\n\r\n- Shared note for all editions\.\r\n\r\n### Fixed\r\n\r\n- Web only fix\.\r\n')
    $firstRelease = $actual.IndexOf('## [web-v', [StringComparison]::Ordinal)
    Assert-True 'web section present' ($firstRelease -ge 0)
    Assert-True 'no marker left in release sections' ($firstRelease -ge 0 -and -not ($actual.Substring($firstRelease) -match '<!--'))
    Assert-True 'empty [Unreleased] stays open' ($actual -cmatch '(?m)^## \[Unreleased\]\r\n\r\n## \[web-v26\.1204\.1530\]')
    $r = Invoke-Cut @('-Validate', '-Path', $fixture)
    Assert-True 'validate empty' ($r.Code -eq 0 -and $r.Last -clike 'cut-changelog: VALID (0 note(s)*') $r.Last
    $before = [System.IO.File]::ReadAllBytes($fixture)
    $r = Invoke-Cut @('-Edition', 'android', '-Instant', '2612061200', '-Path', $fixture)
    Assert-Unchanged 'nothing to cut' $fixture $before $r 1

    # 6. Malformed [Unreleased] sections are refused without a write
    $malformed = @(
        @('unknown edition', @('## [Unreleased]', '', '### Added', '', '- Note. <!-- editions: ios -->', '')),
        @('two markers', @('## [Unreleased]', '', '### Added', '', '- Note. <!-- editions: web --> <!-- editions: wear -->', '')),
        @('prose line', @('## [Unreleased]', '', 'Some prose.', '', '### Added', '', '- Note.', '')),
        @('bullet without category', @('## [Unreleased]', '', '- Note.', '')),
        @('two headings', @('## [Unreleased]', '', '### Added', '', '- Note.', '', '## [Unreleased]', '')),
        @('no heading', @('# Changelog', '', '## [v26.1101.0900] - 26-11-01 09:00', ''))
    )
    foreach ($case in $malformed) {
        $file = Write-Fixture "bad-$($case[0] -replace ' ', '-').md" $case[1]
        $before = [System.IO.File]::ReadAllBytes($file)
        $r = Invoke-Cut @('-Edition', 'web', '-Instant', '2612041530', '-Path', $file)
        Assert-Unchanged "refused $($case[0])" $file $before $r 1
        Assert-True "refused $($case[0]) verdict" ($r.Last -clike 'cut-changelog: REFUSED (*') $r.Last
    }

    # 7. Invalid invocations
    $before = [System.IO.File]::ReadAllBytes($fixture)
    $r = Invoke-Cut @('-Edition', 'phone', '-Instant', '2612041530', '-Path', $fixture)
    Assert-Unchanged 'unknown edition' $fixture $before $r 2
    $r = Invoke-Cut @('-Edition', 'web', '-Instant', '2602300000', '-Path', $fixture)
    Assert-Unchanged 'impossible instant' $fixture $before $r 2

    # 8. A BOM and LF line endings survive a cut
    $bomFile = Write-Fixture 'bom.md' @('# Changelog', '', '## [Unreleased]', '', '### Changed', '', '- Watch note. <!-- editions: wear -->', '') "`n" $true
    $r = Invoke-Cut @('-Edition', 'wear', '-Instant', '2612041530', '-Path', $bomFile)
    $bomBytes = [System.IO.File]::ReadAllBytes($bomFile)
    Assert-True 'bom cut exit' ($r.Code -eq 0) "$($r.Code) $($r.Last)"
    Assert-True 'bom kept' ($bomBytes[0] -eq 0xEF -and $bomBytes[1] -eq 0xBB -and $bomBytes[2] -eq 0xBF)
    Assert-True 'lf kept' (-not ($bomBytes -contains 13))
    Assert-True 'bom cut text' ($utf8.GetString($bomBytes, 3, $bomBytes.Length - 3) -ceq "# Changelog`n`n## [Unreleased]`n`n## [wear-v26.1204.1530] - 26-12-04 15:30`n`n### Changed`n`n- Watch note.`n")

    # 8a. Mixed line endings: the text outside [Unreleased] keeps its exact bytes
    $mixedTail = "## [web-v26.1101.0900] - 26-11-01 09:00`n`n### Added`n`n- Older web note.`n"
    $mixedFile = Join-Path $work 'mixed.md'
    [System.IO.File]::WriteAllText($mixedFile, "# Changelog`r`n`r`n## [Unreleased]`r`n`r`n### Fixed`r`n`r`n- Web fix. <!-- editions: web -->`r`n`r`n" + $mixedTail, $utf8)
    $r = Invoke-Cut @('-Edition', 'web', '-Instant', '2612041530', '-Path', $mixedFile)
    Assert-True 'mixed cut exit' ($r.Code -eq 0) "$($r.Code) $($r.Last)"
    Assert-True 'mixed cut text' ([System.IO.File]::ReadAllText($mixedFile) -ceq ("# Changelog`r`n`r`n## [Unreleased]`r`n`r`n## [web-v26.1204.1530] - 26-12-04 15:30`r`n`r`n### Fixed`r`n`r`n- Web fix.`r`n`r`n" + $mixedTail))

    # 9. The live changelog parses: one [Unreleased], known edition markers only (read-only)
    $live = Join-Path $repoRoot 'CHANGELOG.md'
    if (Test-Path -LiteralPath $live -PathType Leaf) {
        $before = [System.IO.File]::ReadAllBytes($live)
        $r = Invoke-Cut @('-Validate', '-Path', $live)
        Assert-Unchanged 'live CHANGELOG.md validate' $live $before $r 0
    }
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) { Write-Output "FAIL: $f" }
    Write-Output "test-changelog-cut: FAIL ($($failures.Count) assertions)"
    exit 1
}
Write-Output 'test-changelog-cut: PASS (edition tag headings, per-edition notes, narrowed markers, byte-identical refusals, live markers)'
exit 0
