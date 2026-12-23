param(
    [switch]$IncludeUnsigned,
    [string]$ManifestPath
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$brandDir = Join-Path $root 'brand-packs'
if (!$ManifestPath) {
    $ManifestPath = Join-Path $brandDir 'active-brands.json'
}
if (!(Test-Path -LiteralPath $ManifestPath -PathType Leaf)) {
    throw "Missing active brand manifest: $ManifestPath"
}

$manifest = Get-Content -LiteralPath $ManifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
if ([int]$manifest.schema -ne 1) {
    throw "Unsupported active-brands.json schema: $($manifest.schema)"
}

function Expand-ManifestEntries($RawList) {
    $items = @()
    if ($null -eq $RawList) { return $items }
    foreach ($raw in @($RawList)) {
        if ($null -eq $raw) { continue }
        if ($raw -is [string]) {
            $slug = ([string]$raw).Trim()
            if ($slug) {
                $items += [pscustomobject]@{
                    Slug                = $slug
                    DeclaredVehicleType = ''
                    DeclaredMinPhone    = 0
                }
            }
        } else {
            $slug = if ($raw.PSObject.Properties.Name -contains 'id') { ([string]$raw.id).Trim() } else { '' }
            if (!$slug) {
                throw 'Object entry in active-brands.json is missing required string property "id".'
            }
            $declaredType = ''
            if ($raw.PSObject.Properties.Name -contains 'vehicle_type' -and $null -ne $raw.vehicle_type) {
                $declaredType = ([string]$raw.vehicle_type).Trim().ToLowerInvariant()
                if ($declaredType -notin @('car', 'two_wheel')) {
                    throw "Invalid vehicle_type '$declaredType' for brand '$slug' in active-brands.json."
                }
            }
            $declaredMin = 0
            if ($raw.PSObject.Properties.Name -contains 'minPhoneVersionCode' -and $null -ne $raw.minPhoneVersionCode) {
                $declaredMin = [int]$raw.minPhoneVersionCode
                if ($declaredMin -le 0) {
                    throw "Invalid minPhoneVersionCode ($declaredMin) for brand '$slug' in active-brands.json."
                }
            }
            $items += [pscustomobject]@{
                Slug                = $slug
                DeclaredVehicleType = $declaredType
                DeclaredMinPhone    = $declaredMin
            }
        }
    }
    return $items
}

$requiredItems = @(Expand-ManifestEntries $manifest.brands)
$optionalItems = @()
if ($manifest.PSObject.Properties.Name -contains 'optionalBrands' -and $null -ne $manifest.optionalBrands) {
    $optionalItems = @(Expand-ManifestEntries $manifest.optionalBrands)
}

$seen = @{}
$entries = @()

function Resolve-BrandEntry($ManifestItem, [bool]$Optional) {
    $Slug = [string]$ManifestItem.Slug
    if ($Slug -notmatch '^[a-z0-9][a-z0-9-]{0,23}$') {
        throw "Invalid brand slug in active-brands.json: $Slug"
    }
    if ($seen.ContainsKey($Slug)) {
        throw "Duplicate brand slug in active-brands.json: $Slug"
    }
    $seen[$Slug] = $true

    $rulesPath = Join-Path $brandDir "$Slug.json"
    if (!(Test-Path -LiteralPath $rulesPath -PathType Leaf)) {
        throw "Missing brand rules file for active slug '$Slug': $rulesPath"
    }
    $rules = Get-Content -LiteralPath $rulesPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $version = [int]$rules.version
    if ($version -le 0) {
        throw "Invalid version ($version) in $rulesPath"
    }
    $rulesVehicleType = 'car'
    if ($rules.PSObject.Properties.Name -contains 'vehicle_type' -and $null -ne $rules.vehicle_type) {
        $rulesVehicleType = ([string]$rules.vehicle_type).Trim().ToLowerInvariant()
        if ($rulesVehicleType -notin @('car', 'two_wheel')) {
            throw "Invalid vehicle_type '$rulesVehicleType' in $rulesPath"
        }
    }
    if ($ManifestItem.DeclaredVehicleType -and ($ManifestItem.DeclaredVehicleType -ne $rulesVehicleType)) {
        throw "vehicle_type mismatch for '$Slug': active-brands.json declares '$($ManifestItem.DeclaredVehicleType)' vs rules '$rulesVehicleType'."
    }
    $effectiveMinPhone = if ($rules.PSObject.Properties.Name -contains 'minPhoneVersionCode' -and $null -ne $rules.minPhoneVersionCode) {
        [int]$rules.minPhoneVersionCode
    } else { 0 }
    if ($ManifestItem.DeclaredMinPhone -gt 0 -and $effectiveMinPhone -gt 0 -and ($ManifestItem.DeclaredMinPhone -ne $effectiveMinPhone)) {
        throw "minPhoneVersionCode mismatch for '$Slug': active-brands.json declares $($ManifestItem.DeclaredMinPhone) vs rules $effectiveMinPhone."
    }

    $packName = "$Slug-v$version.brandpack"
    $packPath = Join-Path $brandDir $packName
    $isSigned = Test-Path -LiteralPath $packPath -PathType Leaf

    if (!$isSigned -and !$IncludeUnsigned) {
        if ($Optional) {
            return $null
        }
        throw "Missing signed brand pack for active brand '$Slug' (version $version): $packPath"
    }

    return [pscustomobject]@{
        Slug                = $Slug
        BrandId             = [string]$rules.id
        Version             = $version
        VehicleType         = $rulesVehicleType
        MinPhoneVersionCode = $effectiveMinPhone
        Optional            = $Optional
        RulesPath           = $rulesPath
        PackName            = $packName
        PackPath            = $packPath
        IsSigned            = $isSigned
    }
}

foreach ($item in $requiredItems) {
    $resolved = Resolve-BrandEntry -ManifestItem $item -Optional $false
    if ($null -ne $resolved) { $entries += $resolved }
}
foreach ($item in $optionalItems) {
    $resolved = Resolve-BrandEntry -ManifestItem $item -Optional $true
    if ($null -ne $resolved) { $entries += $resolved }
}

return $entries
