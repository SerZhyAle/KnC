#requires -Version 7.0
<#
    Checks fresh Gradle JUnit XML for every declared target and required test.
    Exit 0: all suites ran and passed. Exit 1: a recorded test failure.
    Exit 2: incomplete proof, including missing, empty, stale or skipped tests.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $RepoRoot,
    [Parameter(Mandatory)] [string[]] $Tasks,
    [Parameter(Mandatory)] [DateTime] $StartedUtc,
    [int] $GradleCode = 0
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'parity tests: COULD NOT VERIFY (test report inputs)'
    exit 2
}

$caseIds = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot 'reference-cases.txt'))
if ($caseIds.Count -ne 25 -or @($caseIds | Sort-Object -Unique).Count -ne 25 -or
    @($caseIds -cnotmatch '^RC-[A-Z]+-[0-9]{2}$').Count -ne 0) {
    throw 'The reference case inventory must contain the 25 distinct S4859 case IDs.'
}
$run = 0
$skipped = 0
$failed = [System.Collections.Generic.List[string]]::new()
$incomplete = [System.Collections.Generic.List[string]]::new()

foreach ($task in $Tasks) {
    $module, $target = $task.TrimStart(':') -split ':', 2
    Write-Output "subject = $task (fresh Gradle test results)"
    $reportDir = Join-Path $RepoRoot "$module/build/test-results/$target"
    $freshReports = @()
    if (Test-Path -LiteralPath $reportDir) {
        $freshReports = @(Get-ChildItem -LiteralPath $reportDir -File -Filter 'TEST-*.xml' |
            Where-Object LastWriteTimeUtc -ge $StartedUtc)
    }

    $executed = [System.Collections.Generic.List[string]]::new()
    foreach ($report in $freshReports) {
        try {
            # The XML reader disables external resolution and refuses a DTD.
            $reader = [Xml.XmlReader]::Create($report.FullName, [Xml.XmlReaderSettings]::new())
            try {
                $xml = [Xml.XmlDocument]::new()
                $xml.Load($reader)
            } finally {
                $reader.Dispose()
            }
            if ($xml.DocumentElement.LocalName -notin 'testsuite', 'testsuites') {
                throw 'Expected a JUnit testsuite or testsuites document.'
            }
            foreach ($case in $xml.SelectNodes('//testcase')) {
                $caseName = $case.GetAttribute('name')
                if ($case.SelectSingleNode('skipped')) {
                    $skipped++
                    $incomplete.Add("$task skipped $caseName")
                    continue
                }
                $run++
                if ($case.SelectSingleNode('failure|error')) {
                    $failed.Add("$task failed $caseName")
                }
                $executed.Add($caseName)
            }
        } catch {
            $incomplete.Add("$task could not read $($report.Name): $($_.Exception.Message)")
        }
    }

    if ($executed.Count -eq 0) {
        $incomplete.Add("$task has no executed tests in fresh reports")
    } elseif ($module -eq 'core') {
        foreach ($id in $caseIds) {
            $prefix = $id -replace '-', ''
            $matchingCases = @($executed -match ('(?:^|\.)' + $prefix + '_') | Sort-Object -Unique)
            $required = if ($id -eq 'RC-VAL-01') { 4 } else { 1 }
            if ($matchingCases.Count -lt $required) {
                $incomplete.Add("$task executed $($matchingCases.Count) of $required required $id test(s)")
            }
        }
    } elseif ($module -eq 'content' -and -not @($executed -match '(?:^|\.)buildInfoExposesValidManifestAndRulesHashes(?:\b|$)')) {
        $incomplete.Add("$task is missing the content hash test")
    }
}

$failed | Write-Output
$incomplete | Write-Output
if ($failed.Count -gt 0) {
    Write-Output "parity tests: FAIL (run=$run skipped=$skipped)"
    exit 1
}
if ($GradleCode -ne 0) { Write-Output "Gradle test invocation exited $GradleCode." }
if ($GradleCode -ne 0 -or $incomplete.Count -gt 0) {
    Write-Output "parity tests: COULD NOT VERIFY (run=$run skipped=$skipped)"
    exit 2
}
Write-Output "parity tests: PASS (run=$run skipped=$skipped groups=$($Tasks.Count))"
exit 0
