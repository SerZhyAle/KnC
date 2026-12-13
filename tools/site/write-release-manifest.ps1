#requires -Version 7.0
<#
.SYNOPSIS
    Populate publishing/release-manifest.json from published GitHub Releases, winget-pkgs, and optional web build stamp.

.DESCRIPTION
    Queries GitHub Releases for the newest published non-draft release of each KnC edition
    (desktop-v*, v*, wear-v*, web-v*), resolves asset sizes and companion .sha256 files, checks
    microsoft/winget-pkgs for SZA.KnC, and optionally records a build-time web edition version/date.

    Exit codes:
      0  Manifest written successfully.
      1  Manifest could not be written or unexpected failure.
      2  Invalid invocation parameters.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Repository = 'SerZhyAle/KnC',
    [string] $OutPath = '',
    [string] $WebVersion = '',
    [string] $WebDate = '',
    [switch] $Offline
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$targetPath = if ([string]::IsNullOrWhiteSpace($OutPath)) {
    Join-Path $repoRoot 'publishing/release-manifest.json'
} else {
    [System.IO.Path]::GetFullPath($OutPath)
}

if (-not [string]::IsNullOrWhiteSpace($WebDate) -and $WebDate -notmatch '^\d{4}-\d{2}-\d{2}$') {
    Write-Error "WebDate must be yyyy-MM-dd (got '$WebDate')" -ErrorAction Continue
    exit 2
}

$headers = @{
    'User-Agent' = 'KnC-Site-Renderer/1'
    'Accept' = 'application/vnd.github+json'
}
if (-not [string]::IsNullOrWhiteSpace($env:GITHUB_TOKEN)) {
    $headers['Authorization'] = "Bearer $($env:GITHUB_TOKEN)"
}

function Invoke-GitHubJson([string]$Uri) {
    try {
        return Invoke-RestMethod -Uri $Uri -Headers $headers -Method Get -TimeoutSec 20
    } catch {
        return $null
    }
}

function Invoke-TextUrl([string]$Uri) {
    try {
        $resp = Invoke-WebRequest -Uri $Uri -Headers @{ 'User-Agent' = 'KnC-Site-Renderer/1' } -Method Get -TimeoutSec 20
        # GitHub serves a .sha256 asset as application/octet-stream, so the body arrives as bytes.
        return $resp.Content -is [byte[]] ? [System.Text.Encoding]::UTF8.GetString($resp.Content) : [string]$resp.Content
    } catch {
        return ''
    }
}

$editions = [ordered]@{
    desktop = $null
    android = $null
    wear = $null
    web = $null
}
$wingetLive = $false

if (-not $Offline) {
    # Invoke-RestMethod hands a JSON array on as one object; only a stored answer is walked item by item.
    $answer = Invoke-GitHubJson "https://api.github.com/repos/$Repository/releases?per_page=100"
    if ($null -eq $answer) {
        # Writing "no releases" here would publish a site without its download buttons.
        Write-Error "GitHub did not answer with the releases of $Repository; pass -Offline to write an empty manifest" -ErrorAction Continue
        exit 1
    }
    $releases = @($answer |
        Where-Object { $_ -and -not $_.draft -and -not $_.prerelease })

    $patterns = [ordered]@{
        desktop = '^desktop-v(\d{2}\.\d{4}\.\d{4})$'
        android = '^v(\d{2}\.\d{4}\.\d{4})$'
        wear    = '^wear-v(\d{2}\.\d{4}\.\d{4})$'
        web     = '^web-v(\d{2}\.\d{4}\.\d{4})$'
    }

    foreach ($ed in $patterns.Keys) {
        $rx = $patterns[$ed]
        $matching = @($releases | Where-Object { [string]$_.tag_name -match $rx } |
            Sort-Object { [datetime]$_.published_at } -Descending)
        foreach ($rel in $matching) {
            $tag = [string]$rel.tag_name
            $ver = if ($tag -match $rx) { $Matches[1] } else { $tag }
            $pubDate = ([datetime]$rel.published_at).ToUniversalTime().ToString('yyyy-MM-dd')
            $allAssets = @($rel.assets | Where-Object { $_ })
            $shaMap = @{}
            foreach ($a in $allAssets) {
                $name = [string]$a.name
                if ($name.EndsWith('.sha256')) {
                    $base = $name.Substring(0, $name.Length - 7)
                    $shaText = (Invoke-TextUrl ([string]$a.browser_download_url)).Trim()
                    if ($shaText -match '([0-9a-fA-F]{64})') {
                        $shaMap[$base] = $Matches[1].ToLowerInvariant()
                    }
                }
            }
            $binaryAssets = @($allAssets | Where-Object { -not ([string]$_.name).EndsWith('.sha256') })
            if ($ed -ne 'web' -and $binaryAssets.Count -eq 0) { continue }

            $assetRows = @($binaryAssets | ForEach-Object {
                $aname = [string]$_.name
                [ordered]@{
                    name = $aname
                    url = [string]$_.browser_download_url
                    sizeBytes = [int64]$_.size
                    sha256 = if ($shaMap.ContainsKey($aname)) { $shaMap[$aname] } else { '' }
                }
            })
            $editions[$ed] = [ordered]@{
                version = $ver
                tag = $tag
                date = $pubDate
                assets = $assetRows
            }
            break
        }
    }

    if ($null -ne $editions['desktop']) {
        $wingetCheck = Invoke-GitHubJson 'https://api.github.com/repos/microsoft/winget-pkgs/contents/manifests/s/SZA/KnC'
        if ($null -ne $wingetCheck) {
            $wingetLive = $true
        }
    }
}

if ($null -eq $editions['web'] -and -not [string]::IsNullOrWhiteSpace($WebVersion)) {
    $resolvedDate = if (-not [string]::IsNullOrWhiteSpace($WebDate)) {
        $WebDate
    } else {
        [datetime]::UtcNow.ToString('yyyy-MM-dd')
    }
    $editions['web'] = [ordered]@{
        version = $WebVersion.Trim()
        tag = "web-v$($WebVersion.Trim())"
        date = $resolvedDate
        assets = @()
    }
}

$manifest = [ordered]@{
    schema = '1'
    winget = $wingetLive
    editions = $editions
}

try {
    $json = ($manifest | ConvertTo-Json -Depth 8).Replace("`r`n", "`n") + "`n"
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    $parent = Split-Path -Parent $targetPath
    if (-not (Test-Path -LiteralPath $parent)) {
        $null = New-Item -ItemType Directory -Force -Path $parent
    }
    [IO.File]::WriteAllText($targetPath, $json, $utf8NoBom)
} catch {
    Write-Error "write-release-manifest: FAIL ($($_.Exception.Message))" -ErrorAction Continue
    exit 1
}

$liveNames = @($editions.Keys | Where-Object { $null -ne $editions[$_] })
$summary = if ($liveNames.Count -gt 0) { $liveNames -join ',' } else { 'none' }
Write-Output "write-release-manifest: PASS (editions=$summary, winget=$wingetLive, path=$targetPath)"
exit 0
