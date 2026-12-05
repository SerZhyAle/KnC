#requires -Version 7.0
<#
.SYNOPSIS
    Build a Store-ready or local self-signed MSIX package for KnC Desktop.

.DESCRIPTION
    Upload builds read publishing/msix/identity.json and fail closed if it is
    absent (KNCGAM-0013 owns the Partner Center identity reservation). Local
    sideload testing uses -TestIdentity -SelfSign with a distinct non-Store
    publisher and *-selfsigned.msix output name.

    Packs the same jpackage app-image built by :desktop:packageDesktopAppImage,
    copies THIRD-PARTY-NOTICES.txt and MSIX icons, fills AppxManifest.xml with
    Identity Version = DesktopPeVersion, packs via makeappx.exe, and asserts the
    packed archive with Assert-MsixPackage.ps1 (deleting any failed package).

    Exit codes:
      0  Package built and passed packed read-back verification.
      1  Missing identity file, build failure, or failed read-back.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $IdentityName = '',
    [string] $Publisher = '',
    [string] $PublisherDisplayName = '',
    [string] $DisplayName = 'KnC: Kryvavitsa and the Monster',
    [string] $AppName = 'KnC',
    [string] $Stamp = '',
    [string] $AppImageDir = '',
    [string] $JdkHome = '',
    [string] $IdentityFile = '',
    [string] $OutputDir = '',
    [switch] $TestIdentity,
    [switch] $SelfSign
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$msixDir = $PSScriptRoot
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $msixDir '..\..'))
$frozenStorePublisher = 'CN=F98ACEDB-1E22-4C39-AF63-F9FCFE807DCD'

function Find-WindowsSdkTool([string] $Name) {
    $roots = @("${env:ProgramFiles(x86)}\Windows Kits\10\bin", "$env:ProgramFiles\Windows Kits\10\bin")
    foreach ($root in $roots) {
        if (-not (Test-Path -LiteralPath $root -PathType Container)) { continue }
        $tool = Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '^\d+\.\d+' } |
            Sort-Object Name -Descending |
            ForEach-Object { Join-Path $_.FullName "x64\$Name" } |
            Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } |
            Select-Object -First 1
        if ($tool) { return $tool }
    }
    throw "$Name was not found under Windows Kits 10 bin\\<version>\\x64."
}

