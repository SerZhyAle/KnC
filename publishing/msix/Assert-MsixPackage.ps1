#requires -Version 7.0
<#
.SYNOPSIS
    Read back and verify a packed KnC MSIX archive (WINDOWS-STORE 0.7 rules 1-4).

.DESCRIPTION
    Judges the packed .msix file directly (never the staging directory) against:
      - Account-wide frozen Publisher and PublisherDisplayName (or -TestIdentity values)
      - Reserved IdentityName from publishing/msix/identity.json on upload builds
      - Distinct package filenames for upload vs -TestIdentity vs -SelfSigned
      - Four-part revision-0 MSIX Identity Version without leading zeros (<= 65535)
      - Presence/absence of AppxSignature.p7x
      - Single <Application> with existing Executable, required logo PNGs, and no orphan Square310x310Logo
      - THIRD-PARTY-NOTICES.txt and non-Oracle runtime/release IMPLEMENTOR inside the archive

    Exit codes:
      0  All assertions passed.
      1  One or more assertions failed.
      2  Inputs or identity file could not be verified.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)]
    [string] $PackagePath,
    [Parameter(Mandatory)]
    [string] $ExpectedVersion,
    [string] $IdentityFile = '',
    [switch] $SelfSigned,
    [switch] $TestIdentity,
    [string] $IdentityName = '',
    [string] $Publisher = '',
    [string] $PublisherDisplayName = '',
    [string] $Executable = 'KnC.exe'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Account-wide SZA Microsoft Store constants (WINDOWS-STORE 0.7 rule 1).
$frozenStorePublisher = 'CN=F98ACEDB-1E22-4C39-AF63-F9FCFE807DCD'
$frozenStorePublisherDisplayName = 'SZA'
$signatureEntry = 'AppxSignature.p7x'
$noticesEntry = 'THIRD-PARTY-NOTICES.txt'

. (Join-Path $PSScriptRoot 'MsixIdentity.ps1')

$verdicts = [System.Collections.Generic.List[bool]]::new()
function Write-Verdict {
    param([bool] $Passed, [string] $Assertion, [string] $Detail)
    $verdicts.Add($Passed)
    $tag = if ($Passed) { 'PASS' } else { 'FAIL' }
    Write-Host "msix-package: $tag $Assertion - $Detail"
}

function Assert-Equal {
    param([string] $Assertion, [string] $Found, [string] $Wanted, [string] $What)
    if ($Found -ceq $Wanted) {
        Write-Verdict $true $Assertion "$What '$Found'"
    } elseif ([string]::IsNullOrEmpty($Found)) {
        Write-Verdict $false $Assertion "$What is absent from packed manifest (wanted '$Wanted')"
    } else {
        Write-Verdict $false $Assertion "$What is '$Found', not '$Wanted'"
    }
}

function Get-VersionShapeProblem([string] $Version) {
    $parts = $Version -split '\.'
    if ($parts.Count -ne 4) { return "'$Version' does not have four parts" }
    foreach ($part in $parts) {
        if ($part -notmatch '^(0|[1-9]\d{0,4})$') { return "part '$part' of '$Version' has leading zeros or non-digits" }
        if ([int]$part -gt 65535) { return "part '$part' of '$Version' exceeds 65535" }
    }
    if ($parts[3] -ne '0') { return "revision '$($parts[3])' of '$Version' is not 0" }
    return $null
}

