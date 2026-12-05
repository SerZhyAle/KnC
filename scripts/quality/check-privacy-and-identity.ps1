#requires -Version 7.0
<#
.SYNOPSIS
    Release pre-flight consistency check for KnC identities, permissions, privacy disclosures, store forms and notices.

.DESCRIPTION
    Verifies AC-1 through AC-4 across publishing/identities.json, publishing/privacy/posture-inventory.json,
    Android/Wear/MSIX/Web manifests, Gradle dependency declarations, docs/privacy.html, security inventories,
    Google Play and Microsoft Store form sources, SupportConfig.kt, and THIRD-PARTY-NOTICES.txt.

    Exit codes:
      0  All identity, permission, privacy, form and notice checks passed.
      1  One or more consistency mismatches or policy violations were found.
      2  A required input file was missing or could not be parsed.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $RepoRoot = ''
)

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'check-privacy-and-identity: COULD NOT VERIFY (unexpected harness error)'
    exit 2
}

Write-Output 'subject = KnC identity, permissions, privacy posture, store forms and notices'

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
} else {
    $RepoRoot = [IO.Path]::GetFullPath($RepoRoot)
}

function Read-TextRequired([string] $RelPath) {
    $full = Join-Path $RepoRoot ($RelPath -replace '/', '\')
    if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
        throw "Required file missing: $RelPath"
    }
    return [IO.File]::ReadAllText($full, [Text.Encoding]::UTF8)
}

function Read-JsonRequired([string] $RelPath) {
    $text = Read-TextRequired $RelPath
    try {
        return $text | ConvertFrom-Json -ErrorAction Stop
    } catch {
        throw "Invalid JSON in ${RelPath}: $($_.Exception.Message)"
    }
}

$failures = [System.Collections.Generic.List[string]]::new()
function Assert-Check([bool] $Condition, [string] $Message) {
    if (-not $Condition) { $failures.Add($Message) }
}

$identities = Read-JsonRequired 'publishing/identities.json'
$posture = Read-JsonRequired 'publishing/privacy/posture-inventory.json'
$playDataSafety = Read-JsonRequired 'publishing/play/data-safety.json'
$playIarc = Read-JsonRequired 'publishing/play/iarc-answers.json'
$msixDecl = Read-JsonRequired 'publishing/msix/store-declarations.json'
$msixIarc = Read-JsonRequired 'publishing/msix/iarc-answers.json'

# 1. AC-1 Identity consistency across build configs, manifests and templates
$androidGradle = Read-TextRequired 'android/build.gradle.kts'
$wearGradle = Read-TextRequired 'wear/build.gradle.kts'
$webManifest = Read-JsonRequired 'web/src/jsMain/resources/manifest.webmanifest'
$msixIdentityScript = Read-TextRequired 'publishing/msix/MsixIdentity.ps1'
$wingetTemplate = Read-TextRequired 'publishing/winget/SZA.KnC.template.yaml'

Assert-Check ($identities.publicName -ceq 'KnC: Kryvavitsa and the Monster') 'identities.json publicName must match approved title'
Assert-Check ($identities.repository -ceq 'SerZhyAle/knc') 'identities.json repository must be SerZhyAle/knc'
Assert-Check ($identities.play.applicationId -ceq 'com.sza.knc') 'identities.json play.applicationId must be com.sza.knc'
Assert-Check ($identities.windows.wingetPackageIdentifier -ceq 'SZA.KnC') 'identities.json wingetPackageIdentifier must be SZA.KnC'
Assert-Check ($identities.web.origin -ceq 'https://knc.sza.od.ua') 'identities.json web.origin must be https://knc.sza.od.ua'
Assert-Check ($identities.web.manifestId -ceq '/play/') 'identities.json web.manifestId must be /play/'

Assert-Check ($androidGradle -match 'applicationId\s*=\s*"com\.sza\.knc"') 'android/build.gradle.kts must set applicationId = "com.sza.knc"'
Assert-Check ($androidGradle -match 'applicationIdSuffix\s*=\s*"\.android\.dev"') 'android/build.gradle.kts debug build must retain .android.dev suffix'
Assert-Check ($androidGradle -match 'KNC_SIGNING_PROPERTIES' -and $androidGradle -match 'knc\.signingProperties') 'android/build.gradle.kts must load release signing externally'

Assert-Check ($wearGradle -match 'applicationId\s*=\s*"com\.sza\.knc"') 'wear/build.gradle.kts must set applicationId = "com.sza.knc"'
Assert-Check ($wearGradle -match 'applicationIdSuffix\s*=\s*"\.wear\.dev"') 'wear/build.gradle.kts debug build must retain .wear.dev suffix'
Assert-Check ($wearGradle -match 'KNC_SIGNING_PROPERTIES' -and $wearGradle -match 'knc\.signingProperties') 'wear/build.gradle.kts must load release signing externally'

