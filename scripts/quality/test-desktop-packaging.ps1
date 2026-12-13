#requires -Version 7.0
<#
.SYNOPSIS
    Fast packaging checks for KnC Windows desktop portable zip and MSIX pipelines.

.DESCRIPTION
    Verifies MSIX identity validation, AppxManifest template rendering, packed
    MSIX and portable zip read-back assertions (positive and negative cases),
    build-msix fail-closed behavior, THIRD-PARTY-NOTICES coverage, Gradle DSL
    packaging invariants, and Windows identity assets.

    Exit codes:
      0  All packaging checks passed.
      1  One or more assertions failed.
      2  A required script or repository input could not be inspected.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
trap {
    Write-Output $_.Exception.Message
    Write-Output 'test-desktop-packaging: COULD NOT VERIFY (packaging test harness error)'
    exit 2
}

Write-Output 'subject = KnC Windows desktop portable zip and MSIX packaging pipelines'

$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$msixDir = Join-Path $repoRoot 'publishing\msix'
$assertMsixScript = Join-Path $msixDir 'Assert-MsixPackage.ps1'
$buildMsixScript = Join-Path $msixDir 'build-msix.ps1'
$assertZipScript = Join-Path $repoRoot 'scripts\builders\Assert-DesktopPortableZip.ps1'
$noticesPath = Join-Path $repoRoot 'THIRD-PARTY-NOTICES.txt'

. (Join-Path $msixDir 'MsixIdentity.ps1')
. (Join-Path $msixDir 'MsixManifest.ps1')

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$failures = [System.Collections.Generic.List[string]]::new()
function Assert-True([bool] $Condition, [string] $Message) {
    if (-not $Condition) { $failures.Add($Message) }
}
function Assert-Throws([scriptblock] $Action, [string] $Message) {
    $threw = $false
    try { & $Action | Out-Null } catch { $threw = $true }
    if (-not $threw) { $failures.Add($Message) }
}
function Invoke-ScriptExitCode([string] $ScriptPath, [hashtable] $Params) {
    $global:LASTEXITCODE = $null
    $null = & $ScriptPath @Params *>&1
    return [int]$LASTEXITCODE
}
function New-SyntheticArchive([string] $Path, [hashtable] $Entries) {
    if (Test-Path -LiteralPath $Path) { Remove-Item -LiteralPath $Path -Force }
    $zip = [System.IO.Compression.ZipFile]::Open($Path, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($key in $Entries.Keys) {
            $entry = $zip.CreateEntry($key)
            $writer = [System.IO.StreamWriter]::new($entry.Open(), [System.Text.UTF8Encoding]::new($false))
            try { $writer.Write([string]$Entries[$key]) } finally { $writer.Dispose() }
        }
    } finally {
        $zip.Dispose()
    }
}
function Write-Sha256Sidecar([string] $FilePath, [string] $OverrideHash = '') {
    $hash = if ($OverrideHash) {
        $OverrideHash
    } else {
        [Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData([System.IO.File]::ReadAllBytes($FilePath))).ToLowerInvariant()
    }
    $name = [System.IO.Path]::GetFileName($FilePath)
    [System.IO.File]::WriteAllText("$FilePath.sha256", "$hash  $name`n", [System.Text.Encoding]::ASCII)
}

$scratch = Join-Path $repoRoot 'temp\KNCGAM-0033\pkg-tests'
if (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force }
[void][System.IO.Directory]::CreateDirectory($scratch)

