#requires -Version 7.0
<#
    Check the maintained KnC document corpus using the installed canon checker.
    -Render regenerates the documentation map from the local registry before checking it.
    Exit 0: pass or registry absent in a plain clone. Exit 1: a documentation defect.
    Exit 2: verification could not run.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $Render,
    [switch] $NoHarness
)

$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).ProviderPath
Write-Output 'subject = KnC documentation registry, maintained documents and generated map'
if ($NoHarness) {
    Write-Output 'check-document-corpus: NOT APPLICABLE (standalone mode without local canon harness)'
    exit 0
}
if (-not (Test-Path -LiteralPath (Join-Path $repo 'docs/DOCUMENT_REGISTRY.jsonl') -PathType Leaf)) {
    if ($Render -or (Test-Path -LiteralPath (Join-Path $repo '.sza-canon.json') -PathType Leaf)) {
        Write-Output 'check-document-corpus: COULD NOT VERIFY (local registry missing)'
        exit 2
    }
    Write-Output 'check-document-corpus: NOT APPLICABLE (local registry absent)'
    exit 0
}

$harness = $env:SZA_HARNESS_ROOT
if (-not $harness -and $env:USERPROFILE) {
    $cache = Join-Path $env:USERPROFILE '.claude/plugins/cache/sza-unified-rules/sza'
    $installed = Get-ChildItem -LiteralPath $cache -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -as [version] } |
        Sort-Object { [version]$_.Name } -Descending |
        Select-Object -First 1
    if ($installed) { $harness = Join-Path $installed.FullName 'tools/harness' }
}
if (-not $harness -and $env:USERPROFILE) {
    $gemHarness = Join-Path $env:USERPROFILE '.gemini/config/plugins/sza/tools/harness'
    if (Test-Path -LiteralPath $gemHarness -PathType Container) { $harness = $gemHarness }
}
if (-not $harness) {
    Write-Output 'check-document-corpus: COULD NOT VERIFY (set SZA_HARNESS_ROOT to the canon harness)'
    exit 2
}

$checker = Join-Path $harness '../docs/check-documents.py'
if (-not (Test-Path -LiteralPath $checker -PathType Leaf) -or -not (Get-Command python -ErrorAction SilentlyContinue)) {
    Write-Output 'check-document-corpus: COULD NOT VERIFY (Python or canon checker missing)'
    exit 2
}
$options = @('--root', $repo, '--config', 'docs/document-corpus.json')
if ($Render) { $options += '--render' }
& python $checker @options
switch ($LASTEXITCODE) {
    0 { Write-Output 'check-document-corpus: PASS'; exit 0 }
    1 { Write-Output 'check-document-corpus: FAIL (see document findings)'; exit 1 }
    default { Write-Output 'check-document-corpus: COULD NOT VERIFY (canon checker could not run)'; exit 2 }
}