Assert-Check ($webManifest.id -ceq [string]$identities.web.manifestId) "web manifest.webmanifest id expected '$($identities.web.manifestId)', got '$($webManifest.id)'"
Assert-Check ($webManifest.name -ceq [string]$identities.publicName) "web manifest.webmanifest name expected '$($identities.publicName)', got '$($webManifest.name)'"

Assert-Check ($msixIdentityScript -match 'Test-Path -LiteralPath \$Path' -and $msixIdentityScript -match 'ClientSecret') 'publishing/msix/MsixIdentity.ps1 must fail closed and forbid account secrets'
Assert-Check ($wingetTemplate -match '(?m)^PackageIdentifier:\s*SZA\.KnC\r?$') 'winget template missing PackageIdentifier: SZA.KnC'
Assert-Check ($wingetTemplate -match '(?m)^PackageName:\s*KnC: Kryvavitsa and the Monster\r?$') 'winget template missing approved PackageName'
Assert-Check ($wingetTemplate -match [regex]::Escape([string]$identities.web.privacyUrl)) 'winget template missing PrivacyUrl'
Assert-Check ($wingetTemplate -match [regex]::Escape([string]$identities.issueTrackerUrl)) 'winget template missing PublisherSupportUrl'

# Verify no private signing files sit anywhere inside the repository outside .secrets/
$secretGlobs = @('*.jks', '*.keystore', '*.p12', '*.pfx', '*.pem', 'keystore.properties', '*signing*.properties')
$allFiles = Get-ChildItem -LiteralPath $RepoRoot -Recurse -File -Force -ErrorAction SilentlyContinue
foreach ($file in $allFiles) {
    $rel = [IO.Path]::GetRelativePath($RepoRoot, $file.FullName) -replace '\\', '/'
    if ($rel -match '^(?:\.git|\.gradle|\.secrets|build|temp)/' -or $rel -match '/build/') { continue }
    foreach ($glob in $secretGlobs) {
        if ($file.Name -like $glob) {
            $failures.Add("Signing material or keystore properties found in repository tree: $rel")
        }
    }
}

# 2. AC-2 Bidirectional permissions and capabilities comparison against posture-inventory.json
$androidNs = 'http://schemas.android.com/apk/res/android'

function Get-ManifestUsesPermissions([string] $RelPath) {
    [xml]$xml = Read-TextRequired $RelPath
    $perms = @($xml.manifest.'uses-permission' | Where-Object { $_ } | ForEach-Object { $_.GetAttribute('name', $androidNs) } | Where-Object { $_ })
    $backupAttr = $xml.manifest.application.GetAttribute('allowBackup', $androidNs)
    return @{ Permissions = @($perms | Sort-Object -Unique); AllowBackup = ($backupAttr -eq 'true') }
}

$androidMan = Get-ManifestUsesPermissions 'android/src/main/AndroidManifest.xml'
$declaredAndroidPerms = @($posture.editions.android.usesPermissions | ForEach-Object { [string]$_.name } | Where-Object { $_ } | Sort-Object -Unique)
Assert-Check ($androidMan.AllowBackup -eq [bool]$posture.editions.android.allowBackup) 'android allowBackup disagrees with posture-inventory.json'
foreach ($p in $androidMan.Permissions) {
    Assert-Check ($p -in $declaredAndroidPerms) "AndroidManifest declares undeclared permission '$p'"
}
foreach ($p in $declaredAndroidPerms) {
    Assert-Check ($p -in $androidMan.Permissions) "posture-inventory.json lists android permission '$p' absent from AndroidManifest.xml"
}

$wearMan = Get-ManifestUsesPermissions 'wear/src/main/AndroidManifest.xml'
$declaredWearPerms = @($posture.editions.wear.usesPermissions | ForEach-Object { [string]$_.name } | Where-Object { $_ } | Sort-Object -Unique)
Assert-Check ($wearMan.AllowBackup -eq [bool]$posture.editions.wear.allowBackup) 'wear allowBackup disagrees with posture-inventory.json'
foreach ($p in $wearMan.Permissions) {
    Assert-Check ($p -in $declaredWearPerms) "Wear AndroidManifest declares undeclared permission '$p'"
}
foreach ($p in $declaredWearPerms) {
    Assert-Check ($p -in $wearMan.Permissions) "posture-inventory.json lists wear permission '$p' absent from wear AndroidManifest.xml"
}