$archive = $null
try {
    $expectedProblem = Get-VersionShapeProblem $ExpectedVersion
    if ($expectedProblem) {
        Write-Host "msix-package: COULD NOT VERIFY (-ExpectedVersion is not an MSIX identity version: $expectedProblem)"
        exit 2
    }

    if ($SelfSigned -and -not $TestIdentity) {
        Write-Host 'msix-package: COULD NOT VERIFY (-SelfSigned requires -TestIdentity so a test package never uses Store identity)'
        exit 2
    }

    $wantName = $null
    $wantPublisher = $null
    $wantDisplayName = $null

    if ($TestIdentity) {
        foreach ($pair in @(
            @{ Name = 'IdentityName'; Value = $IdentityName },
            @{ Name = 'Publisher'; Value = $Publisher },
            @{ Name = 'PublisherDisplayName'; Value = $PublisherDisplayName }
        )) {
            if ([string]::IsNullOrWhiteSpace($pair.Value)) {
                Write-Host "msix-package: COULD NOT VERIFY (-TestIdentity needs -$($pair.Name))"
                exit 2
            }
        }
        $wantName = $IdentityName
        $wantPublisher = $Publisher
        $wantDisplayName = $PublisherDisplayName

        if ($SelfSigned -and ($wantPublisher -ceq $frozenStorePublisher)) {
            Write-Verdict $false 'test-publisher' "self-signed test package must not use Store publisher '$frozenStorePublisher'"
        }
    } else {
        if ([string]::IsNullOrWhiteSpace($IdentityFile)) {
            $IdentityFile = Join-Path $PSScriptRoot 'identity.json'
        }
        try {
            $fileIdentity = Read-MsixIdentity -Path $IdentityFile
        } catch {
            Write-Host "msix-package: COULD NOT VERIFY ($($_.Exception.Message))"
            exit 2
        }
        if ($fileIdentity.Publisher -cne $frozenStorePublisher) {
            Write-Verdict $false 'identity-file-publisher' "identity file Publisher '$($fileIdentity.Publisher)' != frozen '$frozenStorePublisher'"
        }
        if ($fileIdentity.PublisherDisplayName -cne $frozenStorePublisherDisplayName) {
            Write-Verdict $false 'identity-file-display' "identity file PublisherDisplayName '$($fileIdentity.PublisherDisplayName)' != frozen '$frozenStorePublisherDisplayName'"
        }
        $wantName = $fileIdentity.IdentityName
        $wantPublisher = $frozenStorePublisher
        $wantDisplayName = $frozenStorePublisherDisplayName
    }

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem

    $fileName = [System.IO.Path]::GetFileName($PackagePath)
    $isSelfSignedName = $fileName -clike '*-selfsigned.msix'
    $isTestIdentityName = $fileName -clike '*-testidentity.msix'

    if ($SelfSigned) {
        if ($isSelfSignedName) { Write-Verdict $true 'name' "'$fileName' carries the self-signed test suffix" }
        else { Write-Verdict $false 'name' "'$fileName' is self-signed but does not end with -selfsigned.msix" }
    } elseif ($TestIdentity) {
        if ($isTestIdentityName -and -not $isSelfSignedName) { Write-Verdict $true 'name' "'$fileName' carries the test-identity suffix" }
        else { Write-Verdict $false 'name' "'$fileName' is -TestIdentity without -SelfSigned and must end with -testidentity.msix" }
    } elseif ($isSelfSignedName -or $isTestIdentityName) {
        Write-Verdict $false 'name' "'$fileName' carries a test suffix and cannot stand as an upload candidate"
    } else {
        Write-Verdict $true 'name' "'$fileName' is the upload candidate name"
    }

    try {
        if (-not (Test-Path -LiteralPath $PackagePath -PathType Leaf)) { throw "no such file: $PackagePath" }
        $archive = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $PackagePath).Path)
        Write-Verdict $true 'archive' "$($archive.Entries.Count) entries"
    } catch {
        Write-Verdict $false 'archive' "cannot open packed archive: $($_.Exception.Message)"
        $archive = $null
    }

    if ($archive) {
        $entriesByPath = @{}
        foreach ($entry in $archive.Entries) {
            $norm = $entry.FullName -replace '\\', '/'
            if (-not $norm.EndsWith('/')) {
                $entriesByPath[$norm] = $entry
            }
        }

        $manifestXml = $null
        if (-not $entriesByPath.ContainsKey('AppxManifest.xml')) {
            Write-Verdict $false 'manifest' 'AppxManifest.xml is missing from packed archive'
        } else {
            try {
                $reader = [System.IO.StreamReader]::new($entriesByPath['AppxManifest.xml'].Open(), [System.Text.Encoding]::UTF8)
                try { $manifestXml = [xml]$reader.ReadToEnd() } finally { $reader.Dispose() }
                Write-Verdict $true 'manifest' 'AppxManifest.xml parsed from packed archive'
            } catch {
                $manifestXml = $null
                Write-Verdict $false 'manifest' "AppxManifest.xml is unreadable: $($_.Exception.Message)"
            }
        }

        if ($manifestXml) {
            $identityNode = $manifestXml.SelectSingleNode("/*[local-name()='Package']/*[local-name()='Identity']")
            $displayNode = $manifestXml.SelectSingleNode("/*[local-name()='Package']/*[local-name()='Properties']/*[local-name()='PublisherDisplayName']")
            $packedName = if ($identityNode) { $identityNode.GetAttribute('Name') } else { '' }
            $packedPublisher = if ($identityNode) { $identityNode.GetAttribute('Publisher') } else { '' }
            $packedVersion = if ($identityNode) { $identityNode.GetAttribute('Version') } else { '' }
            $packedArch = if ($identityNode) { $identityNode.GetAttribute('ProcessorArchitecture') } else { '' }
            $packedDisplay = if ($displayNode) { $displayNode.InnerText } else { '' }

            Assert-Equal 'identity-name' $packedName $wantName 'Identity Name'
            Assert-Equal 'identity-publisher' $packedPublisher $wantPublisher 'Identity Publisher'
            Assert-Equal 'display-name' $packedDisplay $wantDisplayName 'PublisherDisplayName'
            Assert-Equal 'arch' $packedArch 'x64' 'ProcessorArchitecture'

            if ([string]::IsNullOrEmpty($packedVersion)) {
                Write-Verdict $false 'version' "Identity Version is absent (wanted '$ExpectedVersion')"
            } else {
                $shapeProblem = Get-VersionShapeProblem $packedVersion
                if ($shapeProblem) { Write-Verdict $false 'version' "packed Identity Version: $shapeProblem" }
                elseif ($packedVersion -cne $ExpectedVersion) { Write-Verdict $false 'version' "packed Identity Version '$packedVersion' != expected '$ExpectedVersion'" }
                else { Write-Verdict $true 'version' "Identity Version '$packedVersion' matches remap" }
            }

            $apps = @($manifestXml.SelectNodes("/*[local-name()='Package']/*[local-name()='Applications']/*[local-name()='Application']"))
            if ($apps.Count -eq 1) {
                $appExe = ($apps[0].GetAttribute('Executable') -replace '\\', '/')
                if ($appExe -ceq $Executable -and $entriesByPath.ContainsKey($appExe)) {
                    Write-Verdict $true 'application' "single Application declares existing '$appExe'"
                } else {
                    Write-Verdict $false 'application' "Application Executable '$appExe' invalid or missing from archive (expected '$Executable')"
                }
            } else {
                Write-Verdict $false 'application' "expected 1 <Application>, found $($apps.Count)"
            }

            $visualElements = $manifestXml.SelectSingleNode("/*[local-name()='Package']/*[local-name()='Applications']/*[local-name()='Application']/*[local-name()='VisualElements']")
            $defaultTile = $manifestXml.SelectSingleNode("/*[local-name()='Package']/*[local-name()='Applications']/*[local-name()='Application']/*[local-name()='VisualElements']/*[local-name()='DefaultTile']")
            $sq310 = if ($defaultTile) { $defaultTile.GetAttribute('Square310x310Logo') } else { '' }
            $wide310 = if ($defaultTile) { $defaultTile.GetAttribute('Wide310x150Logo') } else { '' }
            if ($sq310 -and -not $wide310) {
                Write-Verdict $false 'tile-pair' 'Square310x310Logo declared without Wide310x150Logo'
            } elseif (-not $visualElements) {
                Write-Verdict $false 'tile-pair' 'uap:VisualElements missing'
            } else {
                Write-Verdict $true 'tile-pair' 'tile visual elements valid'
            }
        }

        foreach ($logoRel in @('Assets/StoreLogo.png', 'Assets/Square44x44Logo.png', 'Assets/Square71x71Logo.png', 'Assets/Square150x150Logo.png')) {
            if ($entriesByPath.ContainsKey($logoRel)) {
                Write-Verdict $true 'logo' "$logoRel present"
            } else {
                Write-Verdict $false 'logo' "$logoRel missing from archive"
            }
        }

        $hasSignature = $entriesByPath.ContainsKey($signatureEntry)
        if ($SelfSigned) {
            if ($hasSignature) { Write-Verdict $true 'signature' "$signatureEntry present in self-signed package" }
            else { Write-Verdict $false 'signature' "$signatureEntry missing from self-signed package" }
        } elseif ($hasSignature) {
            Write-Verdict $false 'signature' "$signatureEntry must not exist in unsigned upload package"
        } else {
            Write-Verdict $true 'signature' "no $signatureEntry (unsigned)"
        }

        if ($entriesByPath.ContainsKey($noticesEntry)) {
            $reader = [System.IO.StreamReader]::new($entriesByPath[$noticesEntry].Open(), [System.Text.Encoding]::UTF8)
            try { $noticesBody = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ([string]::IsNullOrWhiteSpace($noticesBody)) {
                Write-Verdict $false 'notices' "$noticesEntry is empty"
            } else {
                Write-Verdict $true 'notices' "$noticesEntry present ($($noticesBody.Length) chars)"
            }
        } else {
            Write-Verdict $false 'notices' "$noticesEntry missing from packed archive (WINDOWS-STORE rule 4)"
        }

        if ($entriesByPath.ContainsKey('runtime/release')) {
            $reader = [System.IO.StreamReader]::new($entriesByPath['runtime/release'].Open(), [System.Text.Encoding]::UTF8)
            try { $releaseBody = $reader.ReadToEnd() } finally { $reader.Dispose() }
            $implMatch = [regex]::Match($releaseBody, '(?m)^IMPLEMENTOR\s*=\s*"?([^"\r\n]+)"?\s*$')
            if (-not $implMatch.Success -or [string]::IsNullOrWhiteSpace($implMatch.Groups[1].Value)) {
                Write-Verdict $false 'runtime-implementor' 'IMPLEMENTOR missing in runtime/release'
            } else {
                $impl = $implMatch.Groups[1].Value.Trim()
                if ($impl -match 'Oracle') {
                    Write-Verdict $false 'runtime-implementor' "Oracle runtime forbidden in MSIX (found '$impl')"
                } else {
                    Write-Verdict $true 'runtime-implementor' "IMPLEMENTOR='$impl'"
                }
            }
        } else {
            Write-Verdict $false 'runtime-implementor' 'runtime/release missing from packed archive'
        }
    }
} catch {
    $reason = $_.Exception.Message -replace '\s+', ' '
    if (-not ($verdicts -contains $false)) {
        Write-Host "msix-package: COULD NOT VERIFY ($reason)"
        exit 2
    }
    Write-Host "msix-package: stopped early ($reason)"
} finally {
    if ($archive) { $archive.Dispose() }
}

$failed = @($verdicts | Where-Object { -not $_ }).Count
if ($failed -eq 0) {
    $scope = if ($SelfSigned) { 'self-signed' } elseif ($TestIdentity) { 'test-identity' } else { 'upload-ready' }
    $scopeText = switch ($scope) {
        'self-signed' { 'a local self-signed test package, never uploaded' }
        'test-identity' { 'a test-identity package, not Store-valid' }
        default { 'upload-ready' }
    }
    Write-Host "msix-package: scope - $scopeText"
    Write-Host "msix-package: PASS (run=$($verdicts.Count) skipped=0 scope=$scope)"
    exit 0
}
Write-Host "msix-package: FAIL ($failed of $($verdicts.Count) assertions)"
exit 1
