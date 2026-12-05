#requires -Version 7.0
<#
.SYNOPSIS
    Read and validate publishing/msix/identity.json for KnC Store builds.

.DESCRIPTION
    Implements WINDOWS-STORE 0.7 rules 1 and 19: fails closed if the identity file
    is absent, invalid, missing any required product identifier, or contains
    account-level secrets or credential fields.
#>

function Read-MsixIdentity {
    [CmdletBinding(PositionalBinding = $false)]
    param(
        [Parameter(Mandatory)]
        [string] $Path
    )

    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "The Store identity file was not found: $Path. Upload MSIX builds fail closed without reserved Partner Center identity (owned by KNCGAM-0013)."
    }

    try {
        $identity = Get-Content -LiteralPath $Path -Raw -Encoding utf8 | ConvertFrom-Json -ErrorAction Stop
    } catch {
        throw "The Store identity file '$Path' is not valid JSON: $($_.Exception.Message)"
    }

    if ($identity -isnot [pscustomobject]) {
        throw "The Store identity file '$Path' must hold a JSON object."
    }

    foreach ($key in @('IdentityName', 'Publisher', 'PublisherDisplayName', 'StoreId', 'PackageFamilyName')) {
        $prop = $identity.PSObject.Properties[$key]
        $val = if ($prop) { $prop.Value } else { $null }
        if ($val -isnot [string] -or [string]::IsNullOrWhiteSpace($val)) {
            throw "The Store identity file '$Path' has no value for '$key'."
        }
    }

    $forbiddenKeys = @('SellerId', 'TenantId', 'ClientId', 'ClientSecret', 'CertificateThumbprint')
    foreach ($prop in $identity.PSObject.Properties) {
        if ($prop.Name -in $forbiddenKeys) {
            throw "The Store identity file '$Path' must not hold account or credential field '$($prop.Name)' (WINDOWS-STORE rule 19)."
        }
    }

    return $identity
}