[xml]$appxXml = Read-TextRequired 'publishing/msix/AppxManifest.xml'
$msixCaps = @($appxXml.SelectNodes("/*[local-name()='Package']/*[local-name()='Capabilities']/*") | ForEach-Object { $_.GetAttribute('Name') } | Where-Object { $_ } | Sort-Object -Unique)
$declaredMsixCaps = @($posture.editions.desktop.capabilities | ForEach-Object { [string]$_.name } | Where-Object { $_ } | Sort-Object -Unique)
foreach ($c in $msixCaps) {
    Assert-Check ($c -in $declaredMsixCaps) "AppxManifest.xml declares undeclared capability '$c'"
}
foreach ($c in $declaredMsixCaps) {
    Assert-Check ($c -in $msixCaps) "posture-inventory.json lists desktop capability '$c' absent from AppxManifest.xml"
}

foreach ($edName in @('android', 'wear', 'desktop', 'web')) {
    $ed = $posture.editions.$edName
    foreach ($item in @($ed.usesPermissions) + @($ed.capabilities) + @($ed.localCapabilities)) {
        if ($null -eq $item) { continue }
        Assert-Check (-not [string]::IsNullOrWhiteSpace([string]$item.consumer)) "posture-inventory.json $edName/$($item.name) missing consumer"
        Assert-Check (([string]$item.justification).Trim().Length -ge 10) "posture-inventory.json $edName/$($item.name) missing user-facing justification"
    }
}

