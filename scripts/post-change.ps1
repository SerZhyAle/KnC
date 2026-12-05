#requires -Version 7.0
<#
    Runs the registered fast change-closure checks. -NoHarness is accepted by
    callers that use the same interface in CI. The checks are always standalone.
    Exit 0: pass. Exit 1: defect. Exit 2: incomplete proof. Exit 3: advisory.
#>
[CmdletBinding()]
param(
    [string[]] $Files,
    [switch] $NoHarness
)

& (Join-Path $PSScriptRoot 'quality/run-fast-checks.ps1') -ChangedFiles ($Files -split ',') -NoHarness:$NoHarness
exit $LASTEXITCODE
