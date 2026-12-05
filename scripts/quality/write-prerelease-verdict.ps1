#requires -Version 7.0
<#
    Writes a PASS or FAIL for one named KnC edition, version and artifact.
    Exit 0: all candidate evidence passed. Exit 1: a recorded test, build or
    observation failed. Exit 2: evidence is missing, invalid or mismatched.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [ValidateSet('Android', 'Wear', 'Windows', 'Web')] [string] $Edition,
    [Parameter(Mandatory)] [ValidatePattern('^[0-9A-Za-z][0-9A-Za-z._+-]{0,79}$')] [string] $Version,
    [Parameter(Mandatory)] [string] $Artifact,
    [Parameter(Mandatory)] [string] $Evidence,
    [Parameter(Mandatory)] [string] $VerdictPath
)

$ErrorActionPreference = 'Stop'
$checks = 'clean-install', 'prior-update', 'resources', 'first-run', 'gameplay', 'performance'
$surfaces = @{
    Android = @('phone', 'tablet', 'tv')
    Wear = @('watch')
    Windows = @('desktop')
    Web = @('browser')
}[$Edition]
$automation = @{
    fast = '^fast checks: PASS \([1-9][0-9]* checks\)$'
    parity = '^parity tests: PASS \(run=[1-9][0-9]* skipped=0 groups=10\)$'
    build = '^BUILD SUCCESSFUL(?: in .+)?$'
    portDrift = '^check-port-drift: PASS \(.+\)$'
}
$artifactPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Artifact)
$evidencePath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Evidence)
$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($VerdictPath)
$failed = [System.Collections.Generic.List[string]]::new()
$missing = [System.Collections.Generic.List[string]]::new()
$details = [System.Collections.Generic.List[string]]::new()
$actualHash = 'unknown'

function Write-CandidateVerdict {
    param([string] $Word, [string[]] $Lines)

    $header = @("# KnC $Edition $Version pre-release verdict", '', "Verdict: $Word",
        "Artifact SHA-256: $actualHash", '')
    $stagedPath = "$outputPath.$([Guid]::NewGuid().ToString('N')).tmp"
    try {
        [IO.File]::WriteAllLines($stagedPath, [string[]]($header + $Lines))
        [IO.File]::Move($stagedPath, $outputPath, $true)
    } finally {
        if ([IO.File]::Exists($stagedPath)) { [IO.File]::Delete($stagedPath) }
    }
}

Write-Output "subject = KnC $Edition candidate $Version"
try {
    if ([IO.Path]::GetExtension($outputPath) -ne '.md' -or $outputPath -in $artifactPath, $evidencePath) {
        throw 'Give the verdict its own .md path.'
    }
    $null = [IO.Directory]::CreateDirectory((Split-Path -Parent $outputPath))
    $lock = [IO.File]::Open("$outputPath.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        Write-CandidateVerdict -Word FAIL -Lines @('Candidate proof is incomplete.')
        try {
            $actualHash = (Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash.ToLowerInvariant()
            $record = Get-Content -LiteralPath $evidencePath -Raw | ConvertFrom-Json -AsHashtable
            if ($record.edition -ine $Edition -or $record.version -cne $Version -or
                $record.observedVersion -cne $Version -or $record.artifactSha256 -ine $actualHash) {
                throw 'Candidate edition, requested and observed version, or artifact SHA-256 disagree.'
            }

            foreach ($kind in 'fast', 'parity', 'build', 'portDrift') {
                $entry = $record.automation[$kind]
                if (-not $entry -or $entry.exitCode -isnot [long] -or [string]::IsNullOrWhiteSpace($entry.log)) {
                    $missing.Add("$kind is missing a numeric exit or log.")
                    continue
                }
                if ($entry.exitCode -ne 0) {
                    if ($entry.exitCode -eq 1) { $failed.Add("$kind failed with exit 1.") }
                    else { $missing.Add("$kind yielded exit $($entry.exitCode).") }
                    continue
                }
                $logPath = Join-Path (Split-Path -Parent $evidencePath) $entry.log
                if (-not (Test-Path -LiteralPath $logPath -PathType Leaf)) {
                    $missing.Add("$kind log is missing.")
                    continue
                }
                $logLines = @(Get-Content -LiteralPath $logPath | Where-Object { $_.Trim() })
                $proof = if ($kind -eq 'build') { @($logLines -cmatch $automation[$kind]) }
                    elseif ($logLines) { @($logLines[-1] -cmatch $automation[$kind]) }
                if (-not $proof) {
                    $missing.Add("$kind log has no qualifying PASS.")
                    continue
                }
                $details.Add("${kind}: $($proof -join ', ') (exit 0)")
            }

            foreach ($surface in $surfaces) {
                foreach ($check in $checks) {
                    $entries = @($record.observations | Where-Object { $_.surface -eq $surface -and $_.check -eq $check })
                    $label = "$surface/$check"
                    if ($entries.Count -ne 1 -or [string]::IsNullOrWhiteSpace($entries[0].detail)) {
                        $missing.Add("$label needs one observation with details.")
                    } elseif ($entries[0].result -ceq 'FAIL') {
                        $failed.Add("$label failed: $($entries[0].detail -replace '[\r\n]+', ' ')")
                    } elseif ($entries[0].result -cne 'PASS') {
                        $missing.Add("$label has no PASS or FAIL observation.")
                    } else {
                        $details.Add("${label}: $($entries[0].detail -replace '[\r\n]+', ' ')")
                    }
                }
            }
            if ((Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash -ine $actualHash) {
                $missing.Add('The candidate artifact changed during verification.')
            }
        } catch {
            $missing.Add($_.Exception.Message)
        }

        $word = 'PASS'
        $code = 0
        if ($failed.Count -gt 0) {
            $word = 'FAIL'
            $code = 1
        } elseif ($missing.Count -gt 0) {
            $word = 'COULD NOT VERIFY'
            $code = 2
        }
        $written = if ($code -eq 0) { 'PASS' } else { 'FAIL' }
        Write-CandidateVerdict -Word $written -Lines @($failed.ToArray() + $missing.ToArray() + $details.ToArray())
    } finally {
        $lock.Dispose()
    }
} catch {
    Write-Output $_.Exception.Message
    Write-Output 'prerelease: COULD NOT VERIFY (verdict could not be written)'
    exit 2
}
$failed | Write-Output
$missing | Write-Output
Write-Output "Written $written for $Edition $Version to $outputPath"
Write-Output "prerelease: $word"
exit $code