# 3. AC-2 No-telemetry dependency & script proof
if ($posture.noTelemetry) {
    $depFiles = @('gradle/libs.versions.toml', 'core/build.gradle.kts', 'content/build.gradle.kts', 'android/build.gradle.kts', 'wear/build.gradle.kts', 'desktop/build.gradle.kts', 'web/build.gradle.kts')
    foreach ($df in $depFiles) {
        $dfPath = Join-Path $RepoRoot ($df -replace '/', '\')
        if (-not (Test-Path -LiteralPath $dfPath -PathType Leaf)) { continue }
        $dfText = [IO.File]::ReadAllText($dfPath, [Text.Encoding]::UTF8)
        foreach ($tok in @($posture.forbiddenDependencyTokens)) {
            Assert-Check ($dfText.IndexOf([string]$tok, [StringComparison]::OrdinalIgnoreCase) -lt 0) "Telemetry/network dependency token '$tok' found in $df while noTelemetry=true"
        }
    }
    foreach ($htmlRel in @('docs/privacy.html', 'web/src/jsMain/resources/index.html')) {
        $htmlText = Read-TextRequired $htmlRel
        Assert-Check ($htmlText -notmatch '<script[^>]+src=["'']https?://') "$htmlRel must not load external scripts while noTelemetry=true"
        Assert-Check ($htmlText -notmatch 'http://') "$htmlRel must not contain insecure http:// URLs"
    }
}

# 4. AC-2 & AC-3 Cross-surface consistency (privacy page, inventories, Play, MSIX, SupportConfig)
$supportEmail = [string]$identities.supportEmail
$privacyUrl = [string]$identities.web.privacyUrl
$issueUrl = [string]$identities.issueTrackerUrl

$privacyHtml = Read-TextRequired 'docs/privacy.html'
Assert-Check ($privacyHtml.Contains($supportEmail)) 'docs/privacy.html missing approved supportEmail'
Assert-Check ($privacyHtml.Contains($issueUrl)) 'docs/privacy.html missing approved issueTrackerUrl'
Assert-Check ($privacyHtml.Contains([string]$identities.supportPolicy.retentionDays)) 'docs/privacy.html missing retentionDays'
Assert-Check ($privacyHtml -match 'no personal data' -and $privacyHtml -match 'runFullTrust') 'docs/privacy.html missing no-collection or runFullTrust explanation'

$permDoc = Read-TextRequired 'docs/security/permission-inventory.md'
$netDoc = Read-TextRequired 'docs/security/network-inventory.md'
Assert-Check ($permDoc.Contains('posture-inventory.json')) 'docs/security/permission-inventory.md must reference posture-inventory.json'
Assert-Check ($netDoc.Contains('posture-inventory.json')) 'docs/security/network-inventory.md must reference posture-inventory.json'

Assert-Check ($playDataSafety.applicationId -ceq [string]$identities.play.applicationId) 'play/data-safety.json applicationId mismatch'
Assert-Check ($playDataSafety.privacyPolicyUrl -ceq $privacyUrl) 'play/data-safety.json privacyPolicyUrl mismatch'
Assert-Check ([bool]$playDataSafety.collectsData -eq [bool]$posture.dataCollected) 'play/data-safety.json collectsData disagrees with posture-inventory.json'
Assert-Check ([bool]$playDataSafety.sharesData -eq [bool]$posture.dataShared) 'play/data-safety.json sharesData disagrees with posture-inventory.json'
Assert-Check ([bool]$playDataSafety.allowsAccountCreation -eq [bool]$posture.accounts) 'play/data-safety.json allowsAccountCreation disagrees with posture-inventory.json'
Assert-Check ([bool]$playDataSafety.usesAdvertisingId -eq [bool]$posture.ads) 'play/data-safety.json usesAdvertisingId disagrees with posture-inventory.json'
Assert-Check ([bool]$playDataSafety.allowBackup -eq [bool]$posture.editions.android.allowBackup) 'play/data-safety.json allowBackup disagrees with posture-inventory.json'

Assert-Check ($null -eq $playIarc.copiedRatingId -and [bool]$playIarc.freshQuestionnaireRequired) 'play/iarc-answers.json must require a fresh IARC questionnaire (copiedRatingId=null)'
Assert-Check ($null -eq $msixIarc.copiedRatingId -and [bool]$msixIarc.freshQuestionnaireRequired) 'msix/iarc-answers.json must require a fresh IARC questionnaire (copiedRatingId=null)'

foreach ($langCode in @('en-US', 'ru-RU', 'uk')) {
    $playListing = Read-JsonRequired "publishing/play/listing/$langCode/listing.json"
    Assert-Check ($playListing.privacyPolicyUrl -ceq $privacyUrl) "Play listing $langCode privacyPolicyUrl mismatch"
    Assert-Check ($playListing.supportEmail -ceq $supportEmail) "Play listing $langCode supportEmail mismatch"
    Assert-Check ($playListing.issueTrackerUrl -ceq $issueUrl) "Play listing $langCode issueTrackerUrl mismatch"
}

Assert-Check ($msixDecl.supportEmail -ceq $supportEmail) 'msix/store-declarations.json supportEmail mismatch'
Assert-Check ($msixDecl.privacyPolicyUrl -ceq $privacyUrl) 'msix/store-declarations.json privacyPolicyUrl mismatch'
Assert-Check ($msixDecl.supportUrl -ceq $issueUrl) 'msix/store-declarations.json supportUrl mismatch'
Assert-Check ([bool]$msixDecl.dataCollected -eq [bool]$posture.dataCollected) 'msix/store-declarations.json dataCollected mismatch'
Assert-Check ([bool]$msixDecl.dataShared -eq [bool]$posture.dataShared) 'msix/store-declarations.json dataShared mismatch'
Assert-Check (([string]$msixDecl.runFullTrustJustification).Length -le 1000 -and ([string]$msixDecl.runFullTrustJustification).Length -gt 20) 'msix/store-declarations.json runFullTrustJustification length invalid'

$playDataDoc = Read-TextRequired 'docs/play/PLAY_DATA_SAFETY.md'
$playListDoc = Read-TextRequired 'docs/play/PLAY_LISTING.md'
$supportKt = Read-TextRequired 'core/src/commonMain/kotlin/com/sza/knc/core/diagnostics/SupportConfig.kt'
Assert-Check ($playDataDoc.Contains($privacyUrl)) 'docs/play/PLAY_DATA_SAFETY.md missing privacyPolicyUrl'
Assert-Check ($playListDoc.Contains($supportEmail) -and $playListDoc.Contains($privacyUrl) -and $playListDoc.Contains($issueUrl)) 'docs/play/PLAY_LISTING.md missing support/privacy/issue links'
Assert-Check ($supportKt.Contains($supportEmail) -and $supportKt.Contains($privacyUrl) -and $supportKt.Contains($issueUrl)) 'SupportConfig.kt missing approved support/privacy/issue constants'

# 5. AC-4 THIRD-PARTY-NOTICES.txt structural check
$noticesText = Read-TextRequired 'THIRD-PARTY-NOTICES.txt'
$sections = [regex]::Split($noticesText, '(?m)^(?=\d+\.\s+)') | Where-Object { $_ -match '^\d+\.\s+' }
Assert-Check ($sections.Count -ge 1) 'THIRD-PARTY-NOTICES.txt must contain at least one numbered component section'
foreach ($sec in $sections) {
    $heading = ($sec -split "`r?`n")[0]
    Assert-Check ($sec -match '(?m)^Component:') "THIRD-PARTY-NOTICES.txt section '$heading' missing Component:"
    Assert-Check ($sec -match '(?m)^Licence:') "THIRD-PARTY-NOTICES.txt section '$heading' missing Licence:"
    Assert-Check ($sec -match '(?m)^Upstream:') "THIRD-PARTY-NOTICES.txt section '$heading' missing Upstream:"
    Assert-Check ($sec -match 'https?://' -or $sec -match '(?m)^Local text:') "THIRD-PARTY-NOTICES.txt section '$heading' missing licence URL or Local text:"
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "check-privacy-and-identity: FAIL ($($failures.Count) findings)"
    exit 1
}

Write-Output "check-privacy-and-identity: PASS (identities, 3 manifests, noTelemetry, Play/MSIX forms, SupportConfig, $($sections.Count) notices)"
exit 0
