#requires -Version 7.0
<#
.SYNOPSIS
    Verify a packed KnC Windows desktop portable zip and its .sha256 sidecar.

.DESCRIPTION
    Reads back the packed zip archive directly (not the staging folder) and verifies:
      - Archive opens as zip and matches <AppName>-<version>-windows-x64.zip
      - .sha256 sidecar matches the zip digest and filename (when -RequireSha256)
      - <AppName>.exe, app/<AppName>.cfg, and one app/desktop-<version>.jar are present
      - THIRD-PARTY-NOTICES.txt is present, non-empty, and names every third-party jar stem in app/
      - runtime/release declares a non-Oracle IMPLEMENTOR and runtime/legal/java.base/LICENSE exists
      - app/ contains skiko-awt-runtime-windows-x64-*.jar and no foreign-OS or -all Skiko natives

    Exit codes:
      0  All assertions passed.
      1  One or more assertions failed.
      2  Input parameters or zip path could not be verified.
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)]
    [string] $ZipPath,
    [string] $ExpectedVersion = '',
    [string] $ExpectedPeVersion = '',
    [string] $AppName = 'KnC',
    [bool] $RequireSha256 = $true
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$verdicts = [System.Collections.Generic.List[bool]]::new()
function Write-Verdict {
    param([bool] $Passed, [string] $Assertion, [string] $Detail)
    $verdicts.Add($Passed)
    $tag = if ($Passed) { 'PASS' } else { 'FAIL' }
    Write-Host "desktop-portable: $tag $Assertion - $Detail"
}