try {
    $storePublisher = 'CN=F98ACEDB-1E22-4C39-AF63-F9FCFE807DCD'
    $storeDisplay = 'SZA'
    $testIdName = 'SZA.KnC.Test'

    # 1. Read-MsixIdentity checks
    Assert-Throws { Read-MsixIdentity -Path (Join-Path $scratch 'absent.json') } 'Read-MsixIdentity must fail on missing file'

    $validIdentityFile = Join-Path $scratch 'identity.json'
    $validIdentityObj = [ordered]@{
        IdentityName = $testIdName
        Publisher = $storePublisher
        PublisherDisplayName = $storeDisplay
        StoreId = '9N0000000000'
        PackageFamilyName = "${testIdName}_test"
    }
    [System.IO.File]::WriteAllText($validIdentityFile, ($validIdentityObj | ConvertTo-Json), [System.Text.UTF8Encoding]::new($false))
    $readId = Read-MsixIdentity -Path $validIdentityFile
    Assert-True ($readId.IdentityName -ceq $testIdName) 'Read-MsixIdentity should return IdentityName'

    foreach ($reqKey in @('IdentityName', 'Publisher', 'PublisherDisplayName', 'StoreId', 'PackageFamilyName')) {
        $badObj = [ordered]@{}
        foreach ($k in $validIdentityObj.Keys) {
            if ($k -ne $reqKey) { $badObj[$k] = $validIdentityObj[$k] }
        }
        $badFile = Join-Path $scratch "missing-$reqKey.json"
        [System.IO.File]::WriteAllText($badFile, ($badObj | ConvertTo-Json), [System.Text.UTF8Encoding]::new($false))
        Assert-Throws { Read-MsixIdentity -Path $badFile } "Read-MsixIdentity must fail when '$reqKey' is missing"
    }
    foreach ($secretKey in @('SellerId', 'ClientSecret')) {
        $secObj = [ordered]@{}
        foreach ($k in $validIdentityObj.Keys) { $secObj[$k] = $validIdentityObj[$k] }
        $secObj[$secretKey] = 'secret-value'
        $secFile = Join-Path $scratch "secret-$secretKey.json"
        [System.IO.File]::WriteAllText($secFile, ($secObj | ConvertTo-Json), [System.Text.UTF8Encoding]::new($false))
        Assert-Throws { Read-MsixIdentity -Path $secFile } "Read-MsixIdentity must reject secret field '$secretKey'"
    }

    # 2. Get-MsixManifestText checks
    $templatePath = Join-Path $msixDir 'AppxManifest.xml'
    $renderedXml = Get-MsixManifestText -TemplatePath $templatePath -IdentityName $testIdName -Publisher $storePublisher -PublisherDisplayName $storeDisplay -Version '26.1203.1630.0'
    Assert-True ($renderedXml -notmatch '__[A-Z0-9_]+__') 'Rendered AppxManifest must have no unreplaced placeholders'
    [xml]$parsedManifest = $renderedXml
    $apps = @($parsedManifest.SelectNodes("/*[local-name()='Package']/*[local-name()='Applications']/*[local-name()='Application']"))
    $caps = @($parsedManifest.SelectNodes("/*[local-name()='Package']/*[local-name()='Capabilities']/*"))
    $resLangs = @($parsedManifest.SelectNodes("/*[local-name()='Package']/*[local-name()='Resources']/*[local-name()='Resource']") | ForEach-Object { $_.GetAttribute('Language') })
    Assert-True ($apps.Count -eq 1) "Rendered AppxManifest must have 1 Application (got $($apps.Count))"
    Assert-True (@($caps | Where-Object { $_.GetAttribute('Name') -eq 'runFullTrust' }).Count -eq 1) 'Rendered AppxManifest must declare runFullTrust'
    Assert-True (($resLangs -join ',') -ceq 'en,ru,uk') "Rendered AppxManifest languages expected en,ru,uk (got $($resLangs -join ','))"
    Assert-True (-not $renderedXml.Contains('Square310x310Logo')) 'Rendered AppxManifest must not declare Square310x310Logo without Wide310x150Logo'

    # 3. Assert-MsixPackage.ps1 (8 cases)
    $noticesText = [System.IO.File]::ReadAllText($noticesPath, [System.Text.Encoding]::UTF8)
    $jbrRelease = "IMPLEMENTOR=`"JetBrains s.r.o.`"`nJAVA_VERSION=`"21.0.11`"`n"
    $oracleRelease = "IMPLEMENTOR=`"Oracle Corporation`"`nJAVA_VERSION=`"21.0.12`"`n"
    $baseMsixEntries = @{
        'AppxManifest.xml' = $renderedXml
        'KnC.exe' = 'exe'
        'Assets/StoreLogo.png' = 'png'
        'Assets/Square44x44Logo.png' = 'png'
        'Assets/Square71x71Logo.png' = 'png'
        'Assets/Square150x150Logo.png' = 'png'
        'THIRD-PARTY-NOTICES.txt' = $noticesText
        'runtime/release' = $jbrRelease
    }

    $uploadOk = Join-Path $scratch 'KnC-26.1203.1630-windows-x64.msix'
    New-SyntheticArchive $uploadOk $baseMsixEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $uploadOk; ExpectedVersion = '26.1203.1630.0'; IdentityFile = $validIdentityFile }) -eq 0) 'Assert-MsixPackage upload valid case must exit 0'

    $signedUpload = Join-Path $scratch 'KnC-26.1203.1630-windows-x64-signed-bad.msix'
    $signedEntries = $baseMsixEntries.Clone(); $signedEntries['AppxSignature.p7x'] = 'sig'
    New-SyntheticArchive $signedUpload $signedEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $signedUpload; ExpectedVersion = '26.1203.1630.0'; IdentityFile = $validIdentityFile }) -eq 1) 'Assert-MsixPackage must reject signed upload candidate'

    $selfNameUpload = Join-Path $scratch 'KnC-26.1203.1630-windows-x64-selfsigned.msix'
    New-SyntheticArchive $selfNameUpload $baseMsixEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $selfNameUpload; ExpectedVersion = '26.1203.1630.0'; IdentityFile = $validIdentityFile }) -eq 1) 'Assert-MsixPackage must reject -selfsigned name on upload'

    $noNoticesMsix = Join-Path $scratch 'KnC-26.1203.1630-no-notices.msix'
    $noNoticesEntries = $baseMsixEntries.Clone(); $noNoticesEntries.Remove('THIRD-PARTY-NOTICES.txt')
    New-SyntheticArchive $noNoticesMsix $noNoticesEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $noNoticesMsix; ExpectedVersion = '26.1203.1630.0'; IdentityFile = $validIdentityFile }) -eq 1) 'Assert-MsixPackage must reject missing notices'

    $oracleMsix = Join-Path $scratch 'KnC-26.1203.1630-oracle.msix'
    $oracleEntries = $baseMsixEntries.Clone(); $oracleEntries['runtime/release'] = $oracleRelease
    New-SyntheticArchive $oracleMsix $oracleEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $oracleMsix; ExpectedVersion = '26.1203.1630.0'; IdentityFile = $validIdentityFile }) -eq 1) 'Assert-MsixPackage must reject Oracle runtime'

    $leadingZeroMsix = Join-Path $scratch 'KnC-26.0105.0905-leadingzero.msix'
    $leadingZeroEntries = $baseMsixEntries.Clone()
    $leadingZeroEntries['AppxManifest.xml'] = Get-MsixManifestText -TemplatePath $templatePath -IdentityName $testIdName -Publisher $storePublisher -PublisherDisplayName $storeDisplay -Version '26.0105.0905.0'
    New-SyntheticArchive $leadingZeroMsix $leadingZeroEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $leadingZeroMsix; ExpectedVersion = '26.105.905.0'; IdentityFile = $validIdentityFile }) -eq 1) 'Assert-MsixPackage must reject packed manifest version with leading zeros'

    $localPub = 'CN=SZA-LocalTest-DoNotUpload'
    $localDisplay = 'SZA (Local Test)'
    $localName = 'SZA.KnC.LocalTest'
    $selfSignedOk = Join-Path $scratch 'KnC-26.1203.1630-windows-x64-selfsigned.msix'
    $selfSignedEntries = $baseMsixEntries.Clone()
    $selfSignedEntries['AppxManifest.xml'] = Get-MsixManifestText -TemplatePath $templatePath -IdentityName $localName -Publisher $localPub -PublisherDisplayName $localDisplay -Version '26.1203.1630.0'
    $selfSignedEntries['AppxSignature.p7x'] = 'sig'
    New-SyntheticArchive $selfSignedOk $selfSignedEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $selfSignedOk; ExpectedVersion = '26.1203.1630.0'; TestIdentity = $true; SelfSigned = $true; IdentityName = $localName; Publisher = $localPub; PublisherDisplayName = $localDisplay }) -eq 0) 'Assert-MsixPackage valid -TestIdentity -SelfSigned must exit 0'

    $selfSignedStorePub = Join-Path $scratch 'KnC-26.1203.1630-badstorepub-selfsigned.msix'
    $selfSignedStoreEntries = $baseMsixEntries.Clone(); $selfSignedStoreEntries['AppxSignature.p7x'] = 'sig'
    New-SyntheticArchive $selfSignedStorePub $selfSignedStoreEntries
    Assert-True ((Invoke-ScriptExitCode $assertMsixScript @{ PackagePath = $selfSignedStorePub; ExpectedVersion = '26.1203.1630.0'; TestIdentity = $true; SelfSigned = $true; IdentityName = $testIdName; Publisher = $storePublisher; PublisherDisplayName = $storeDisplay }) -eq 1) 'Assert-MsixPackage must reject -SelfSigned with production Store publisher'

    # 4. Assert-DesktopPortableZip.ps1 (6 cases)
    $baseZipEntries = @{
        'KnC.exe' = 'exe'
        'app/KnC.cfg' = 'cfg'
        'app/desktop-26.1203.1630.jar' = 'jar'
        'app/core-jvm.jar' = 'jar'
        'app/desktop-jvm-1.13.0.jar' = 'jar'
        'app/core-common-2.2.0.jar' = 'jar'
        'app/androidx.compose.runtime-runtime-saveable-desktop-1.13.0.jar' = 'jar'
        'app/kotlin-stdlib-2.2.10.jar' = 'jar'
        'app/skiko-awt-runtime-windows-x64-0.156.1.jar' = 'jar'
        'THIRD-PARTY-NOTICES.txt' = $noticesText
        'runtime/release' = $jbrRelease
        'runtime/legal/java.base/LICENSE' = 'GPLv2+CE'
    }

    $zipOk = Join-Path $scratch 'KnC-26.1203.1630-windows-x64.zip'
    New-SyntheticArchive $zipOk $baseZipEntries
    Write-Sha256Sidecar $zipOk
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipOk; ExpectedVersion = '26.1203.1630' }) -eq 0) 'Assert-DesktopPortableZip valid zip must exit 0'

    $zipOracle = Join-Path $scratch 'oracle-dir\KnC-26.1203.1630-windows-x64.zip'
    [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $zipOracle))
    $zipOracleEntries = $baseZipEntries.Clone(); $zipOracleEntries['runtime/release'] = $oracleRelease
    New-SyntheticArchive $zipOracle $zipOracleEntries
    Write-Sha256Sidecar $zipOracle
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipOracle; ExpectedVersion = '26.1203.1630' }) -eq 1) 'Assert-DesktopPortableZip must reject Oracle runtime'

    $zipNoNotices = Join-Path $scratch 'nonotices-dir\KnC-26.1203.1630-windows-x64.zip'
    [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $zipNoNotices))
    $zipNoNoticesEntries = $baseZipEntries.Clone(); $zipNoNoticesEntries.Remove('THIRD-PARTY-NOTICES.txt')
    New-SyntheticArchive $zipNoNotices $zipNoNoticesEntries
    Write-Sha256Sidecar $zipNoNotices
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipNoNotices; ExpectedVersion = '26.1203.1630' }) -eq 1) 'Assert-DesktopPortableZip must reject missing notices'

    $zipUnnoticed = Join-Path $scratch 'unnoticed-dir\KnC-26.1203.1630-windows-x64.zip'
    [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $zipUnnoticed))
    $zipUnnoticedEntries = $baseZipEntries.Clone(); $zipUnnoticedEntries['app/com.example-unlisted-library-desktop-1.0.0.jar'] = 'jar'
    New-SyntheticArchive $zipUnnoticed $zipUnnoticedEntries
    Write-Sha256Sidecar $zipUnnoticed
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipUnnoticed; ExpectedVersion = '26.1203.1630' }) -eq 1) 'Assert-DesktopPortableZip must reject a library the notices do not name'

    $zipForeignSkiko = Join-Path $scratch 'foreign-dir\KnC-26.1203.1630-windows-x64.zip'
    [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $zipForeignSkiko))
    $zipForeignEntries = $baseZipEntries.Clone(); $zipForeignEntries['app/skiko-awt-runtime-macos-arm64-0.156.1.jar'] = 'jar'
    New-SyntheticArchive $zipForeignSkiko $zipForeignEntries
    Write-Sha256Sidecar $zipForeignSkiko
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipForeignSkiko; ExpectedVersion = '26.1203.1630' }) -eq 1) 'Assert-DesktopPortableZip must reject foreign-OS Skiko jars'

    $zipBadSha = Join-Path $scratch 'badsha-dir\KnC-26.1203.1630-windows-x64.zip'
    [void][System.IO.Directory]::CreateDirectory((Split-Path -Parent $zipBadSha))
    New-SyntheticArchive $zipBadSha $baseZipEntries
    Write-Sha256Sidecar $zipBadSha ('0' * 64)
    Assert-True ((Invoke-ScriptExitCode $assertZipScript @{ ZipPath = $zipBadSha; ExpectedVersion = '26.1203.1630' }) -eq 1) 'Assert-DesktopPortableZip must reject wrong .sha256 sidecar'

    # 5. build-msix.ps1 fail-closed without identity.json
    $failDistDir = Join-Path $scratch 'fail-dist'
    [void][System.IO.Directory]::CreateDirectory($failDistDir)
    $buildFailExit = Invoke-ScriptExitCode $buildMsixScript @{ IdentityFile = (Join-Path $scratch 'nonexistent-identity.json'); OutputDir = $failDistDir }
    Assert-True ($buildFailExit -ne 0) "build-msix.ps1 without identity.json must exit non-zero (got $buildFailExit)"
    Assert-True (@(Get-ChildItem -LiteralPath $failDistDir -Filter '*.msix').Count -eq 0) 'build-msix.ps1 fail-closed must write no .msix'

    # 6. THIRD-PARTY-NOTICES.txt structure check
    foreach ($requiredNoticeToken in @(
        'JetBrains Runtime 21', 'GPL', 'github.com/JetBrains/JetBrainsRuntime',
        'kotlin-stdlib', 'compose', 'androidx', 'skiko-awt-runtime-windows-x64',
        'Skia', 'BSD 3-Clause', 'jbr-api', 'kotlinx-coroutines', 'atomicfu', 'jspecify', 'annotations'
    )) {
        Assert-True ($noticesText.Contains($requiredNoticeToken, [System.StringComparison]::OrdinalIgnoreCase)) "THIRD-PARTY-NOTICES.txt missing '$requiredNoticeToken'"
    }

    # 7. Gradle stamp and desktop build DSL invariants
    $stampGradle = [System.IO.File]::ReadAllText((Join-Path $repoRoot 'gradle\build-version-stamp.gradle.kts'), [System.Text.Encoding]::UTF8)
    Assert-True ($stampGradle.Contains('distributable') -and $stampGradle.Contains('appimage')) 'build-version-stamp.gradle.kts must match distributable and appimage in kncPackagingRequested'

    $desktopGradle = [System.IO.File]::ReadAllText((Join-Path $repoRoot 'desktop\build.gradle.kts'), [System.Text.Encoding]::UTF8)
    Assert-True ($desktopGradle.Contains('skiko-awt-runtime-all')) 'desktop/build.gradle.kts must exclude skiko-awt-runtime-all'
    Assert-True ($desktopGradle.Contains('skiko.awt.runtime.windows.x64')) 'desktop/build.gradle.kts must depend on skiko.awt.runtime.windows.x64'
    Assert-True ($desktopGradle.Contains('packageDesktopAppImage') -and $desktopGradle.Contains('packageDesktopPortableZip')) 'desktop/build.gradle.kts must declare packageDesktopAppImage and packageDesktopPortableZip'
    Assert-True ($desktopGradle -notmatch 'TargetFormat\.(Msi|Exe)|"--type",\s*"(msi|exe)"') 'desktop/build.gradle.kts must not declare MSI or EXE targets'

    # 8. Identity assets check
    $idManifestText = [System.IO.File]::ReadAllText((Join-Path $repoRoot 'assets\identity\identity-manifest.json'), [System.Text.Encoding]::UTF8)
    foreach ($assetRel in @(
        'assets/identity/knc-desktop.ico',
        'assets/msix/Square44x44Logo.png',
        'assets/msix/Square71x71Logo.png',
        'assets/msix/Square150x150Logo.png',
        'assets/msix/StoreLogo.png'
    )) {
        $assetFull = Join-Path $repoRoot ($assetRel -replace '/', '\')
        Assert-True (Test-Path -LiteralPath $assetFull -PathType Leaf) "Missing identity asset: $assetRel"
        Assert-True ($idManifestText.Contains($assetRel)) "identity-manifest.json missing '$assetRel'"
    }
} finally {
    if (Test-Path -LiteralPath $scratch) {
        Remove-Item -LiteralPath $scratch -Recurse -Force -ErrorAction SilentlyContinue
    }
}

if ($failures.Count -gt 0) {
    foreach ($f in $failures) {
        Write-Output "FAIL: $f"
    }
    Write-Output "test-desktop-packaging: FAIL ($($failures.Count) assertions)"
    exit 1
}

Write-Output 'test-desktop-packaging: PASS (identity, manifest, 8 msix cases, 5 zip cases, fail-closed, notices, Gradle DSL, assets)'
exit 0
