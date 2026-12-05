#requires -Version 7.0
<#
.SYNOPSIS
    Delegates KnC social artwork to the product identity generator.

.DESCRIPTION
    Produces:
      - site/assets/social-card.png (1200x630, Open Graph & Twitter card)
      - publishing/promotion/github-social-preview.png (1280x640, GitHub repository social preview)

    Pass -Check to verify both files exist, have exact dimensions, and are smaller than 1 MB.
    Exit codes: 0 success, 1 check failed, 2 unexpected input/environment error.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $Check
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$ogPath = Join-Path $repoRoot 'site\assets\social-card.png'
$ghPath = Join-Path $repoRoot 'publishing\promotion\github-social-preview.png'

Add-Type -AssemblyName System.Drawing

$specs = @(
    @{ Path = $ogPath; Width = 1200; Height = 630; Label = 'OG social card' },
    @{ Path = $ghPath; Width = 1280; Height = 640; Label = 'GitHub social preview' }
)

if ($Check) {
    $failures = [System.Collections.Generic.List[string]]::new()
    foreach ($s in $specs) {
        if (-not (Test-Path -LiteralPath $s.Path -PathType Leaf)) {
            $failures.Add("Missing $($s.Label): $($s.Path)")
            continue
        }
        $len = (Get-Item -LiteralPath $s.Path).Length
        if ($len -ge 1048576 -or $len -le 0) {
            $failures.Add("$($s.Label) byte size out of range (0 < $len < 1048576): $($s.Path)")
        }
        $img = [System.Drawing.Image]::FromFile($s.Path)
        try {
            if ($img.Width -ne $s.Width -or $img.Height -ne $s.Height) {
                $failures.Add("$($s.Label) dimensions expected $($s.Width)x$($s.Height), got $($img.Width)x$($img.Height)")
            }
        } finally {
            $img.Dispose()
        }
    }
    if ($failures.Count -gt 0) {
        $failures | ForEach-Object { Write-Output "FAIL: $_" }
        exit 1
    }
    Write-Output 'build-social-cards: PASS (1200x630 and 1280x640, < 1 MB)'
    exit 0
}

& pwsh -NoProfile -STA -File (Join-Path $repoRoot 'scripts/builders/build-identity.ps1')
exit $LASTEXITCODE
