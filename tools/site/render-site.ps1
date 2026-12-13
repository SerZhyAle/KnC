#requires -Version 7.0
<#
.SYNOPSIS
    Deterministic single-source static site renderer and byte-exact checker for KnC (https://knc.sza.od.ua).

.DESCRIPTION
    Reads tools/site/site-data.json, publishing/identities.json, publishing/privacy/posture-inventory.json,
    and CHANGELOG.md, and renders all 21 localized pages (en, ru, uk across 7 groups), 404.html, ua/ forwarder,
    CNAME, .nojekyll, robots.txt, sitemap.xml, and routes.json into site/ with UTF-8 (no BOM) and LF endings.

    Pass -Check to render into an isolated temporary folder and verify byte-exact equality with site/,
    plus sza-kit.css SHA-256 and social-card artwork dimensions.

    Exit codes: 0 success, 1 drift or validation failure under -Check, 2 missing/invalid input.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [switch] $Check
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$siteDir = Join-Path $repoRoot 'site'
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$expectedKitSha = '40061d690214ab92a8350901739caaa8d101dfcd51b0105272ec73df45e7bd03'

function Read-JsonUtf8([string]$RelPath) {
    $full = Join-Path $repoRoot ($RelPath -replace '/', '\')
    if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
        throw "Missing required input file: $RelPath"
    }
    return ([IO.File]::ReadAllText($full, $utf8NoBom) | ConvertFrom-Json -AsHashtable -ErrorAction Stop)
}

function Esc([string]$Text) {
    if ($null -eq $Text) { return '' }
    return [System.Net.WebUtility]::HtmlEncode($Text)
}

function Write-LfFile([string]$BaseDir, [string]$RelPath, [string]$Content) {
    $full = Join-Path $BaseDir ($RelPath -replace '/', '\')
    $parent = Split-Path -Parent $full
    if (-not (Test-Path -LiteralPath $parent)) {
        $null = New-Item -ItemType Directory -Force -Path $parent
    }
    $normalized = $Content.Replace("`r`n", "`n").Replace("`r", "`n")
    [IO.File]::WriteAllText($full, $normalized, $utf8NoBom)
}

function Get-GroupPath([array]$Groups, [string]$GroupId, [string]$Locale) {
    $g = $Groups | Where-Object { $_.id -eq $GroupId } | Select-Object -First 1
    if ($null -eq $g) { throw "Unknown page group: $GroupId" }
    return [string]$g[$Locale]
}

function Get-SourceLastMod([string[]]$RelPaths) {
    $dates = [System.Collections.Generic.List[string]]::new()
    foreach ($rel in $RelPaths) {
        $full = Join-Path $repoRoot ($rel -replace '/', '\')
        if (Test-Path -LiteralPath $full -PathType Leaf) {
            # Read git's whole output first: cutting the pipeline short leaves $LASTEXITCODE unset, so an
            # in-place render fell back to the file time while -Check (an earlier child set it) took the commit date.
            $gitOut = @(& git -C $repoRoot log -1 --format=%cs -- $rel 2>$null)
            $gitCode = $LASTEXITCODE
            $gitDate = if ($gitOut.Count) { [string]$gitOut[0] } else { '' }
            if ($gitCode -eq 0 -and $gitDate -match '^\d{4}-\d{2}-\d{2}$') {
                $dates.Add($gitDate)
            } else {
                $dates.Add((Get-Item -LiteralPath $full).LastWriteTimeUtc.ToString('yyyy-MM-dd'))
            }
        }
    }
    if ($dates.Count -eq 0) { return '2026-12-04' }
    return ($dates | Sort-Object -Descending | Select-Object -First 1)
}

function Parse-Changelog([string]$RelPath) {
    $full = Join-Path $repoRoot ($RelPath -replace '/', '\')
    if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
        throw "Missing CHANGELOG file: $RelPath"
    }
    $lines = [IO.File]::ReadAllLines($full, $utf8NoBom)
    $entries = [System.Collections.Generic.List[hashtable]]::new()
    $currentEntry = $null
    $currentCategory = $null
    foreach ($rawLine in $lines) {
        $line = $rawLine.TrimEnd()
        if ($line -match '^##\s+\[([^\]]+)\](?:\s*-\s*(.+))?$') {
            $tag = $Matches[1].Trim()
            $date = if ($Matches[2]) { $Matches[2].Trim() } else { '' }
            $currentEntry = @{
                tag = $tag
                date = $date
                isCurrent = ($tag -ieq 'Unreleased')
                categories = [System.Collections.Generic.List[hashtable]]::new()
            }
            $entries.Add($currentEntry)
            $currentCategory = $null
        } elseif ($currentEntry -and $line -match '^###\s+(.+)$') {
            $currentCategory = @{
                name = $Matches[1].Trim()
                items = [System.Collections.Generic.List[hashtable]]::new()
            }
            $currentEntry.categories.Add($currentCategory)
        } elseif ($currentEntry -and $currentCategory -and $line -match '^-\s+(.+)$') {
            $item = $Matches[1].Trim()
            $editionList = @()
            if ($item -match '<!--\s*editions:\s*([^>]+?)\s*-->') {
                $editionList = @($Matches[1].Trim() -split '\s*,\s*' | Where-Object { $_ })
                $item = ($item -replace '\s*<!--\s*editions:[^>]+-->', '').Trim()
            }
            $currentCategory.items.Add(@{
                text = $item
                editions = $editionList
            })
        }
    }
    return $entries
}

$data = Read-JsonUtf8 'tools/site/site-data.json'
$identities = Read-JsonUtf8 'publishing/identities.json'
$posture = Read-JsonUtf8 'publishing/privacy/posture-inventory.json'
$releases = Read-JsonUtf8 'publishing/release-manifest.json'
$contentStrings = Read-JsonUtf8 'content/strings/strings.json'
$channelsPath = Join-Path $repoRoot 'docs\releases\channels.json'
$channelsData = if (Test-Path -LiteralPath $channelsPath -PathType Leaf) {
    [IO.File]::ReadAllText($channelsPath, $utf8NoBom) | ConvertFrom-Json -AsHashtable -ErrorAction Stop
} else {
    @{ channels = @() }
}
$changelogEntries = Parse-Changelog 'CHANGELOG.md'

$releaseRows = @(foreach ($edition in @('desktop', 'android', 'wear')) {
    $entry = $releases.editions[$edition]
    if ($null -eq $entry) { continue }
    foreach ($asset in @($entry.assets)) {
        @{
            edition = $edition
            version = [string]$entry.version
            date = [string]$entry.date
            name = [string]$asset.name
            url = [string]$asset.url
            sha256 = [string]$asset.sha256
            size = ([double]$asset.sizeBytes / 1MB).ToString('0.0', [cultureinfo]::InvariantCulture) + ' MB'
        }
    }
})
$hasDesktop = ($null -ne $releases.editions['desktop'] -and @($releases.editions['desktop'].assets).Count -gt 0)
$hasWinget = [bool]$releases.winget
$hasMsStore = @($channelsData.channels | Where-Object { $_ -and $_.channel -eq 'msstore' }).Count -gt 0
$webRelease = $releases.editions['web']
$liveChannels = @('web') + @($releaseRows | ForEach-Object { $_.edition } | Select-Object -Unique)
if ($hasWinget) { $liveChannels += 'winget' }
$platformNames = [ordered]@{ desktop = 'Windows'; web = 'Web'; android = 'Android'; wear = 'Wear OS' }
$livePlatforms = @($platformNames.Keys | Where-Object { $liveChannels -contains $_ })
$operatingSystems = ($livePlatforms | ForEach-Object { $platformNames[$_] }) -join ', '

if ([string]$identities.web.origin -cne [string]$data.origin) {
    throw "Origin mismatch between identities.json ($($identities.web.origin)) and site-data.json ($($data.origin))"
}
if ([string]$identities.publicName -cne [string]$data.publicName) {
    throw "Public name mismatch between identities.json and site-data.json"
}

$origin = [string]$data.origin
$groups = @($data.groups)
$locales = @('en', 'ru', 'uk')

function Build-PrePaintScript([bool]$IsRootLanding) {
    if ($IsRootLanding) {
        return @"
<script>
(function(){try{
  var h=document.documentElement;
  var t=localStorage.getItem('sza-theme');
  if(t!=='dark'&&t!=='light')t=matchMedia('(prefers-color-scheme: light)').matches?'light':'dark';
  h.setAttribute('data-theme',t);
  h.setAttribute('data-ui-profile',matchMedia('(pointer: coarse)').matches?'touch':'pointer');
  var q=(location.search.match(/[?&]lang=(ru|en|uk|ua)\b/i)||location.search.match(/[?&]l=(ru|en|uk|ua)\b/i)||[])[1];
  if(q){q=q.toLowerCase();if(q==='uk')q='ua';if(q==='ru'){localStorage.setItem('sza-lang','ru');location.replace('/ru/'+location.hash);return;}if(q==='ua'){localStorage.setItem('sza-lang','ua');location.replace('/uk/'+location.hash);return;}if(q==='en'){localStorage.setItem('sza-lang','en');return;}}
  var s=localStorage.getItem('sza-lang');
  if(s==='uk')s='ua';
  if(s==='ru'){location.replace('/ru/'+location.hash);return;}
  if(s==='ua'){location.replace('/uk/'+location.hash);return;}
}catch(e){}})();
</script>
"@.Trim()
    }
    return @"
<script>
(function(){try{
  var h=document.documentElement;
  var t=localStorage.getItem('sza-theme');
  if(t!=='dark'&&t!=='light')t=matchMedia('(prefers-color-scheme: light)').matches?'light':'dark';
  h.setAttribute('data-theme',t);
  h.setAttribute('data-ui-profile',matchMedia('(pointer: coarse)').matches?'touch':'pointer');
}catch(e){}})();
</script>
"@.Trim()
}

function Build-Head([string]$GroupId, [string]$Locale, [hashtable]$PageData, [string]$JsonLd) {
    $routePath = Get-GroupPath $groups $GroupId $Locale
    $canonical = "$origin$routePath"
    $enUrl = "$origin$(Get-GroupPath $groups $GroupId 'en')"
    $ruUrl = "$origin$(Get-GroupPath $groups $GroupId 'ru')"
    $ukUrl = "$origin$(Get-GroupPath $groups $GroupId 'uk')"
    $ogLocale = [string]$data.ogLocales[$Locale]
    $chrome = $data.chrome[$Locale]
    $socialUrl = "$origin$($data.socialCardPath)"
    $prePaint = Build-PrePaintScript ($GroupId -eq 'landing' -and $Locale -eq 'en')

    $altOgLocales = @($locales | Where-Object { $_ -ne $Locale } | ForEach-Object {
        "  <meta property=`"og:locale:alternate`" content=`"$($data.ogLocales[$_])`">"
    }) -join "`n"

    return @"
<!DOCTYPE html>
<html lang="$Locale" data-theme="dark">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta name="theme-color" content="#0a0f0a">
  <title>$(Esc $PageData.title)</title>
  <meta name="description" content="$(Esc $PageData.description)">
  <link rel="canonical" href="$canonical">
  <link rel="alternate" hreflang="en" href="$enUrl">
  <link rel="alternate" hreflang="ru" href="$ruUrl">
  <link rel="alternate" hreflang="uk" href="$ukUrl">
  <link rel="alternate" hreflang="x-default" href="$enUrl">
  <meta property="og:type" content="website">
  <meta property="og:site_name" content="$(Esc $chrome.localizedProductName)">
  <meta property="og:title" content="$(Esc $PageData.title)">
  <meta property="og:description" content="$(Esc $PageData.description)">
  <meta property="og:url" content="$canonical">
  <meta property="og:locale" content="$ogLocale">
$altOgLocales
  <meta property="og:image" content="$socialUrl">
  <meta property="og:image:width" content="1200">
  <meta property="og:image:height" content="630">
  <meta property="og:image:alt" content="$(Esc $chrome.socialAlt)">
  <meta name="twitter:card" content="summary_large_image">
  <meta name="twitter:title" content="$(Esc $PageData.title)">
  <meta name="twitter:description" content="$(Esc $PageData.description)">
  <meta name="twitter:image" content="$socialUrl">
  <link rel="icon" type="image/svg+xml" href="/assets/favicon.svg">
  <link rel="apple-touch-icon" href="/assets/apple-touch-icon.png">
  <link rel="manifest" href="/site.webmanifest">
  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Manrope:wght@400;500;600;700;800&family=Golos+Text:wght@400;500;600;700&display=swap" rel="stylesheet">
  $prePaint
  <link rel="stylesheet" href="/assets/sza-kit.css">
  <link rel="stylesheet" href="/assets/site.css">
  <script type="application/ld+json">$JsonLd</script>
</head>
"@
}

function Build-Header([string]$GroupId, [string]$Locale) {
    $chrome = $data.chrome[$Locale]
    $homePath = Get-GroupPath $groups 'landing' $Locale
    $guidePath = Get-GroupPath $groups 'guide' $Locale
    $ruHref = Get-GroupPath $groups $GroupId 'ru'
    $enHref = Get-GroupPath $groups $GroupId 'en'
    $uaHref = Get-GroupPath $groups $GroupId 'uk'

    $ruPressed = if ($Locale -eq 'ru') { 'true' } else { 'false' }
    $enPressed = if ($Locale -eq 'en') { 'true' } else { 'false' }
    $uaPressed = if ($Locale -eq 'uk') { 'true' } else { 'false' }

    $guideCurrent = if ($GroupId -eq 'guide') { ' aria-current="page"' } else { '' }
    $ctaHtml = if ($GroupId -eq 'landing') {
        "    <a class=`"btn btn-primary`" href=`"#get`"><span>$(Esc $chrome.navGet)</span></a>"
    } else {
        "    <a class=`"btn btn-primary`" href=`"$homePath#get`"><span>$(Esc $chrome.navGet)</span></a>"
    }

    return @"
<a class="skip-link" href="#main">$(Esc $chrome.skipToContent)</a>
<header class="site-header">
  <a class="brand" href="$homePath">$(Esc $data.shortName)<span class="dot">.</span></a>
  <nav class="header-nav" aria-label="$(Esc $chrome.siteNavLabel)">
    <a class="header-link" href="$guidePath"$guideCurrent>$(Esc $chrome.navGuide)</a>
  </nav>
  <div class="seg" role="group" aria-label="$(Esc $chrome.languageLabel)">
    <button type="button" data-lang="ru" data-href="$ruHref" aria-pressed="$ruPressed">RU</button><button type="button" data-lang="en" data-href="$enHref" aria-pressed="$enPressed">EN</button><button type="button" data-lang="ua" data-href="$uaHref" aria-pressed="$uaPressed">UA</button>
  </div>
  <button type="button" class="theme-btn" id="themeBtn" data-label-light="$(Esc $chrome.themeToLight)" data-label-dark="$(Esc $chrome.themeToDark)" aria-label="$(Esc $chrome.themeToLight)" title="$(Esc $chrome.themeToLight)"><span class="gi gi-theme" aria-hidden="true"></span></button>
$ctaHtml
</header>
"@
}

function Build-Footer([string]$GroupId, [string]$Locale, [bool]$IncludeGrid) {
    $hubHref = if ($Locale -eq 'en') { [string]$data.hubUrl } else { "$($data.hubUrl)/$Locale/" }
    $chrome = $data.chrome[$Locale]
    $linksHtml = (@($chrome.footerLinks | Where-Object { $hasDesktop -or ([string]$_.group -ne 'install-trust') } | ForEach-Object {
        $href = Get-GroupPath $groups ([string]$_.group) $Locale
        "      <a href=`"$href`">$(Esc $_.label)</a>"
    }) -join "`n")

    $enHref = Get-GroupPath $groups $GroupId 'en'
    $ruHref = Get-GroupPath $groups $GroupId 'ru'
    $ukHref = Get-GroupPath $groups $GroupId 'uk'
    $enLangHref = if ($GroupId -eq 'landing') { '/?lang=en' } else { $enHref }

    $gridSection = ''
    if ($IncludeGrid) {
        $cards = @($data.familyMap | ForEach-Object {
            $typeLabel = [string]$_.type[$Locale]
            "      <a href=`"$(Esc $_.url)`"><b>$(Esc $_.tool)</b><span>$(Esc $typeLabel)</span></a>"
        }) -join "`n"
        $gridSection = @"
    <p class="footer-section-title">$(Esc $chrome.footerMoreTools)</p>
    <div class="tools-grid">
$cards
    </div>
"@
    }

    return @"
<footer class="site-footer">
  <div class="container">
    <nav class="footer-links" aria-label="$(Esc $chrome.footerNavLabel)">
$linksHtml
    </nav>
    <nav class="footer-links" aria-label="$(Esc $chrome.languageLabel)">
      <a href="$enLangHref" hreflang="en" lang="en" data-lang="en">English</a>
      <a href="$ruHref" hreflang="ru" lang="ru" data-lang="ru">Русский</a>
      <a href="$ukHref" hreflang="uk" lang="uk" data-lang="ua">Українська</a>
    </nav>
$gridSection
    <div class="footer-bottom">
      <span>&copy; 2026 $(Esc $chrome.footerAuthorPrefix) <a href="$hubHref">$(Esc $chrome.footerAuthorName)</a></span>
      <span><a href="$hubHref">sza.od.ua</a> - <a href="$($data.issueTrackerUrl)">$(Esc $chrome.footerIssuesLabel)</a> - <a href="$($data.githubProfileUrl)">GitHub</a> - $(Esc $chrome.footerContactLabel) <a href="mailto:$($data.contactEmail)?subject=KnC%20support">$($data.contactEmail)</a></span>
    </div>
  </div>
</footer>
<button type="button" class="to-top" id="toTop" aria-label="$(Esc $chrome.toTop)" title="$(Esc $chrome.toTop)"><span class="gi gi-top" aria-hidden="true"></span></button>
<span class="sr" role="status" aria-live="polite" id="status"></span>
<script src="/assets/site.js"></script>
</body>
</html>
"@
}

function Build-LandingBody([string]$Locale, [hashtable]$P) {
    $chrome = $data.chrome[$Locale]
    $guidePath = Get-GroupPath $groups 'guide' $Locale
    $historyPath = Get-GroupPath $groups 'history' $Locale
    $trustPath = Get-GroupPath $groups 'install-trust' $Locale
    $playHref = if ($Locale -eq 'en') { '/play/' } else { "/play/?lang=$Locale" }

    $proofCardsHtml = (@($P.proofCards | ForEach-Object {
        @"
      <article class="proof-card">
        <p class="kicker">$(Esc $_.kicker)</p>
        <strong>$(Esc $_.title)</strong>
        <p>$(Esc $_.text)</p>
      </article>
"@
    }) -join "`n")

    $quickItems = @($P.quickstart)
    if ($releaseRows.Count -gt 0 -and $P.quickstartDownload) {
        $quickItems[0] = "$($quickItems[0]) $($P.quickstartDownload)"
    }
    $quickItemsHtml = (@($quickItems | ForEach-Object { "        <li>$(Esc $_)</li>" }) -join "`n")

    $getParts = @(@('web', 'desktop', 'winget', 'android', 'wear') |
        Where-Object { $liveChannels -contains $_ } |
        ForEach-Object { [string]$P.getMetaParts[$_] })
    $getMeta = "$($P.getMetaPrefix) $($getParts -join ', ')."

    $webVersionHtml = ''
    if ($null -ne $webRelease -and $webRelease.version) {
        $verText = if ($webRelease.date) { "$($webRelease.version) - $($webRelease.date)" } else { [string]$webRelease.version }
        $webVersionHtml = "`n    <p class=`"get-version`">$(Esc $P.webVersionPrefix) <strong>$(Esc $verText)</strong></p>"
    }

    $releaseControls = ''
    $releaseList = ''
    if ($releaseRows.Count -gt 0) {
        $trustBtn = if ($hasDesktop) { "`n      <a class=`"btn btn-ghost`" href=`"$trustPath`"><span>$(Esc $P.trustLinkLabel)</span></a>" } else { '' }
        $releaseControls = "`n      <a class=`"btn`" href=`"$($data.releasesLatestUrl)`"><span>$(Esc $P.githubReleasesLabel)</span></a>$trustBtn"
        $releaseList = "`n    <ul class=`"prose-list`">`n" + (@($releaseRows | ForEach-Object {
            $shaPart = if ($_.sha256) { " - SHA-256 <code>$(Esc $_.sha256)</code>" } else { '' }
            "      <li><a href=`"$(Esc $_.url)`">$(Esc $P.downloadLabel) $(Esc $_.name) $(Esc $_.version)</a> ($($_.size)) - $(Esc $_.date)$shaPart</li>"
        }) -join "`n") + "`n    </ul>"
    }

    $wingetBox = ''
    if ($hasWinget) {
        $wingetBox = @"

    <div class="copybox">
      <span class="cb-text"><span class="tok">$(Esc $P.copyBoxPrefix)</span> $(Esc $P.copyBoxRest)</span>
      <button type="button" class="copy" data-copy="$(Esc $data.wingetCommand)"><span class="gi gi-copy" aria-hidden="true"></span><span class="cl"><span class="cl-idle">$(Esc $chrome.copyIdle)</span><span class="cl-done">$(Esc $chrome.copyDone)</span></span></button>
    </div>
"@
    }

    $featureCardsHtml = (@($P.features | ForEach-Object {
        $bullets = (@($_.bullets | ForEach-Object { "          <li>$(Esc $_)</li>" }) -join "`n")
        @"
      <article class="card">
        <h3>$(Esc $_.title)</h3>
        <ul>
$bullets
        </ul>
      </article>
"@
    }) -join "`n")

    $guideCardsHtml = (@($P.guidesCards | Where-Object { $hasDesktop -or ([string]$_.group -ne 'install-trust') } | ForEach-Object {
        $href = Get-GroupPath $groups ([string]$_.group) $Locale
        @"
      <a class="card" href="$href">
        <h3>$(Esc $_.title)</h3>
        <p>$(Esc $_.text)</p>
      </a>
"@
    }) -join "`n")

    $detailsHtml = (@($P.details | ForEach-Object {
        $paras = (@($_.paragraphs | ForEach-Object { "      <p>$(Esc $_)</p>" }) -join "`n")
        @"
    <details class="sec" id="$(Esc $_.id)">
      <summary><span class="secnum">$(Esc $_.num)</span><span>$(Esc $_.summary)</span></summary>
$paras
    </details>
"@
    }) -join "`n")

    return @"
<main id="main" class="container">
  <section class="hero">
    <div class="identity">
      <img class="product-icon" src="/assets/icon.png" width="104" height="104" alt="">
      <div>
        <p class="product-name">$(Esc $chrome.localizedProductName)</p>
        <p class="kicker">$(Esc $P.kicker)</p>
      </div>
    </div>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
    <div class="hero-actions">
      <a class="btn btn-primary" href="$playHref"><span>$(Esc $P.playWebLabel)</span></a>
      <span class="hero-note">$(Esc $P.heroFreeNote)</span>
    </div>
    <p class="get whatfor">$(Esc $P.whatfor)</p>
  </section>

  <section class="section" aria-labelledby="proof-title">
    <div class="section-head">
      <h2 id="proof-title">$(Esc $P.proofTitle)</h2>
    </div>
    <div class="proof-grid">
$proofCardsHtml
    </div>
  </section>

  <section class="section" aria-labelledby="demo-title">
    <div class="section-head">
      <h2 id="demo-title">$(Esc $P.demoTitle)</h2>
    </div>
    <figure class="demo-figure">
      <video class="demo-video" controls muted loop playsinline preload="metadata" poster="/assets/demo-poster.png" aria-label="$(Esc $P.demoAriaLabel)">
        <source src="/assets/demo.mp4" type="video/mp4">
      </video>
      <figcaption class="demo-caption">$(Esc $P.demoCaption)</figcaption>
    </figure>
  </section>

  <section class="get" id="get" aria-labelledby="get-title">
    <h2 id="get-title">$(Esc $P.getTitle)</h2>
    <div class="channels">
      <a class="btn btn-primary" href="$playHref"><span>$(Esc $P.playWebLabel)</span></a>
      <a class="btn btn-ghost" href="$($data.repositoryUrl)"><span>$(Esc $P.sourceCodeLabel)</span></a>$releaseControls
    </div>$webVersionHtml$releaseList$wingetBox
    <p class="get-meta">$(Esc $getMeta)</p>
    <h3>$(Esc $P.quickstartTitle)</h3>
    <ol class="quickstart">
$quickItemsHtml
    </ol>
  </section>

  <section class="section" aria-labelledby="features-title">
    <div class="section-head">
      <h2 id="features-title">$(Esc $P.featuresTitle)</h2>
    </div>
    <div class="grid">
$featureCardsHtml
    </div>
  </section>

  <section class="section" aria-labelledby="history-title">
    <div class="section-head">
      <h2 id="history-title">$(Esc $P.historyTitle)</h2>
      <a href="$historyPath">$(Esc $P.historyLinkLabel)</a>
    </div>
    <p class="section-intro">$(Esc $P.historyText)</p>
  </section>

  <section class="section" aria-labelledby="guides-title">
    <div class="section-head">
      <h2 id="guides-title">$(Esc $P.guidesTitle)</h2>
      <a href="$guidePath">$(Esc $chrome.navGuide)</a>
    </div>
    <p class="section-intro">$(Esc $P.guidesIntro)</p>
    <div class="grid">
$guideCardsHtml
    </div>
  </section>

  <section class="section" aria-labelledby="details-title">
    <div class="section-head">
      <h2 id="details-title">$(Esc $P.detailsTitle)</h2>
      <div class="btn-row">
        <button type="button" class="btn btn-ghost" id="expandAllBtn"><span>$(Esc $chrome.expandAll)</span></button>
        <button type="button" class="btn btn-ghost" id="collapseAllBtn"><span>$(Esc $chrome.collapseAll)</span></button>
      </div>
    </div>
$detailsHtml
  </section>
</main>
"@
}

function Build-Breadcrumbs([string]$Locale, [string]$PageTitle) {
    $chrome = $data.chrome[$Locale]
    $homePath = Get-GroupPath $groups 'landing' $Locale
    return @"
  <nav class="breadcrumbs" aria-label="$(Esc $chrome.breadcrumbLabel)">
    <a href="$homePath">$(Esc $chrome.breadcrumbHome)</a>
    <span aria-hidden="true">/</span>
    <span>$(Esc $PageTitle)</span>
  </nav>
"@
}

function Build-GuideBody([string]$Locale, [hashtable]$P) {
    $playHref = if ($Locale -eq 'en') { '/play/' } else { "/play/?lang=$Locale" }
    $sectionsHtml = (@($P.sections | ForEach-Object {
        $inner = ''
        if ($_.paragraphs) {
            $inner += (@($_.paragraphs | ForEach-Object { "    <p>$(Esc $_)</p>" }) -join "`n")
        }
        if ($_.bullets) {
            $items = (@($_.bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
            $inner += "`n    <ul class=`"prose-list`">`n$items`n    </ul>"
        }
        @"
  <section class="section" id="$(Esc $_.id)" aria-labelledby="h-$(Esc $_.id)">
    <div class="section-head"><h2 id="h-$(Esc $_.id)">$(Esc $_.heading)</h2></div>
$inner
  </section>
"@
    }) -join "`n")

    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>
$sectionsHtml
  <section class="section">
    <div class="btn-row">
      <a class="btn btn-primary" href="$playHref"><span>$(Esc $P.playCtaLabel)</span></a>
    </div>
  </section>
</main>
"@
}

function Build-HistoryBody([string]$Locale, [hashtable]$P) {
    $chrome = $data.chrome[$Locale]
    $milestonesHtml = (@($P.milestones | ForEach-Object {
        @"
    <article class="milestone">
      <p class="milestone-date">$(Esc $_.date)</p>
      <h2>$(Esc $_.title)</h2>
      <p>$(Esc $_.text)</p>
    </article>
"@
    }) -join "`n")

    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>
  <section class="timeline" aria-label="$(Esc $chrome.timelineLabel)">
$milestonesHtml
  </section>
  <aside class="note">
    <span class="tag">$(Esc $P.archiveNoteTag)</span>
    <p>$(Esc $P.archiveNoteText)</p>
  </aside>
</main>
"@
}

function Build-WhatsNewBody([string]$Locale, [hashtable]$P) {
    $chrome = $data.chrome[$Locale]
    $translations = $data.pages['whats-new'].translations
    $catLabels = if ($P.categoryLabels) { $P.categoryLabels } else { @{} }
    $datedEntries = @($changelogEntries | Where-Object { -not $_.isCurrent })
    $renderEntries = if ($datedEntries.Count -gt 0) {
        $datedEntries
    } else {
        @($changelogEntries | Where-Object { $_.isCurrent })
    }
    $filterWebOnly = ($datedEntries.Count -eq 0)

    $entriesHtml = (@($renderEntries | ForEach-Object {
        $isCut = (-not $_.isCurrent)
        $heading = if ($isCut) {
            if ($_.date) { "$($_.tag) - $($_.date)" } else { $_.tag }
        } elseif ($null -ne $webRelease -and $webRelease.version) {
            $verStamp = if ($webRelease.date) { "$($webRelease.version) - $($webRelease.date)" } else { [string]$webRelease.version }
            "$($P.webHeading) - $verStamp"
        } else {
            [string]$P.webHeading
        }
        $headingHtml = if ($isCut) {
            $releaseUrl = "$($data.repositoryUrl)/releases/tag/$($_.tag)"
            "<a href=`"$(Esc $releaseUrl)`">$(Esc $heading)</a>"
        } else {
            Esc $heading
        }
        $catsHtml = (@($_.categories | ForEach-Object {
            $catName = if ($catLabels.ContainsKey($_.name)) { [string]$catLabels[$_.name] } else { [string]$_.name }
            $selectedItems = @($_.items | Where-Object {
                if (-not $filterWebOnly) { $true }
                else { $_.editions.Count -eq 0 -or ($_.editions -contains 'web') }
            })
            if ($selectedItems.Count -eq 0) { return }
            $items = (@($selectedItems | ForEach-Object {
                $bareItem = [string]$_.text -replace '^\[[a-z, ]+\]\s+', ''
                $displayItem = if ($Locale -eq 'en') {
                    $bareItem
                } elseif ($translations.ContainsKey($bareItem) -and $translations[$bareItem].ContainsKey($Locale)) {
                    [string]$translations[$bareItem][$Locale]
                } else {
                    $bareItem
                }
                "        <li>$(Esc $displayItem)</li>"
            }) -join "`n")
            "      <h3>$(Esc $catName)</h3>`n      <ul>`n$items`n      </ul>"
        }) -join "`n")
        @"
    <article class="release-entry">
      <h2>$headingHtml</h2>
$catsHtml
    </article>
"@
    }) -join "`n")

    $noteFull = if ($releaseRows.Count -gt 0 -and $P.noteDownloadsText) {
        "$($P.noteText) $($P.noteDownloadsText)"
    } else {
        [string]$P.noteText
    }

    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>
  <section class="section" aria-label="$(Esc $chrome.releasesLabel)">
$entriesHtml
    <aside class="note">
      <span class="tag">$(Esc $P.noteTag)</span>
      <p>$(Esc $noteFull)</p>
    </aside>
  </section>
</main>
"@
}

function Build-PrivacyBody([string]$Locale, [hashtable]$P) {
    $b1 = (@($P.sec1Bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $b3 = (@($P.sec3Bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $b4 = (@($P.sec4Bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $th = (@($P.tableHeaders | ForEach-Object { "<th>$(Esc $_)</th>" }) -join '')
    $storeNote = if ($hasMsStore) { " $($P.msStoreStorageNote)" } else { '' }
    $trs = (@($P.tableRows | ForEach-Object {
        $tds = (@($_ | ForEach-Object { "<td>$(Esc $_.Replace('{msStore}', $storeNote))</td>" }) -join '')
        "        <tr>$tds</tr>"
    }) -join "`n")

    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>

  <section class="section" aria-labelledby="priv-1">
    <div class="section-head"><h2 id="priv-1">$(Esc $P.sec1Title)</h2></div>
    <ul class="prose-list">
$b1
    </ul>
  </section>

  <section class="section" aria-labelledby="priv-2">
    <div class="section-head"><h2 id="priv-2">$(Esc $P.sec2Title)</h2></div>
    <div class="table-wrap">
      <table class="data-table">
        <thead><tr>$th</tr></thead>
        <tbody>
$trs
        </tbody>
      </table>
    </div>
  </section>

  <section class="section" aria-labelledby="priv-3">
    <div class="section-head"><h2 id="priv-3">$(Esc $P.sec3Title)</h2></div>
    <ul class="prose-list">
$b3
    </ul>
  </section>

  <section class="section" aria-labelledby="priv-4">
    <div class="section-head"><h2 id="priv-4">$(Esc $P.sec4Title)</h2></div>
    <ul class="prose-list">
$b4
    </ul>
  </section>

  <section class="section" aria-labelledby="priv-5">
    <div class="section-head"><h2 id="priv-5">$(Esc $P.sec5Title)</h2></div>
    <p class="section-intro">$(Esc $P.sec5Text)</p>
  </section>
</main>
"@
}

function Build-SupportBody([string]$Locale, [hashtable]$P) {
    $b1 = (@($P.sec1Bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $b2 = (@($P.sec2Bullets | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>

  <section class="section" aria-labelledby="sup-1">
    <div class="section-head"><h2 id="sup-1">$(Esc $P.sec1Title)</h2></div>
    <ul class="prose-list">
$b1
    </ul>
    <div class="btn-row">
      <a class="btn btn-primary" href="$($data.issueTrackerUrl)"><span>GitHub Issues</span></a>
      <a class="btn" href="mailto:$($data.contactEmail)?subject=KnC%20support"><span>$($data.contactEmail)</span></a>
    </div>
  </section>

  <section class="section" aria-labelledby="sup-2">
    <div class="section-head"><h2 id="sup-2">$(Esc $P.sec2Title)</h2></div>
    <ul class="prose-list">
$b2
    </ul>
  </section>

  <section class="section" aria-labelledby="sup-3">
    <div class="section-head"><h2 id="sup-3">$(Esc $P.sec3Title)</h2></div>
    <p class="section-intro">$(Esc $P.sec3Text)</p>
  </section>
</main>
"@
}

function Build-InstallTrustBody([string]$Locale, [hashtable]$P) {
    $s2List = @($P.s2Bullets)
    if (($hasWinget -or $hasMsStore) -and $P.s2ChannelBullet) { $s2List += [string]$P.s2ChannelBullet }
    $s4List = @($P.s4Bullets)
    if ($hasMsStore -and $P.s4StoreBullet) { $s4List += [string]$P.s4StoreBullet }
    $b2 = (@($s2List | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $steps = (@($P.s3Steps | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    $b4 = (@($s4List | ForEach-Object { "      <li>$(Esc $_)</li>" }) -join "`n")
    return @"
<main id="main" class="container">
  <section class="hero">
$(Build-Breadcrumbs $Locale $P.h1)
    <p class="kicker">$(Esc $P.kicker)</p>
    <h1>$(Esc $P.h1)</h1>
    <p class="lead">$(Esc $P.lead)</p>
  </section>

  <section class="section" aria-labelledby="trust-1">
    <div class="section-head"><h2 id="trust-1">$(Esc $P.s1Title)</h2></div>
    <blockquote class="trust-quote">
      $(Esc $P.s1Quote)
      <small>$(Esc $P.s1QuoteSub)</small>
    </blockquote>
    <p class="section-intro">$(Esc $P.s1Text)</p>
  </section>

  <section class="section" aria-labelledby="trust-2">
    <div class="section-head"><h2 id="trust-2">$(Esc $P.s2Title)</h2></div>
    <ul class="prose-list">
$b2
    </ul>
  </section>

  <section class="section" aria-labelledby="trust-3">
    <div class="section-head"><h2 id="trust-3">$(Esc $P.s3Title)</h2></div>
    <ol class="quickstart">
$steps
    </ol>
    <aside class="note">
      <span class="tag">$(Esc $P.s3NoteTag)</span>
      <p>$(Esc $P.s3NoteText)</p>
    </aside>
  </section>

  <section class="section" aria-labelledby="trust-4">
    <div class="section-head"><h2 id="trust-4">$(Esc $P.s4Title)</h2></div>
    <ul class="prose-list">
$b4
    </ul>
  </section>
</main>
"@
}

function Render-AllTo([string]$OutDir) {
    $renderedFiles = [System.Collections.Generic.List[string]]::new()
    $sitemapRows = [System.Collections.Generic.List[string]]::new()

    $groupSources = @{
        'landing' = @('tools/site/site-data.json', 'publishing/identities.json', 'publishing/release-manifest.json')
        'guide' = @('tools/site/site-data.json', 'README.md')
        'history' = @('tools/site/site-data.json', 'content/knc26/HISTORY.md')
        'whats-new' = @('CHANGELOG.md', 'tools/site/site-data.json', 'publishing/release-manifest.json')
        'privacy' = @('tools/site/site-data.json', 'publishing/privacy/posture-inventory.json', 'docs/privacy.html')
        'support' = @('tools/site/site-data.json', 'docs/support/diagnostic-intake.md', 'publishing/identities.json')
        'install-trust' = @('tools/site/site-data.json', 'publishing/winget/SZA.KnC.template.yaml', 'publishing/release-manifest.json')
    }

    foreach ($g in $groups) {
        $gid = [string]$g.id
        $lastmod = Get-SourceLastMod $groupSources[$gid]
        $enUrl = "$origin$([string]$g['en'])"
        $ruUrl = "$origin$([string]$g['ru'])"
        $ukUrl = "$origin$([string]$g['uk'])"

        foreach ($loc in $locales) {
            $pageData = $data.pages[$gid][$loc]
            $routePath = [string]$g[$loc]
            $relOut = if ($routePath -eq '/') { 'index.html' } else { ($routePath.Trim('/') + '/index.html') }
            $canonical = "$origin$routePath"

            if ($gid -eq 'landing') {
                $localizedPlatforms = ($livePlatforms | ForEach-Object {
                    if ($_ -eq 'web') { $pageData.webPlatformName } else { $platformNames[$_] }
                }) -join ', '
                $pageData.description = $pageData.description.Replace('{platforms}', $localizedPlatforms)
                $pageData.kicker = $pageData.kicker.Replace('{platforms}', $localizedPlatforms)
                $ldObj = [ordered]@{
                    '@context' = 'https://schema.org'
                    '@type' = 'SoftwareApplication'
                    '@id' = "$origin/#app"
                    name = [string]$data.publicName
                    description = [string]$pageData.description
                    operatingSystem = $operatingSystems
                    applicationCategory = 'GameApplication'
                    url = $canonical
                    inLanguage = $loc
                    installUrl = "$origin/play/"
                    isAccessibleForFree = $true
                    license = "$($data.repositoryUrl)/blob/main/LICENSE"
                    softwareHelp = [ordered]@{
                        '@type' = 'CreativeWork'
                        url = "$origin$(Get-GroupPath $groups 'guide' $loc)"
                    }
                    releaseNotes = "$origin$(Get-GroupPath $groups 'whats-new' $loc)"
                    offers = [ordered]@{
                        '@type' = 'Offer'
                        price = '0'
                        priceCurrency = 'USD'
                    }
                    author = [ordered]@{
                        '@type' = 'Person'
                        name = 'Serhii Zhyhunenko'
                        url = [string]$data.hubUrl
                        sameAs = @([string]$data.githubProfileUrl)
                    }
                }
                if ($loc -ne 'en' -and $contentStrings.strings.game_title[$loc]) {
                    $ldObj['alternateName'] = "KnC: $([string]$contentStrings.strings.game_title[$loc])"
                }
                if ($releaseRows.Count -gt 0) {
                    $ldObj['downloadUrl'] = [string]$data.releasesLatestUrl
                }
            } else {
                $ldObj = [ordered]@{
                    '@context' = 'https://schema.org'
                    '@graph' = @(
                        [ordered]@{
                            '@type' = 'WebPage'
                            '@id' = "$canonical#webpage"
                            name = [string]$pageData.title
                            description = [string]$pageData.description
                            url = $canonical
                            inLanguage = $loc
                            isPartOf = [ordered]@{
                                '@type' = 'SoftwareApplication'
                                '@id' = "$origin/#app"
                                name = [string]$data.publicName
                                url = "$origin/"
                            }
                            breadcrumb = [ordered]@{ '@id' = "$canonical#breadcrumb" }
                        },
                        [ordered]@{
                            '@type' = 'BreadcrumbList'
                            '@id' = "$canonical#breadcrumb"
                            itemListElement = @(
                                [ordered]@{ '@type' = 'ListItem'; position = 1; name = [string]$data.chrome[$loc].breadcrumbHome; item = "$origin$(Get-GroupPath $groups 'landing' $loc)" },
                                [ordered]@{ '@type' = 'ListItem'; position = 2; name = [string]$pageData.h1; item = $canonical }
                            )
                        }
                    )
                }
            }
            $jsonLd = ($ldObj | ConvertTo-Json -Depth 8 -Compress)

            $head = Build-Head $gid $loc $pageData $jsonLd
            $header = Build-Header $gid $loc
            $body = switch ($gid) {
                'landing' { Build-LandingBody $loc $pageData }
                'guide' { Build-GuideBody $loc $pageData }
                'history' { Build-HistoryBody $loc $pageData }
                'whats-new' { Build-WhatsNewBody $loc $pageData }
                'privacy' { Build-PrivacyBody $loc $pageData }
                'support' { Build-SupportBody $loc $pageData }
                'install-trust' { Build-InstallTrustBody $loc $pageData }
            }
            $footer = Build-Footer $gid $loc ($gid -eq 'landing')

            $html = "$head`n<body>`n<div class=`"bg-blobs`"><div class=`"blob blob-1`"></div><div class=`"blob blob-2`"></div><div class=`"blob blob-3`"></div></div>`n$header`n$body`n$footer`n"
            Write-LfFile $OutDir $relOut $html
            $renderedFiles.Add($relOut)

            $sitemapRows.Add(@"
  <url>
    <loc>$canonical</loc>
    <lastmod>$lastmod</lastmod>
    <xhtml:link rel="alternate" hreflang="en" href="$enUrl"/>
    <xhtml:link rel="alternate" hreflang="ru" href="$ruUrl"/>
    <xhtml:link rel="alternate" hreflang="uk" href="$ukUrl"/>
    <xhtml:link rel="alternate" hreflang="x-default" href="$enUrl"/>
  </url>
"@)
        }
    }

    # /ua/ forwarder stub (noindex, canonical -> /uk/, excluded from sitemap)
    $uaStub = @"
<!DOCTYPE html>
<html lang="uk" data-theme="dark">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta name="robots" content="noindex">
  <title>Redirecting - KnC</title>
  <link rel="canonical" href="$origin/uk/">
  <meta http-equiv="refresh" content="0; url=/uk/">
  <script>
  try{localStorage.setItem('sza-lang','ua');}catch(e){}
  location.replace('/uk/');
  </script>
</head>
<body>
  <p>Redirecting to <a href="/uk/">https://knc.sza.od.ua/uk/</a>..</p>
</body>
</html>
"@
    Write-LfFile $OutDir 'ua/index.html' $uaStub
    $renderedFiles.Add('ua/index.html')

    # /404.html (noindex, product chrome + search-less navigation to Landing, Guide, Support)
    $notFoundPrePaint = Build-PrePaintScript $false
    $notFound = @"
<!DOCTYPE html>
<html lang="en" data-theme="dark">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta name="robots" content="noindex">
  <meta name="theme-color" content="#0a0f0a">
  <title>Page not found - KnC</title>
  <link rel="icon" type="image/svg+xml" href="/assets/favicon.svg">
  <link rel="preconnect" href="https://fonts.googleapis.com">
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
  <link href="https://fonts.googleapis.com/css2?family=Manrope:wght@400;500;600;700;800&family=Golos+Text:wght@400;500;600;700&display=swap" rel="stylesheet">
  $notFoundPrePaint
  <link rel="stylesheet" href="/assets/sza-kit.css">
  <link rel="stylesheet" href="/assets/site.css">
</head>
<body>
<div class="bg-blobs"><div class="blob blob-1"></div><div class="blob blob-2"></div><div class="blob blob-3"></div></div>
<header class="site-header">
  <a class="brand" href="/">KnC<span class="dot">.</span></a>
  <nav class="header-nav" aria-label="Site navigation">
    <a class="header-link" href="/guide/">Guide</a>
    <a class="header-link" href="/ru/">RU</a>
    <a class="header-link" href="/uk/">UA</a>
  </nav>
  <button type="button" class="theme-btn" id="themeBtn" data-label-light="Switch to light theme" data-label-dark="Switch to dark theme" aria-label="Switch to light theme" title="Switch to light theme"><span class="gi gi-theme" aria-hidden="true"></span></button>
</header>
<main id="main" class="container">
  <section class="hero">
    <p class="kicker">404</p>
    <h1>Page not found</h1>
    <p class="lead">The requested address does not exist on knc.sza.od.ua. Choose a landing page, guide, or support route below.</p>
    <div class="btn-row">
      <a class="btn btn-primary" href="/?lang=en"><span>English home</span></a>
      <a class="btn" href="/ru/"><span>Русская главная</span></a>
      <a class="btn" href="/uk/"><span>Українська головна</span></a>
      <a class="btn btn-ghost" href="/guide/"><span>How to play</span></a>
      <a class="btn btn-ghost" href="/support/"><span>Support</span></a>
    </div>
  </section>
</main>
<footer class="site-footer">
  <div class="container">
    <div class="footer-bottom">
      <span>&copy; 2026 <a href="$($data.hubUrl)">Serhii Zhyhunenko</a></span>
      <span><a href="$($data.hubUrl)">sza.od.ua</a> - <a href="$($data.issueTrackerUrl)">Report a bug</a> - <a href="$($data.githubProfileUrl)">GitHub</a> - <a href="mailto:$($data.contactEmail)?subject=KnC%20support">$($data.contactEmail)</a></span>
    </div>
  </div>
</footer>
<script src="/assets/site.js"></script>
</body>
</html>
"@
    Write-LfFile $OutDir '404.html' $notFound
    $renderedFiles.Add('404.html')

    # CNAME, .nojekyll, robots.txt, sitemap.xml, routes.json
    Write-LfFile $OutDir 'CNAME' "knc.sza.od.ua`n"
    $renderedFiles.Add('CNAME')

    Write-LfFile $OutDir '.nojekyll' ''
    $renderedFiles.Add('.nojekyll')

    $robots = @"
User-agent: *
Allow: /

Sitemap: $origin/sitemap.xml
"@
    Write-LfFile $OutDir 'robots.txt' "$robots`n"
    $renderedFiles.Add('robots.txt')

    $sitemap = @"
<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
        xmlns:xhtml="http://www.w3.org/1999/xhtml">
$($sitemapRows -join "`n")
</urlset>
"@
    Write-LfFile $OutDir 'sitemap.xml' "$sitemap`n"
    $renderedFiles.Add('sitemap.xml')

    $routeMap = [ordered]@{}
    foreach ($g in $groups) {
        $routeMap[[string]$g.id] = [ordered]@{
            en = [string]$g['en']
            ru = [string]$g['ru']
            uk = [string]$g['uk']
        }
    }
    $routesObj = [ordered]@{
        schema = '1'
        origin = $origin
        tier = 'page'
        locales = @('en', 'ru', 'uk')
        webAppPath = '/play/'
        groups = $routeMap
        installTrust = $routeMap['install-trust']
        privacy = $routeMap['privacy']
        support = $routeMap['support']
        notFound = '/404.html'
        uaForwarder = '/ua/'
        sitemap = '/sitemap.xml'
        robots = '/robots.txt'
        heldAddresses = @(
            "$origin/",
            "$origin/ru/",
            "$origin/uk/",
            "$origin/play/",
            "$origin/privacy/",
            "$origin/ru/privacy/",
            "$origin/uk/privacy/",
            "$origin/support/",
            "$origin/ru/support/",
            "$origin/uk/support/",
            "$origin/install-trust/",
            "$origin/ru/install-trust/",
            "$origin/uk/install-trust/"
        )
    }
    Write-LfFile $OutDir 'routes.json' (($routesObj | ConvertTo-Json -Depth 6) + "`n")
    $renderedFiles.Add('routes.json')

    return $renderedFiles
}

if ($Check) {
    $kitPath = Join-Path $siteDir 'assets\sza-kit.css'
    if (-not (Test-Path -LiteralPath $kitPath -PathType Leaf)) {
        Write-Output 'FAIL: Missing site/assets/sza-kit.css'
        exit 1
    }
    $actualKitSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $kitPath).Hash.ToLowerInvariant()
    if ($actualKitSha -cne $expectedKitSha) {
        Write-Output "FAIL: site/assets/sza-kit.css SHA-256 mismatch (expected $expectedKitSha, got $actualKitSha)"
        exit 1
    }
    & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'build-social-cards.ps1') -Check
    if ($LASTEXITCODE -ne 0) { exit 1 }

    $tmpDir = Join-Path $repoRoot ("temp\KNCGAM-0014\render-check-" + [guid]::NewGuid().ToString('N'))
    try {
        $expectedList = Render-AllTo $tmpDir
        $drifts = [System.Collections.Generic.List[string]]::new()
        foreach ($rel in $expectedList) {
            $expPath = Join-Path $tmpDir ($rel -replace '/', '\')
            $actPath = Join-Path $siteDir ($rel -replace '/', '\')
            if (-not (Test-Path -LiteralPath $actPath -PathType Leaf)) {
                $drifts.Add("Missing rendered file: site/$rel")
                continue
            }
            $expBytes = [IO.File]::ReadAllBytes($expPath)
            $actBytes = [IO.File]::ReadAllBytes($actPath)
            if ($expBytes.Length -ne $actBytes.Length -or
                -not [System.Linq.Enumerable]::SequenceEqual($expBytes, $actBytes)) {
                $drifts.Add("Byte drift in site/$rel")
            }
        }
        if ($drifts.Count -gt 0) {
            $drifts | ForEach-Object { Write-Output "FAIL: $_" }
            exit 1
        }
        Write-Output "render-site: PASS ($($expectedList.Count) generated files match sources byte-for-byte, kit sha256 verified)"
        exit 0
    } finally {
        if (Test-Path -LiteralPath $tmpDir) {
            Remove-Item -LiteralPath $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
} else {
    $written = Render-AllTo $siteDir
    Write-Output "Rendered $($written.Count) files into site/"
    exit 0
}
