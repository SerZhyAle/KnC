#requires -Version 7.0
<#
.SYNOPSIS
    Produce one telemetry-free KnC promotion metrics checkpoint as a dated JSON file (PROMOTION.md section 7).

.DESCRIPTION
    Reads only the public or owner-held counters the platforms already publish, through the GitHub CLI:
    repository stars, forks, watchers, open issues, description, homepage, topics,
    usesCustomOpenGraphImage (GraphQL), every release asset download_count excluding checksum files,
    and the 14-day GitHub traffic views/clones when the authenticated account can read them.
    Counters owned by store and search consoles (Google Play installs, Microsoft Partner Center
    acquisitions, Search Console and Bing indexed counts) are written "unknown", never estimated;
    they are read by the owner in their consoles and recorded separately.

    The checkpoint file is one per day: checkpoint-<yyyy-MM-dd, UTC>.json. Re-running on a day whose
    file already exists succeeds without changing it; pass -Force to replace that file.

        pwsh -NoProfile -File scripts/release/write-promotion-checkpoint.ps1 [-Force]

    Exit codes:
      0  Checkpoint written, or the day's file already existed (use -Force to replace).
      1  A required counter could not be read (gh missing or not authenticated, repository or
         releases endpoint failed) or the checkpoint file could not be written. Traffic endpoints
         are optional: a failure there is recorded as "unknown" and still exits 0.
      2  Invalid invocation (empty -Owner, -Repo or -OutputDir).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Owner = 'SerZhyAle',
    [string] $Repo = 'knc',
    # Default: <repoRoot>/publishing/promotion/metrics (created when absent).
    [string] $OutputDir = '',
    [switch] $Force
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))

if ([string]::IsNullOrWhiteSpace($Owner) -or [string]::IsNullOrWhiteSpace($Repo)) {
    Write-Error 'write-promotion-checkpoint: -Owner and -Repo must not be empty.' -ErrorAction Continue
    exit 2
}
if ($OutputDir -eq '') { $OutputDir = Join-Path $repoRoot 'publishing\promotion\metrics' }
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    Write-Error 'write-promotion-checkpoint: -OutputDir must not be empty.' -ErrorAction Continue
    exit 2
}
if (-not (Test-Path -LiteralPath $OutputDir -PathType Container)) {
    New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
}

if (-not (Get-Command gh -ErrorAction Ignore)) {
    Write-Error 'write-promotion-checkpoint: gh (GitHub CLI) is not available; cannot read counters.' -ErrorAction Continue
    exit 1
}

# Reads one gh api endpoint and returns the parsed JSON, or $null with a reason captured in $script:lastReadError.
function Read-GhJson {
    param([Parameter(Mandatory)][string[]] $GhArgs)
    $script:lastReadError = ''
    $out = & gh @GhArgs 2>$null
    if ($LASTEXITCODE -ne 0) {
        $script:lastReadError = "gh api exited $LASTEXITCODE"
        return $null
    }
    $text = ($out -join "`n").Trim()
    if ($text -eq '') {
        $script:lastReadError = 'gh api returned no output'
        return $null
    }
    try { $parsed = $text | ConvertFrom-Json -Depth 32 }
    catch {
        $script:lastReadError = "gh api returned unparseable JSON: $($_.Exception.Message)"
        return $null
    }
    if ($null -eq $parsed) { return ,@() }   # a top-level empty JSON array parses to no output
    return $parsed
}

# Optional counter: "unknown" with the reason on any failure, never an estimate and never a failed run.

$repoInfo = Read-GhJson @('api', "repos/$Owner/$Repo")
if ($null -eq $repoInfo) {
    Write-Error "write-promotion-checkpoint: cannot read repository counters for $Owner/$Repo ($script:lastReadError)." -ErrorAction Continue
    exit 1
}

