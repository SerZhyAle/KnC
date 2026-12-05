#requires -Version 7.0
<#
    Runs the registered source checks in one PowerShell process.
    Exit 0: pass or all checks explicitly not applicable. Exit 1: a defect.
    Exit 2: incomplete proof. Exit 3: pass with named advisories.
#>
[CmdletBinding()]
param(
    [string[]] $ChangedFiles,
    [switch] $NoHarness
)

$ErrorActionPreference = 'Stop'
$checkedFiles = @()
if ($ChangedFiles) {
    $checkedFiles = @($ChangedFiles | ForEach-Object { $_ -replace '\\', '/' })
    Write-Output "subject = KnC source checks; changed paths: $($checkedFiles -join ', ')"
} else {
    Write-Output 'subject = KnC source checks; all six modules'
}

try {
    $checks = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot 'checks.jsonl') |
        ForEach-Object { ConvertFrom-Json -InputObject $_ -AsHashtable })
    $fast = @($checks | Where-Object { $_.tier -eq 'fast' })
    $discovered = @(Get-ChildItem -LiteralPath $PSScriptRoot -File |
        Where-Object { $_.Name -match '^(check|test)-.*\.ps1$' } |
        Select-Object -ExpandProperty Name)
    if ($checks.Count -ne @($checks.file | Sort-Object -Unique).Count -or
        ($fast | Where-Object { $_.class -ne 'agent-closure' -or $_.measuredMs -le 0 -or $_.measuredMs -gt 5000 }) -or
        -not $fast -or (Compare-Object @($fast.file) $discovered)) {
        Write-Output 'The fast registry and check scripts disagree, or a fast check has no eligible measurement.'
        Write-Output 'fast checks: FAIL (placement)'
        exit 1
    }
} catch {
    Write-Output $_.Exception.Message
    Write-Output 'fast checks: COULD NOT VERIFY (placement registry)'
    exit 2
}

$results = [System.Collections.Generic.List[object]]::new()
foreach ($check in $fast) {
    $subject = [IO.Path]::GetFileNameWithoutExtension($check.file)
    $scriptPath = Join-Path $PSScriptRoot $check.file
    try {
        $arguments = @{}
        if ($check.file -in @('check-layout-and-ignore.ps1', 'check-engineering-gates.ps1') -and $checkedFiles) {
            $arguments.ChangedFiles = $checkedFiles
        }
        if ($check.file -eq 'check-content-pipeline.ps1') {
            $arguments.SourceOnly = $true
        }
        if ($check.file -eq 'check-document-corpus.ps1') {
            $arguments.NoHarness = [bool]$NoHarness
        }
        $global:LASTEXITCODE = $null
        $lines = @(& $scriptPath @arguments *>&1 | ForEach-Object { [string]$_ })
        $code = $LASTEXITCODE
        $lines | Write-Output
        $expected = switch ($code) {
            0 { 'PASS|NOT APPLICABLE' }
            1 { 'FAIL' }
            2 { 'COULD NOT VERIFY' }
            3 { 'PASS WITH ADVISORIES' }
        }
        if ($null -eq $code -or $code -eq 4 -or ($code -in 0,1,2,3 -and
            $lines[-1] -cnotmatch ('^' + [regex]::Escape($subject) + ': (?:' + $expected + ')(?:$| \()'))) {
            Write-Output "${subject}: COULD NOT VERIFY (missing or inconsistent child verdict, exit $code)"
            $code = 2
        } elseif ($code -notin 0,1,2,3) {
            Write-Output "${subject}: FAIL (unexpected child exit $code)"
            $code = 1
        }
        $results.Add([pscustomobject]@{ Name = $subject; Code = $code; NotApplicable = $code -eq 0 -and $lines[-1] -match ': NOT APPLICABLE' })
    } catch {
        Write-Output "${subject}: COULD NOT VERIFY ($($_.Exception.Message))"
        $results.Add([pscustomobject]@{ Name = $subject; Code = 2; NotApplicable = $false })
    }
}

foreach ($deciding in 1,2,3) {
    $names = @($results | Where-Object Code -eq $deciding | Select-Object -ExpandProperty Name)
    if ($names) {
        $word = @{ 1 = 'FAIL'; 2 = 'COULD NOT VERIFY'; 3 = 'PASS WITH ADVISORIES' }[$deciding]
        Write-Output "fast checks: $word ($($names -join ', '))"
        exit $deciding
    }
}
if (@($results | Where-Object { -not $_.NotApplicable }).Count -eq 0) {
    Write-Output 'fast checks: NOT APPLICABLE'
} else {
    Write-Output "fast checks: PASS ($($results.Count) checks)"
}
exit 0
