#requires -Version 7.0
<#
.SYNOPSIS
    Fast tests for check-privacy-and-identity.ps1 (positive + negative mismatch cases)
    and Build-StoreListingCsv.ps1 (round-trip and WINDOWS-STORE cap failures).

.DESCRIPTION
    Exit codes:
      0  All positive and negative assertions passed.
      1  One or more assertions failed.
      2  Harness could not inspect inputs.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-privacy-and-identity: COULD NOT VERIFY (test harness error)'
    exit 2
}

Write-Output 'subject = KnC privacy/identity consistency gate and Windows Store CSV builder'

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$checkScript = Join-Path $repoRoot 'scripts\quality\check-privacy-and-identity.ps1'
$csvScript = Join-Path $repoRoot 'publishing\msix\listing\Build-StoreListingCsv.ps1'
$fixtureCsv = Join-Path $repoRoot 'publishing\msix\listing\fixture-empty-export.csv'
$listingDir = Join-Path $repoRoot 'publishing\msix\listing'

$failures = [System.Collections.Generic.List[string]]::new()
function Assert-True([bool] $Condition, [string] $Message) {
    if (-not $Condition) { $failures.Add($Message) }
}
function Invoke-Script([string] $Script, [hashtable] $ArgsMap) {
    $global:LASTEXITCODE = $null
    $lines = @(& $Script @ArgsMap *>&1 | ForEach-Object { [string]$_ })
    return @{ Code = [int]$LASTEXITCODE; Lines = $lines }
}

$scratch = Join-Path $repoRoot 'temp\KNCGAM-0013\privacy-tests'
if (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force }
[void][IO.Directory]::CreateDirectory($scratch)