$releases = Read-GhJson @('api', "repos/$Owner/$Repo/releases")
if ($null -eq $releases) {
    Write-Error "write-promotion-checkpoint: cannot read release asset counters for $Owner/$Repo ($script:lastReadError)." -ErrorAction Continue
    exit 1
}

$graphQuery = "query { repository(owner:`"$Owner`", name:`"$Repo`") { usesCustomOpenGraphImage } }"
$graphResult = Read-GhJson @('api', 'graphql', '-f', "query=$graphQuery")
$usesCustomOpenGraphImage = if ($null -ne $graphResult -and $null -ne $graphResult.data.repository) {
    [bool] $graphResult.data.repository.usesCustomOpenGraphImage
} else {
    'unknown'
}

$trafficViews = Read-GhJson @('api', "repos/$Owner/$Repo/traffic/views")
$trafficClones = Read-GhJson @('api', "repos/$Owner/$Repo/traffic/clones")
$trafficViewsCount = if ($null -ne $trafficViews -and $null -ne $trafficViews.PSObject.Properties['count']) { [int] $trafficViews.count } else { 'unknown' }
$trafficUniques = if ($null -ne $trafficViews -and $null -ne $trafficViews.PSObject.Properties['uniques']) { [int] $trafficViews.uniques } else { 'unknown' }
$trafficClonesCount = if ($null -ne $trafficClones -and $null -ne $trafficClones.PSObject.Properties['count']) { [int] $trafficClones.count } else { 'unknown' }

$releaseAssets = @()
$releaseDownloadsTotal = 0
foreach ($release in @($releases)) {
    foreach ($asset in @($release.assets)) {
        if ($asset.name -match '\.sha256$') { continue }
        $downloads = [int] $asset.download_count
        $releaseAssets += [pscustomobject]@{ tag = [string] $release.tag_name; asset = [string] $asset.name; downloads = $downloads }
        $releaseDownloadsTotal += $downloads
    }
}

$utcNow = (Get-Date).ToUniversalTime()
$date = $utcNow.ToString('yyyy-MM-dd')

$checkpoint = [pscustomobject]@{
    schema       = '1'
    date         = $date
    generatedAt  = $utcNow.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'")
    repository   = "$Owner/$Repo"
    counters     = [pscustomobject]@{
        stars                   = [int] $repoInfo.stargazers_count
        forks                   = [int] $repoInfo.forks_count
        watchers                = [int] $repoInfo.subscribers_count
        openIssues              = [int] $repoInfo.open_issues_count
        usesCustomOpenGraphImage = $usesCustomOpenGraphImage
        releaseAssets           = $releaseAssets
        releaseDownloadsTotal   = $releaseDownloadsTotal
        trafficViews14d         = $trafficViewsCount
        trafficUniques14d       = $trafficUniques
        trafficClones14d        = $trafficClonesCount
    }
    consoleCounters = [pscustomobject]@{
        playInstalls          = 'unknown'
        msStoreAcquisitions   = 'unknown'
        searchConsoleIndexed  = 'unknown'
        bingIndexed           = 'unknown'
    }
    metadata = [pscustomobject]@{
        description = [string] $repoInfo.description
        homepage    = [string] $repoInfo.homepage
        topics      = @($repoInfo.topics)
    }
    notes = 'Telemetry-free checkpoint (PROMOTION.md section 7). Store and search console counters are owner-held and read in their consoles; unknown never means zero.'
}

$path = Join-Path $OutputDir "checkpoint-$date.json"
if ((Test-Path -LiteralPath $path -PathType Leaf) -and -not $Force) {
    Write-Output "write-promotion-checkpoint: $path already exists (use -Force to replace)."
    exit 0
}

try {
    $json = $checkpoint | ConvertTo-Json -Depth 32
    Set-Content -LiteralPath $path -Value $json -Encoding utf8NoBOM
} catch {
    Write-Error "write-promotion-checkpoint: cannot write $path ($($_.Exception.Message))." -ErrorAction Continue
    exit 1
}

Write-Output "write-promotion-checkpoint: $path"
exit 0
