#requires -Version 7.0
<#
.SYNOPSIS
    Render AppxManifest.xml from template for KnC MSIX packaging.
#>

function Get-MsixManifestText {
    [CmdletBinding(PositionalBinding = $false)]
    param(
        [Parameter(Mandatory)] [string] $TemplatePath,
        [Parameter(Mandatory)] [string] $IdentityName,
        [Parameter(Mandatory)] [string] $Publisher,
        [Parameter(Mandatory)] [string] $PublisherDisplayName,
        [Parameter(Mandatory)] [string] $Version,
        [string] $DisplayName = 'KnC: Kryvavitsa and the Monster',
        [string] $Description = 'Turn-based survival puzzle game based on the 1999 DOS original.',
        [string] $Executable = 'KnC.exe',
        [string] $ApplicationId = 'KnC',
        [string[]] $Languages = @('en', 'ru', 'uk')
    )

    if (-not (Test-Path -LiteralPath $TemplatePath -PathType Leaf)) {
        throw "AppxManifest template not found: $TemplatePath"
    }
    if (-not $Languages -or $Languages.Count -eq 0) {
        throw 'At least one Resource Language must be supplied.'
    }

    $escape = {
        param([string] $Value)
        [System.Security.SecurityElement]::Escape($Value)
    }

    $langNodes = foreach ($lang in $Languages) {
        if ([string]::IsNullOrWhiteSpace($lang)) {
            throw 'Language entries must not be blank.'
        }
        "<Resource Language=`"$(& $escape $lang.Trim())`" />"
    }
    $languageResources = $langNodes -join ''

    $text = [System.IO.File]::ReadAllText($TemplatePath, [System.Text.Encoding]::UTF8)
    $text = $text.Replace('__LANGUAGE_RESOURCES__', $languageResources)
    $text = $text.Replace('__IDENTITY_NAME__', (& $escape $IdentityName))
    $text = $text.Replace('__PUBLISHER__', (& $escape $Publisher))
    $text = $text.Replace('__PUBLISHER_DISPLAY_NAME__', (& $escape $PublisherDisplayName))
    $text = $text.Replace('__VERSION__', (& $escape $Version))
    $text = $text.Replace('__DISPLAY_NAME__', (& $escape $DisplayName))
    $text = $text.Replace('__DESCRIPTION__', (& $escape $Description))
    $text = $text.Replace('__EXECUTABLE__', (& $escape $Executable))
    $text = $text.Replace('__APPLICATION_ID__', (& $escape $ApplicationId))

    $leftover = [regex]::Matches($text, '__[A-Z0-9_]+__')
    if ($leftover.Count -gt 0) {
        $tokens = ($leftover | ForEach-Object { $_.Value } | Sort-Object -Unique) -join ', '
        throw "Unreplaced AppxManifest placeholder(s): $tokens"
    }

    try {
        [xml]$null = $text
    } catch {
        throw "Rendered AppxManifest.xml is not valid XML: $($_.Exception.Message)"
    }

    return $text
}