try {
    # Step 1: Fail closed before touching Gradle, stage, or SDK tools.
    . (Join-Path $msixDir 'MsixIdentity.ps1')
    if (-not $TestIdentity) {
        if ($SelfSign) {
            throw '-SelfSign requires -TestIdentity so a locally signed package never uses the Store identity or publisher (WINDOWS-STORE rule 2).'
        }
        $resolvedIdentityPath = if ([string]::IsNullOrWhiteSpace($IdentityFile)) {
            Join-Path $msixDir 'identity.json'
        } else {
            $IdentityFile
        }
        $identity = Read-MsixIdentity -Path $resolvedIdentityPath
        if (-not $PSBoundParameters.ContainsKey('IdentityName')) { $IdentityName = $identity.IdentityName }
        if (-not $PSBoundParameters.ContainsKey('Publisher')) { $Publisher = $identity.Publisher }
        if (-not $PSBoundParameters.ContainsKey('PublisherDisplayName')) { $PublisherDisplayName = $identity.PublisherDisplayName }
        if ([string]::IsNullOrWhiteSpace($DisplayName) -and ($identity.PSObject.Properties['DisplayName'])) {
            $DisplayName = [string]$identity.DisplayName
        }
    } else {
        if ([string]::IsNullOrWhiteSpace($IdentityName)) { $IdentityName = 'SZA.KnC.LocalTest' }
        if ([string]::IsNullOrWhiteSpace($Publisher)) { $Publisher = 'CN=SZA-LocalTest-DoNotUpload' }
        if ([string]::IsNullOrWhiteSpace($PublisherDisplayName)) { $PublisherDisplayName = 'SZA (Local Test)' }
        if ($SelfSign -and ($Publisher -ceq $frozenStorePublisher)) {
            throw "Self-signed test packages must use a non-Store Publisher, never '$frozenStorePublisher'."
        }
    }

    # Step 2: Single clock-derived stamp for app-image and MSIX Identity Version.
    . (Join-Path $repoRoot 'scripts\utils\build-version-stamp.ps1')
    $stampObj = Get-KncBuildVersionStamp -Instant $Stamp
    $appVersion = $stampObj.DesktopVersion
    $msixVersion = $stampObj.DesktopPeVersion

    # Step 3: Resolve Windows SDK tools.
    $makeappx = Find-WindowsSdkTool 'makeappx.exe'
    $signtool = if ($SelfSign) { Find-WindowsSdkTool 'signtool.exe' } else { $null }

    # Step 4: Obtain jpackage app-image (shared payload with portable zip).
    if ([string]::IsNullOrWhiteSpace($AppImageDir)) {
        $gradlew = Join-Path $repoRoot 'gradlew.bat'
        if (-not (Test-Path -LiteralPath $gradlew -PathType Leaf)) {
            throw "Missing gradlew.bat: $gradlew"
        }
        $gradleArgs = @(
            ':desktop:packageDesktopAppImage',
            "-Pknc.stamp=$($stampObj.Instant)",
            "-Pknc.desktop.appName=$AppName",
            '--no-daemon',
            '--stacktrace'
        )
        if (-not [string]::IsNullOrWhiteSpace($JdkHome)) {
            $gradleArgs += "-Pknc.desktop.jdk=$JdkHome"
        }
        Push-Location $repoRoot
        try {
            & $gradlew @gradleArgs
            if ($LASTEXITCODE -ne 0) {
                throw "Gradle :desktop:packageDesktopAppImage failed (exit $LASTEXITCODE)."
            }
        } finally {
            Pop-Location
        }
        $AppImageDir = Join-Path $repoRoot "desktop\build\packaging\app-image\$AppName"
    }

    if (-not (Test-Path -LiteralPath (Join-Path $AppImageDir "$AppName.exe") -PathType Leaf)) {
        throw "App-image launcher '$AppName.exe' not found in $AppImageDir"
    }

    # Step 5: Clean stage and assemble MSIX payload.
    $stage = Join-Path $msixDir 'stage'
    $dist = if ([string]::IsNullOrWhiteSpace($OutputDir)) { Join-Path $msixDir 'dist' } else { $OutputDir }
    if (Test-Path -LiteralPath $stage) {
        Remove-Item -LiteralPath $stage -Recurse -Force
        if (Test-Path -LiteralPath $stage) {
            throw "Could not remove previous stage directory: $stage"
        }
    }
    [void][System.IO.Directory]::CreateDirectory((Join-Path $stage 'Assets'))
    [void][System.IO.Directory]::CreateDirectory($dist)

    Copy-Item -Path (Join-Path $AppImageDir '*') -Destination $stage -Recurse -Force

    $noticesPath = Join-Path $repoRoot 'THIRD-PARTY-NOTICES.txt'
    if (-not (Test-Path -LiteralPath $noticesPath -PathType Leaf)) {
        throw "Required THIRD-PARTY-NOTICES.txt missing at $noticesPath"
    }
    Copy-Item -LiteralPath $noticesPath -Destination (Join-Path $stage 'THIRD-PARTY-NOTICES.txt') -Force

    $rootLicense = Join-Path $repoRoot 'LICENSE'
    if (Test-Path -LiteralPath $rootLicense -PathType Leaf) {
        Copy-Item -LiteralPath $rootLicense -Destination (Join-Path $stage 'LICENSE.txt') -Force
    }

    $logoRoot = Join-Path $repoRoot 'assets\msix'
    foreach ($logo in @('Square44x44Logo.png', 'Square71x71Logo.png', 'Square150x150Logo.png', 'StoreLogo.png')) {
        $srcLogo = Join-Path $logoRoot $logo
        if (-not (Test-Path -LiteralPath $srcLogo -PathType Leaf)) {
            throw "Required MSIX logo missing: $srcLogo"
        }
        Copy-Item -LiteralPath $srcLogo -Destination (Join-Path $stage "Assets\$logo") -Force
    }

    . (Join-Path $msixDir 'MsixManifest.ps1')
    $manifestText = Get-MsixManifestText `
        -TemplatePath (Join-Path $msixDir 'AppxManifest.xml') `
        -IdentityName $IdentityName `
        -Publisher $Publisher `
        -PublisherDisplayName $PublisherDisplayName `
        -Version $msixVersion `
        -DisplayName $DisplayName `
        -Executable "$AppName.exe" `
        -ApplicationId $AppName `
        -Languages @('en', 'ru', 'uk')
    [System.IO.File]::WriteAllText((Join-Path $stage 'AppxManifest.xml'), $manifestText, [System.Text.UTF8Encoding]::new($false))

    # Step 6: Pack MSIX with distinct filenames per build mode.
    $packageName = if ($SelfSign) {
        "$AppName-$appVersion-windows-x64-selfsigned.msix"
    } elseif ($TestIdentity) {
        "$AppName-$appVersion-windows-x64-testidentity.msix"
    } else {
        "$AppName-$appVersion-windows-x64.msix"
    }
    $package = Join-Path $dist $packageName
    if (Test-Path -LiteralPath $package) {
        Remove-Item -LiteralPath $package -Force
    }

    & $makeappx pack /o /d $stage /p $package
    if ($LASTEXITCODE -ne 0) {
        throw "makeappx pack failed (exit $LASTEXITCODE)."
    }

    # Step 7: Self-sign local test packages only.
    $cerPath = $null
    if ($SelfSign) {
        $pfxPath = Join-Path $dist "$AppName-msix-test.pfx"
        $cerPath = Join-Path $dist "$AppName-msix-test.cer"
        $pfxPass = 'knc-msix-local-test'
        $cert = New-SelfSignedCertificate `
            -Type Custom `
            -Subject $Publisher `
            -KeyUsage DigitalSignature `
            -FriendlyName 'KnC MSIX local test certificate' `
            -CertStoreLocation 'Cert:\CurrentUser\My' `
            -TextExtension @('2.5.29.37={text}1.3.6.1.5.5.7.3.3', '2.5.29.19={text}')
        try {
            $securePass = ConvertTo-SecureString -String $pfxPass -AsPlainText -Force
            $null = Export-PfxCertificate -Cert $cert -FilePath $pfxPath -Password $securePass
            $null = Export-Certificate -Cert $cert -FilePath $cerPath
            & $signtool sign /fd SHA256 /f $pfxPath /p $pfxPass $package
            if ($LASTEXITCODE -ne 0) {
                throw "signtool sign failed (exit $LASTEXITCODE)."
            }
        } finally {
            Remove-Item -LiteralPath $pfxPath -Force -ErrorAction SilentlyContinue
        }
    }

    # Step 8: Read back packed archive and delete it immediately on any failure.
    $assertScript = Join-Path $msixDir 'Assert-MsixPackage.ps1'
    $assertArgs = @{
        PackagePath     = $package
        ExpectedVersion = $msixVersion
        Executable      = "$AppName.exe"
    }
    if (-not [string]::IsNullOrWhiteSpace($IdentityFile)) {
        $assertArgs.IdentityFile = $IdentityFile
    }
    if ($SelfSign) { $assertArgs.SelfSigned = $true }
    if ($TestIdentity) {
        $assertArgs.TestIdentity = $true
        $assertArgs.IdentityName = $IdentityName
        $assertArgs.Publisher = $Publisher
        $assertArgs.PublisherDisplayName = $PublisherDisplayName
    }

    $readBackError = $null
    try {
        & $assertScript @assertArgs
        if ($LASTEXITCODE -ne 0) { $readBackError = "exit $LASTEXITCODE" }
    } catch {
        $readBackError = $_.Exception.Message
    }
    if ($readBackError) {
        Remove-Item -LiteralPath $package -Force -ErrorAction SilentlyContinue
        throw "Packed MSIX failed read-back ($readBackError); removed $package."
    }

    $hash = [Convert]::ToHexString(
        [System.Security.Cryptography.SHA256]::HashData([System.IO.File]::ReadAllBytes($package))
    ).ToLowerInvariant()
    [System.IO.File]::WriteAllText("$package.sha256", "$hash  $packageName`n", [System.Text.Encoding]::ASCII)

    if ($SelfSign) {
        Write-Host "build-msix: LOCAL TEST PACKAGE (never upload): $package"
        Write-Host "Trust certificate as administrator, then install:"
        Write-Host "  Import-Certificate -FilePath `"$cerPath`" -CertStoreLocation Cert:\LocalMachine\TrustedPeople"
        Write-Host "  Add-AppxPackage -Path `"$package`""
    } elseif ($TestIdentity) {
        Write-Host "build-msix: TEST-IDENTITY PACKAGE (NOT Store-valid): $package"
    } else {
        Write-Host "build-msix: UNSIGNED STORE UPLOAD PACKAGE: $package"
    }

    # Last step: record the build in the local release ledger; a ledger failure never fails the build.
    try {
        $ledgerKind = if ($SelfSign -or $TestIdentity) { 'test' } else { 'release' }
        & (Join-Path $repoRoot 'scripts\release\record-build.ps1') -Package desktop -Kind $ledgerKind -Flavor msix `
            -Version $appVersion -Artifact $package -Note "msixVersion=$msixVersion"
    } catch {
        Write-Warning "build-msix: release ledger not updated: $($_.Exception.Message)"
    }
    exit 0
} catch {
    Write-Error "build-msix: $($_.Exception.Message)" -ErrorAction Continue
    exit 1
}