try {
    # 1. Live repo positive run
    $liveRes = Invoke-Script $checkScript @{ RepoRoot = $repoRoot }
    Assert-True ($liveRes.Code -eq 0) "Live repo check-privacy-and-identity must exit 0 (got $($liveRes.Code): $($liveRes.Lines -join ' | '))"

    # Build minimal temp repo copy for 5 negative mismatch cases (kept small so total runtime stays <= 5 s)
    $relPathsToCopy = @(
        'publishing/identities.json',
        'publishing/privacy/posture-inventory.json',
        'publishing/play/data-safety.json',
        'publishing/play/iarc-answers.json',
        'publishing/play/listing/en-US/listing.json',
        'publishing/play/listing/ru-RU/listing.json',
        'publishing/play/listing/uk/listing.json',
        'publishing/msix/AppxManifest.xml',
        'publishing/msix/MsixIdentity.ps1',
        'publishing/msix/store-declarations.json',
        'publishing/msix/iarc-answers.json',
        'publishing/winget/SZA.KnC.template.yaml',
        'android/build.gradle.kts',
        'android/src/main/AndroidManifest.xml',
        'wear/build.gradle.kts',
        'wear/src/main/AndroidManifest.xml',
        'web/src/jsMain/resources/manifest.webmanifest',
        'web/src/jsMain/resources/index.html',
        'gradle/libs.versions.toml',
        'docs/privacy.html',
        'docs/security/permission-inventory.md',
        'docs/security/network-inventory.md',
        'docs/play/PLAY_DATA_SAFETY.md',
        'docs/play/PLAY_LISTING.md',
        'core/src/commonMain/kotlin/com/sza/knc/core/diagnostics/SupportConfig.kt',
        'THIRD-PARTY-NOTICES.txt'
    )

    function New-TempRepoCopy([string] $Name) {
        $dir = Join-Path $scratch $Name
        foreach ($rel in $relPathsToCopy) {
            $src = Join-Path $repoRoot ($rel -replace '/', '\')
            $dst = Join-Path $dir ($rel -replace '/', '\')
            $parent = Split-Path -Parent $dst
            if (-not (Test-Path -LiteralPath $parent)) { [void][IO.Directory]::CreateDirectory($parent) }
            Copy-Item -LiteralPath $src -Destination $dst -Force
        }
        return $dir
    }

    # Neg 1: Undeclared INTERNET permission in AndroidManifest
    $r1 = New-TempRepoCopy 'neg-undeclared-perm'
    $man1 = Join-Path $r1 'android\src\main\AndroidManifest.xml'
    $t1 = [IO.File]::ReadAllText($man1).Replace('<uses-feature', '<uses-permission android:name="android.permission.INTERNET" />' + "`n    <uses-feature")
    [IO.File]::WriteAllText($man1, $t1, [Text.UTF8Encoding]::new($false))
    $res1 = Invoke-Script $checkScript @{ RepoRoot = $r1 }
    Assert-True ($res1.Code -eq 1) 'Undeclared Android permission must fail check-privacy-and-identity (exit 1)'

    # Neg 2: Telemetry dependency in libs.versions.toml
    $r2 = New-TempRepoCopy 'neg-telemetry-dep'
    $toml2 = Join-Path $r2 'gradle\libs.versions.toml'
    [IO.File]::AppendAllText($toml2, "`nfirebase-analytics = { module = `"com.google.firebase:firebase-analytics`", version = `"1.0`" }`n")
    $res2 = Invoke-Script $checkScript @{ RepoRoot = $r2 }
    Assert-True ($res2.Code -eq 1) 'Telemetry dependency must fail check-privacy-and-identity (exit 1)'

    # Neg 3: Play data-safety mismatch against posture-inventory
    $r3 = New-TempRepoCopy 'neg-datasafety-mismatch'
    $ds3 = Join-Path $r3 'publishing\play\data-safety.json'
    [IO.File]::WriteAllText($ds3, ([IO.File]::ReadAllText($ds3).Replace('"collectsData": false', '"collectsData": true')), [Text.UTF8Encoding]::new($false))
    $res3 = Invoke-Script $checkScript @{ RepoRoot = $r3 }
    Assert-True ($res3.Code -eq 1) 'Data safety mismatch must fail check-privacy-and-identity (exit 1)'

    # Neg 4: Web manifest id drift
    $r4 = New-TempRepoCopy 'neg-web-id-drift'
    $wm4 = Join-Path $r4 'web\src\jsMain\resources\manifest.webmanifest'
    [IO.File]::WriteAllText($wm4, ([IO.File]::ReadAllText($wm4).Replace('"/play/"', '"/wrong/"')), [Text.UTF8Encoding]::new($false))
    $res4 = Invoke-Script $checkScript @{ RepoRoot = $r4 }
    Assert-True ($res4.Code -eq 1) 'Web manifest id drift must fail check-privacy-and-identity (exit 1)'

    # Neg 5: Copied IARC rating id
    $r5 = New-TempRepoCopy 'neg-copied-iarc'
    $iarc5 = Join-Path $r5 'publishing\msix\iarc-answers.json'
    [IO.File]::WriteAllText($iarc5, ([IO.File]::ReadAllText($iarc5).Replace('"copiedRatingId": null', '"copiedRatingId": "copied-123"')), [Text.UTF8Encoding]::new($false))
    $res5 = Invoke-Script $checkScript @{ RepoRoot = $r5 }
    Assert-True ($res5.Code -eq 1) 'Copied IARC rating id must fail check-privacy-and-identity (exit 1)'

    # 2. WINDOWS-STORE CSV round-trip and cap tests
    $roundTripOut = Join-Path $scratch 'roundtrip.csv'
    $rtRes = Invoke-Script $csvScript @{ ExportPath = $fixtureCsv; OutputPath = $roundTripOut; FillNothing = $true }
    Assert-True ($rtRes.Code -eq 0 -and ($rtRes.Lines -contains 'Round trip is byte-identical')) 'Build-StoreListingCsv -FillNothing must confirm byte-identical round trip'

    $filledOut = Join-Path $scratch 'filled.csv'
    $fillRes = Invoke-Script $csvScript @{ ExportPath = $fixtureCsv; ListingDir = $listingDir; OutputPath = $filledOut }
    Assert-True ($fillRes.Code -eq 0 -and (Test-Path -LiteralPath $filledOut)) 'Build-StoreListingCsv normal fill must exit 0'
    $filledBytes = [IO.File]::ReadAllBytes($filledOut)
    Assert-True (-not ($filledBytes[0] -eq 0xEF -and $filledBytes[1] -eq 0xBB -and $filledBytes[2] -eq 0xBF)) 'Filled Store CSV must have no UTF-8 BOM'
    $filledStr = [Text.Encoding]::UTF8.GetString($filledBytes)
    Assert-True ($filledStr -notmatch "(?<!`r)`n" -and -not $filledStr.EndsWith("`r`n")) 'Filled Store CSV must use CRLF everywhere and have no trailing newline'

    # Cap failure 1: Feature > 200 chars writes nothing and exits 1
    $badDeckDir = Join-Path $scratch 'bad-deck'
    Copy-Item -LiteralPath $listingDir -Destination $badDeckDir -Recurse -Force
    $enPath = Join-Path $badDeckDir 'en-us.json'
    $enObj = Get-Content -LiteralPath $enPath -Raw -Encoding utf8 | ConvertFrom-Json
    $enObj.Features[0] = ('A' * 205)
    [IO.File]::WriteAllText($enPath, ($enObj | ConvertTo-Json -Depth 4), [Text.UTF8Encoding]::new($false))
    $failOut1 = Join-Path $scratch 'should-not-exist-1.csv'
    $capRes1 = Invoke-Script $csvScript @{ ExportPath = $fixtureCsv; ListingDir = $badDeckDir; OutputPath = $failOut1 }
    Assert-True ($capRes1.Code -eq 1 -and -not (Test-Path -LiteralPath $failOut1)) 'Feature > 200 chars must exit 1 and write nothing'

    # Cap failure 2: SearchTerms > 21 words writes nothing and exits 1
    $badSearchDir = Join-Path $scratch 'bad-search'
    Copy-Item -LiteralPath $listingDir -Destination $badSearchDir -Recurse -Force
    $enPath2 = Join-Path $badSearchDir 'en-us.json'
    $enObj2 = Get-Content -LiteralPath $enPath2 -Raw -Encoding utf8 | ConvertFrom-Json
    $enObj2.SearchTerms = @('one two three four', 'five six seven eight', 'nine ten eleven twelve', 'thirteen fourteen fifteen sixteen', 'seventeen eighteen nineteen twenty', 'twentyone twentytwo', 'twentythree')
    [IO.File]::WriteAllText($enPath2, ($enObj2 | ConvertTo-Json -Depth 4), [Text.UTF8Encoding]::new($false))
    $failOut2 = Join-Path $scratch 'should-not-exist-2.csv'
    $capRes2 = Invoke-Script $csvScript @{ ExportPath = $fixtureCsv; ListingDir = $badSearchDir; OutputPath = $failOut2 }
    Assert-True ($capRes2.Code -eq 1 -and -not (Test-Path -LiteralPath $failOut2)) 'SearchTerms > 21 words must exit 1 and write nothing'
} finally {
    if (Test-Path -LiteralPath $scratch) {
        Remove-Item -LiteralPath $scratch -Recurse -Force -ErrorAction SilentlyContinue
    }
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "test-privacy-and-identity: FAIL ($($failures.Count) assertions)"
    exit 1
}

Write-Output 'test-privacy-and-identity: PASS (live positive, 5 mismatch refusals, Store CSV round-trip and cap checks)'
exit 0