$archive = $null
try {
    if ([string]::IsNullOrWhiteSpace($AppName)) {
        Write-Host 'desktop-portable: COULD NOT VERIFY (-AppName must not be empty)'
        exit 2
    }
    if (-not [string]::IsNullOrWhiteSpace($ExpectedVersion) -and $ExpectedVersion -notmatch '^\d{2}\.\d{4}\.\d{4}$') {
        Write-Host "desktop-portable: COULD NOT VERIFY (-ExpectedVersion '$ExpectedVersion' does not match YY.MMDD.HHmm)"
        exit 2
    }
    if (-not [string]::IsNullOrWhiteSpace($ExpectedPeVersion) -and $ExpectedPeVersion -notmatch '^\d+\.\d+\.\d+\.0$') {
        Write-Host "desktop-portable: COULD NOT VERIFY (-ExpectedPeVersion '$ExpectedPeVersion' does not match four-part PE version)"
        exit 2
    }

    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem

    if (-not (Test-Path -LiteralPath $ZipPath -PathType Leaf)) {
        Write-Verdict $false 'archive' "zip not found: $ZipPath"
    } else {
        $resolvedZip = (Resolve-Path -LiteralPath $ZipPath).Path
        $zipFileName = [System.IO.Path]::GetFileName($resolvedZip)
        $namePattern = if ($ExpectedVersion) {
            '^' + [regex]::Escape("$AppName-$ExpectedVersion-windows-x64.zip") + '$'
        } else {
            '^' + [regex]::Escape($AppName) + '-\d{2}\.\d{4}\.\d{4}-windows-x64\.zip$'
        }
        if ($zipFileName -cmatch $namePattern) {
            Write-Verdict $true 'name' "zip filename '$zipFileName' matches portable convention"
        } else {
            Write-Verdict $false 'name' "zip filename '$zipFileName' does not match expected pattern '$namePattern'"
        }

        if ($RequireSha256) {
            $shaPath = "$resolvedZip.sha256"
            if (-not (Test-Path -LiteralPath $shaPath -PathType Leaf)) {
                Write-Verdict $false 'sha256' "sidecar not found: $shaPath"
            } else {
                $shaLine = ([System.IO.File]::ReadAllText($shaPath, [System.Text.Encoding]::ASCII)).Trim()
                $actualHash = [Convert]::ToHexString(
                    [System.Security.Cryptography.SHA256]::HashData([System.IO.File]::ReadAllBytes($resolvedZip))
                ).ToLowerInvariant()
                $expectedLine = "$actualHash  $zipFileName"
                if ($shaLine -ceq $expectedLine) {
                    Write-Verdict $true 'sha256' "sidecar matches $actualHash"
                } else {
                    Write-Verdict $false 'sha256' "sidecar '$shaLine' != '$expectedLine'"
                }
            }
        }

        try {
            $archive = [System.IO.Compression.ZipFile]::OpenRead($resolvedZip)
            Write-Verdict $true 'archive' "$($archive.Entries.Count) entries"
        } catch {
            Write-Verdict $false 'archive' "cannot open zip: $($_.Exception.Message)"
            $archive = $null
        }
    }

    if ($archive) {
        $entriesByPath = @{}
        foreach ($e in $archive.Entries) {
            $norm = $e.FullName -replace '\\', '/'
            if (-not $norm.EndsWith('/')) {
                $entriesByPath[$norm] = $e
            }
        }

        $exeEntry = "$AppName.exe"
        $cfgEntry = "app/$AppName.cfg"
        $desktopJarEntries = @($entriesByPath.Keys | Where-Object { $_ -cmatch '^app/desktop-\d[^/]*\.jar$' })

        if ($entriesByPath.ContainsKey($exeEntry)) { Write-Verdict $true 'launcher' "$exeEntry present at zip root" }
        else { Write-Verdict $false 'launcher' "$exeEntry missing from zip root" }

        if ($entriesByPath.ContainsKey($cfgEntry)) { Write-Verdict $true 'app-cfg' "$cfgEntry present" }
        else { Write-Verdict $false 'app-cfg' "$cfgEntry missing" }

        if ($desktopJarEntries.Count -eq 1) { Write-Verdict $true 'desktop-jar' "$($desktopJarEntries[0]) present" }
        else { Write-Verdict $false 'desktop-jar' "expected 1 app/desktop-*.jar, found $($desktopJarEntries.Count)" }

        $noticesText = $null
        if ($entriesByPath.ContainsKey('THIRD-PARTY-NOTICES.txt')) {
            $reader = [System.IO.StreamReader]::new($entriesByPath['THIRD-PARTY-NOTICES.txt'].Open(), [System.Text.Encoding]::UTF8)
            try { $noticesText = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ([string]::IsNullOrWhiteSpace($noticesText)) {
                Write-Verdict $false 'notices' 'THIRD-PARTY-NOTICES.txt is empty'
            } else {
                Write-Verdict $true 'notices' "THIRD-PARTY-NOTICES.txt present ($($noticesText.Length) chars)"
            }
        } else {
            Write-Verdict $false 'notices' 'THIRD-PARTY-NOTICES.txt missing from zip root'
        }

        if ($entriesByPath.ContainsKey('runtime/release')) {
            $reader = [System.IO.StreamReader]::new($entriesByPath['runtime/release'].Open(), [System.Text.Encoding]::UTF8)
            try { $releaseText = $reader.ReadToEnd() } finally { $reader.Dispose() }
            $implMatch = [regex]::Match($releaseText, '(?m)^IMPLEMENTOR\s*=\s*"?([^"\r\n]+)"?\s*$')
            if (-not $implMatch.Success -or [string]::IsNullOrWhiteSpace($implMatch.Groups[1].Value)) {
                Write-Verdict $false 'runtime-implementor' 'IMPLEMENTOR missing in runtime/release'
            } else {
                $implementor = $implMatch.Groups[1].Value.Trim()
                if ($implementor -match 'Oracle') {
                    Write-Verdict $false 'runtime-implementor' "Oracle runtime forbidden in distribution (found '$implementor')"
                } else {
                    Write-Verdict $true 'runtime-implementor' "IMPLEMENTOR='$implementor'"
                }
            }
        } else {
            Write-Verdict $false 'runtime-implementor' 'runtime/release missing'
        }

        if ($entriesByPath.ContainsKey('runtime/legal/java.base/LICENSE')) {
            Write-Verdict $true 'runtime-legal' 'runtime/legal/java.base/LICENSE present'
        } else {
            Write-Verdict $false 'runtime-legal' 'runtime/legal/java.base/LICENSE missing'
        }

        $skikoWinJars = @($entriesByPath.Keys | Where-Object { $_ -cmatch '^app/skiko-awt-runtime-windows-x64-.*\.jar$' })
        $foreignSkiko = @($entriesByPath.Keys | Where-Object {
            $_ -cmatch '^app/skiko-awt-runtime-(?:all|macos-[^/]+|linux-[^/]+|windows-arm64)-.*\.jar$'
        })
        if ($skikoWinJars.Count -ge 1 -and $foreignSkiko.Count -eq 0) {
            Write-Verdict $true 'skiko-natives' "windows-x64 Skiko jar present ($($skikoWinJars[0])) and zero foreign Skiko jars"
        } else {
            Write-Verdict $false 'skiko-natives' "winJars=$($skikoWinJars.Count), foreign=$($foreignSkiko -join ',')"
        }

        if ($noticesText) {
            $appJars = @($entriesByPath.Keys | Where-Object { $_ -cmatch '^app/[^/]+\.jar$' })
            $missingNoticeStems = [System.Collections.Generic.List[string]]::new()
            foreach ($jarEntry in $appJars) {
                $jarName = [System.IO.Path]::GetFileNameWithoutExtension($jarEntry)
                # The game's own jars; Compose's desktop-jvm-* and AndroidX's core-common-* are third-party ones.
                if ($jarName -cmatch '^((core|content)(-jvm)?|desktop-\d[^/]*)$') { continue }
                # A jar whose file name two modules share is staged as <group>-<file name>; the notices name the module.
                $stem = ($jarName -replace '-\d[\w\.\-+]*$', '') -replace '-(desktop|jvm)$', '' -replace '^[a-z][a-z0-9]*(\.[a-z0-9]+)+-', ''
                if (-not $noticesText.Contains($stem, [System.StringComparison]::OrdinalIgnoreCase)) {
                    $missingNoticeStems.Add($jarName)
                }
            }
            if ($missingNoticeStems.Count -eq 0) {
                Write-Verdict $true 'notices-coverage' "all third-party jars in app/ ($($appJars.Count) total jars) covered in THIRD-PARTY-NOTICES.txt"
            } else {
                Write-Verdict $false 'notices-coverage' "uncovered app/ jars in THIRD-PARTY-NOTICES.txt: $($missingNoticeStems -join ', ')"
            }
        }
    }
} catch {
    $msg = $_.Exception.Message -replace '\s+', ' '
    if (-not ($verdicts -contains $false)) {
        Write-Host "desktop-portable: COULD NOT VERIFY ($msg)"
        exit 2
    }
    Write-Host "desktop-portable: stopped early ($msg)"
} finally {
    if ($archive) { $archive.Dispose() }
}

$failed = @($verdicts | Where-Object { -not $_ }).Count
if ($failed -eq 0) {
    Write-Host "desktop-portable: PASS ($($verdicts.Count) assertions)"
    exit 0
}
Write-Host "desktop-portable: FAIL ($failed of $($verdicts.Count) assertions)"
exit 1
