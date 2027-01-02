param(
    [ValidateSet('preview', 'release')]
    [string]$Mode = 'preview',
    [switch]$Release,
    [string]$Key,
    [string]$OutputDir,
    [string]$WebsiteRoot,
    [string[]]$CertificateSha256,
    [string]$ReleaseConfigPath,
    [string]$ApkPath,
    [switch]$SkipSign
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$activeBrandItems = if ($Key -and !$SkipSign) {
    @(& (Join-Path $PSScriptRoot 'Get-ActiveBrandPacks.ps1') -IncludeUnsigned)
} else {
    @(& (Join-Path $PSScriptRoot 'Get-ActiveBrandPacks.ps1'))
}
$brands = @($activeBrandItems | ForEach-Object { $_.Slug })
$catalogBrands = @()
$date = if ($env:SOURCE_DATE_EPOCH) { [DateTimeOffset]::FromUnixTimeSeconds([long]$env:SOURCE_DATE_EPOCH) } else { [DateTimeOffset]::UtcNow }

# Keep localized literals ASCII-escaped so Windows PowerShell 5.1 never misdecodes UTF-8 without BOM as ANSI/CP1252.
$labelVehicleStatus = [regex]::Unescape('\u8f66\u51b5')               # 车况
$labelForegroundLaunch = [regex]::Unescape('\u9700\u8df3\u5b98\u65b9App\uff08\u89e3\u9501/\u8bed\u97f3\uff09') # 需跳官方App（解锁/语音）
$labelVoice = [regex]::Unescape('\u8bed\u97f3')                       # 语音
$labelQuickTiles = [regex]::Unescape('\u5feb\u6377\u78c1\u8d34')      # 快捷磁贴
$statusTrial = [regex]::Unescape('\u8bd5\u7528')                      # 试用
$ownerButtonStateLabels = @(
    @{ key = 'locked';       label = [regex]::Unescape('\u8f66\u9501') },                # 车锁
    @{ key = 'climateOff';   label = [regex]::Unescape('\u7a7a\u8c03') },                # 空调
    @{ key = 'trunkOff';     label = [regex]::Unescape('\u540e\u5907\u7bb1') },          # 后备箱
    @{ key = 'find';         label = [regex]::Unescape('\u5bfb\u8f66') },                # 寻车
    @{ key = 'windowToggle'; label = [regex]::Unescape('\u5207\u6362\u8f66\u7a97') },   # 切换车窗
    @{ key = 'sentryOff';    label = [regex]::Unescape('\u54e8\u5175\u6a21\u5f0f') }    # 哨兵模式
)
$quickTileActionIds = @('lock', 'unlock', 'climate', 'trunk', 'seat_open', 'power_on', 'find', 'window_vent', 'window_open', 'defrost', 'engine', 'sunroof', 'sentry', 'heat', 'cool', 'purify')
$twoWheelAllowedActionIds = @('lock', 'unlock', 'power_on', 'engine', 'find', 'li_left', 'seat_open', 'trunk')

if ($Release) {
    if ($PSBoundParameters.ContainsKey('Mode') -and $Mode -ne 'release') {
        throw 'Cannot combine -Release with -Mode preview.'
    }
    $Mode = 'release'
}

if (!$OutputDir -and !$WebsiteRoot) { $OutputDir = Join-Path $root 'artifacts/brand-center' }
$targets = @()
if ($OutputDir) { $targets += $OutputDir }
if ($WebsiteRoot) { $targets += (Join-Path (Resolve-Path -LiteralPath $WebsiteRoot).Path 'public') }

function ConvertTo-CertSha256([string]$PemPath) {
    $pem = Get-Content -LiteralPath $PemPath -Raw -Encoding UTF8
    $base64 = ($pem -replace '-----BEGIN CERTIFICATE-----', '' -replace '-----END CERTIFICATE-----', '' -replace '\s', '')
    $der = [Convert]::FromBase64String($base64)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return [BitConverter]::ToString($sha.ComputeHash($der)).Replace('-', ':').ToUpperInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Resolve-BuildTool([string]$CommandName, [string[]]$FileNames) {
    $cmd = Get-Command $CommandName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    if ($env:LOCALAPPDATA) { $sdkRoots += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    foreach ($sdkRoot in $sdkRoots) {
        $buildToolsDir = if ($sdkRoot) { Join-Path $sdkRoot 'build-tools' } else { $null }
        if ($buildToolsDir -and (Test-Path -LiteralPath $buildToolsDir)) {
            $candidate = Get-ChildItem -LiteralPath $buildToolsDir -Recurse -File -ErrorAction SilentlyContinue |
                Where-Object { $FileNames -contains $_.Name } |
                Sort-Object FullName -Descending | Select-Object -First 1
            if ($candidate) { return $candidate.FullName }
        }
    }
    return $null
}

$fingerprintPattern = '^([0-9A-F]{2}:){31}[0-9A-F]{2}$'
$explicitCertProvided = $PSBoundParameters.ContainsKey('CertificateSha256')
$fingerprints = @()
if ($explicitCertProvided) {
    if ($null -eq $CertificateSha256 -or $CertificateSha256.Count -eq 0) {
        throw 'CertificateSha256 cannot be empty.'
    }
    foreach ($rawItem in $CertificateSha256) {
        if ([string]::IsNullOrWhiteSpace($rawItem)) {
            throw 'CertificateSha256 contains an empty fingerprint entry.'
        }
        foreach ($token in ($rawItem -split '[,\s]+' | Where-Object { $_ -ne '' })) {
            $normalized = $token.Trim().ToUpperInvariant()
            if ($normalized -notmatch $fingerprintPattern) {
                throw "CertificateSha256 must contain 32 colon-separated hex bytes: $token"
            }
            if ($fingerprints -contains $normalized) {
                throw "Duplicate certificate fingerprint: $normalized"
            }
            $fingerprints += $normalized
        }
    }
    if ($fingerprints.Count -eq 0) {
        throw 'CertificateSha256 cannot be empty.'
    }
}

$localCertPath = Join-Path $root '.local/certificate.pem'
$localDevFingerprint = if (Test-Path -LiteralPath $localCertPath -PathType Leaf) {
    ConvertTo-CertSha256 $localCertPath
} else { $null }

if ($Mode -eq 'release') {
    if (!$explicitCertProvided -or $fingerprints.Count -eq 0) {
        throw 'Release mode requires explicit verified -CertificateSha256 fingerprint(s); fallback to .local/certificate.pem is forbidden.'
    }
    if (!$ReleaseConfigPath) {
        $ReleaseConfigPath = Join-Path $root 'brand-packs/release-app-links.json'
    }
    if (!(Test-Path -LiteralPath $ReleaseConfigPath -PathType Leaf)) {
        throw "Missing release App Links config: $ReleaseConfigPath"
    }
    $releaseConfig = Get-Content -LiteralPath $ReleaseConfigPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $allowedRelease = @($releaseConfig.sha256CertFingerprints | ForEach-Object { ([string]$_).Trim().ToUpperInvariant() })
    $disallowedRelease = @($releaseConfig.disallowedFingerprints | ForEach-Object { ([string]$_).Trim().ToUpperInvariant() })
    if ($allowedRelease.Count -eq 0) {
        throw 'Release App Links config contains no allowed fingerprints.'
    }
    foreach ($fp in $fingerprints) {
        if ($disallowedRelease -contains $fp) {
            throw "Trial certificate fingerprint is forbidden in release mode: $fp"
        }
        if ($localDevFingerprint -and $fp -eq $localDevFingerprint -and ($allowedRelease -notcontains $fp)) {
            throw "Worktree development certificate fingerprint is forbidden in release mode: $fp"
        }
        if ($allowedRelease -notcontains $fp) {
            throw "Unverified certificate fingerprint is not in release allowlist: $fp"
        }
    }
    foreach ($expectedFp in $allowedRelease) {
        if ($fingerprints -notcontains $expectedFp) {
            throw "Missing required release certificate fingerprint: $expectedFp"
        }
    }
    if ($ApkPath) {
        if (!(Test-Path -LiteralPath $ApkPath -PathType Leaf)) { throw "Missing APK: $ApkPath" }
        $apksigner = Resolve-BuildTool 'apksigner' @('apksigner.bat', 'apksigner')
        if (!$apksigner) { throw 'apksigner not found; set ANDROID_HOME or add build-tools to PATH to verify -ApkPath.' }
        $certOut = (& $apksigner verify --print-certs $ApkPath 2>&1 | Out-String)
        if ($LASTEXITCODE -ne 0) { throw "apksigner failed for $ApkPath`n$certOut" }
        $apkDigests = @([regex]::Matches($certOut, 'SHA-256 digest:\s*([0-9a-fA-F]{64})') | ForEach-Object {
            $hex = $_.Groups[1].Value.ToUpperInvariant()
            (($hex -split '(.{2})' | Where-Object { $_ }) -join ':')
        } | Select-Object -Unique)
        if ($apkDigests.Count -eq 0) { throw "Could not extract SHA-256 certificate digest from $ApkPath" }
        foreach ($apkFp in $apkDigests) {
            if ($fingerprints -notcontains $apkFp) {
                throw "APK certificate fingerprint ($apkFp) does not match -CertificateSha256."
            }
        }

        $aapt = Resolve-BuildTool 'aapt' @('aapt.exe', 'aapt')
        if (!$aapt) { throw 'aapt not found; set ANDROID_HOME or add build-tools to PATH to verify release APK manifest.' }
        $badgingOut = (& $aapt dump badging $ApkPath 2>&1 | Out-String)
        if ($LASTEXITCODE -ne 0) { throw "aapt dump badging failed for $ApkPath`n$badgingOut" }
        $xmlTreeOut = (& $aapt dump xmltree $ApkPath AndroidManifest.xml 2>&1 | Out-String)
        if ($LASTEXITCODE -ne 0) { throw "aapt dump xmltree failed for $ApkPath`n$xmlTreeOut" }
        if (($badgingOut -match '(?m)^application-debuggable\b') -or
            ($xmlTreeOut -match 'android:debuggable\(0x0101000f\)=\(type 0x12\)0xffffffff')) {
            throw "Debuggable APK is forbidden in release mode: $ApkPath"
        }
    }
} else {
    if ($fingerprints.Count -eq 0) {
        if (!$localDevFingerprint) {
            throw 'Pass -CertificateSha256 or prepare .local/certificate.pem first.'
        }
        $fingerprints = @($localDevFingerprint)
    }
}

foreach ($slug in $brands) {
    $rulesPath = Join-Path $root "brand-packs/$slug.json"
    $rules = Get-Content -LiteralPath $rulesPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($rules.schema -notin @(2, 3)) { throw "$slug.json must use schema 2 or 3 for the resource center." }
    $vehicleType = 'car'
    if ($rules.PSObject.Properties.Name -contains 'vehicle_type' -and $null -ne $rules.vehicle_type) {
        $vehicleType = ([string]$rules.vehicle_type).Trim().ToLowerInvariant()
        if ($vehicleType -notin @('car', 'two_wheel')) {
            throw "$slug.json contains invalid vehicle_type: $vehicleType"
        }
    }
    if ($vehicleType -eq 'two_wheel' -and $rules.ownerButtons) {
        throw "$slug.json (two_wheel) cannot use four-wheel ownerButtons."
    }
    $version = [int]$rules.version
    $prefix = "$slug/v$version"
    $packName = "$slug-v$version.brandpack"
    $packPath = Join-Path $root "brand-packs/$packName"
    if ($Key -and !$SkipSign) {
        & "$PSScriptRoot/sign-brand-pack.ps1" -Rules $rulesPath -Key $Key -Output $packPath -AssetsRoot (Join-Path $root 'brand-packs/assets')
        if ($LASTEXITCODE -ne 0) { throw "Failed to sign $slug" }
    }
    if (!(Test-Path -LiteralPath $packPath -PathType Leaf)) { throw "Missing signed pack: $packPath" }
    $assetDir = Join-Path $root "brand-packs/assets/$prefix"
    $iconPath = Join-Path $assetDir 'icon.webp'
    $previewPath = Join-Path $assetDir 'preview.webp'
    $inlineIconBytes = $null
    if ($rules.schema -eq 3 -and ($rules.PSObject.Properties.Name -contains 'iconInline') -and ![string]::IsNullOrWhiteSpace([string]$rules.iconInline)) {
        $rawInline = ([string]$rules.iconInline).Trim()
        if ($rawInline -match '^data:image/(?:webp|png);base64,(.+)$') { $rawInline = $Matches[1] }
        $inlineIconBytes = [Convert]::FromBase64String(($rawInline -replace '\s', ''))
        if ($inlineIconBytes.Length -eq 0 -or $inlineIconBytes.Length -gt 12 * 1024) {
            throw "$slug iconInline exceeds 12 KiB limit."
        }
    }
    if ($rules.PSObject.Properties.Name -contains 'icon' -and $null -ne $rules.icon) {
        $iconRelative = [string]$rules.icon.path
        if ($iconRelative -ne "$prefix/icon.webp") { throw "$slug icon path must be $prefix/icon.webp" }
    } elseif (!$inlineIconBytes) {
        throw "$slug must declare icon or iconInline for the resource center."
    }
    if (Test-Path -LiteralPath $iconPath -PathType Leaf) {
        if ((Get-Item -LiteralPath $iconPath).Length -gt 128 * 1024) { throw "Brand asset exceeds 128 KiB: $iconPath" }
        $iconHash = (Get-FileHash -LiteralPath $iconPath -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($rules.icon -and ($iconHash -ne $rules.icon.sha256)) { throw "$slug icon digest does not match signed rules." }
    } elseif (!$inlineIconBytes) {
        throw "Missing brand asset: $iconPath"
    }
    if (Test-Path -LiteralPath $previewPath -PathType Leaf) {
        if ((Get-Item -LiteralPath $previewPath).Length -gt 128 * 1024) { throw "Brand asset exceeds 128 KiB: $previewPath" }
    } elseif (!$inlineIconBytes) {
        throw "Missing brand asset: $previewPath"
    }

    $features = @($labelVehicleStatus)
    $isForegroundLaunch = [bool]($rules.controls -and ($rules.controls.PSObject.Properties.Name -contains 'foregroundLaunch') -and ([bool]$rules.controls.foregroundLaunch))
    if ($isForegroundLaunch) {
        $features += $labelForegroundLaunch
    }
    $hasQuickTileAction = $false
    if ($rules.controls -and $rules.controls.actions) {
        foreach ($action in $rules.controls.actions) {
            $actId = [string]$action.id
            if ($vehicleType -eq 'two_wheel' -and ($twoWheelAllowedActionIds -notcontains $actId)) {
                throw "$slug.json (two_wheel) forbids four-wheel control action '$actId'."
            }
            $label = [string]$action.label
            if ($label -and ($features -notcontains $label)) { $features += $label }
            if (!$rules.ownerButtons -and ($quickTileActionIds -contains $actId)) {
                $hasQuickTileAction = $true
            }
        }
    } elseif ($rules.ownerButtons -and $rules.ownerButtons.icons) {
        $iconProps = @($rules.ownerButtons.icons.PSObject.Properties.Name)
        foreach ($item in $ownerButtonStateLabels) {
            if (($iconProps -contains $item.key) -and ($features -notcontains $item.label)) {
                $features += $item.label
            }
        }
        if (($iconProps -contains 'locked') -or ($iconProps -contains 'climateOff') -or ($iconProps -contains 'trunkOff') -or ($iconProps -contains 'find') -or ($iconProps -contains 'sentryOff')) {
            $hasQuickTileAction = $true
        }
    }
    if (($rules.controls -or $rules.ownerButtons) -and ($features -notcontains $labelVoice)) {
        $features += $labelVoice
    }
    if ($hasQuickTileAction -and ($features -notcontains $labelQuickTiles)) {
        $features += $labelQuickTiles
    }

    $entry = [ordered]@{
        id = $slug
        name = [string]$rules.name
        version = $version
        vehicle_type = $vehicleType
        minPhoneVersionCode = if ($rules.PSObject.Properties.Name -contains 'minPhoneVersionCode' -and $null -ne $rules.minPhoneVersionCode) { [int]$rules.minPhoneVersionCode } else { 0 }
        officialVersionName = if ($rules.PSObject.Properties.Name -contains 'officialVersionName' -and $null -ne $rules.officialVersionName) { [string]$rules.officialVersionName } else { '' }
        officialVersion = [long]$rules.officialVersion
        package = "$prefix/$slug.brandpack"
        icon = "$prefix/icon.webp"
        features = $features
        status = $statusTrial
        trial = $true
        foregroundLaunch = $isForegroundLaunch
        androidPackage = [string]$rules.packageName
    }
    $catalogBrands += $entry

    foreach ($target in $targets) {
        $versionDir = Join-Path $target "brands/$prefix"
        New-Item -ItemType Directory -Path $versionDir -Force | Out-Null
        Copy-Item -LiteralPath $packPath -Destination (Join-Path $versionDir "$slug.brandpack") -Force
        if (Test-Path -LiteralPath $iconPath -PathType Leaf) {
            Copy-Item -LiteralPath $iconPath -Destination (Join-Path $versionDir 'icon.webp') -Force
        } elseif ($inlineIconBytes) {
            [System.IO.File]::WriteAllBytes((Join-Path $versionDir 'icon.webp'), $inlineIconBytes)
        }
        if (Test-Path -LiteralPath $previewPath -PathType Leaf) {
            Copy-Item -LiteralPath $previewPath -Destination (Join-Path $versionDir 'preview.webp') -Force
        } elseif ($inlineIconBytes) {
            [System.IO.File]::WriteAllBytes((Join-Path $versionDir 'preview.webp'), $inlineIconBytes)
        }
    }
}

$catalog = [ordered]@{
    schema = 1
    generatedAt = $date.UtcDateTime.ToString('yyyy-MM-ddTHH:mm:ssZ')
    brands = $catalogBrands
}
$assetLinks = @(
    [ordered]@{
        relation = @('delegate_permission/common.handle_all_urls')
        target = [ordered]@{
            namespace = 'android_app'
            package_name = 'com.otrong.carcontrol.phone'
            sha256_cert_fingerprints = @($fingerprints)
        }
    }
)
$newBrandsJson = (($catalogBrands | ConvertTo-Json -Depth 8) -replace "`r`n", "`n")
foreach ($target in $targets) {
    New-Item -ItemType Directory -Path (Join-Path $target 'brands') -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $target '.well-known') -Force | Out-Null
    $catalogFile = Join-Path $target 'brands/catalog.json'
    $targetGeneratedAt = $catalog.generatedAt
    if (!$env:SOURCE_DATE_EPOCH -and (Test-Path -LiteralPath $catalogFile -PathType Leaf)) {
        try {
            $existingRaw = Get-Content -LiteralPath $catalogFile -Raw -Encoding UTF8
            $existingCatalog = $existingRaw | ConvertFrom-Json
            $existingBrandsJson = (($existingCatalog.brands | ConvertTo-Json -Depth 8) -replace "`r`n", "`n")
            if ($existingBrandsJson -eq $newBrandsJson -and $existingRaw -match '"generatedAt"\s*:\s*"([^"]+)"') {
                $targetGeneratedAt = $Matches[1]
            }
        } catch {
        }
    }
    $targetCatalog = [ordered]@{
        schema = 1
        generatedAt = $targetGeneratedAt
        brands = $catalogBrands
    }
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $catalogJson = (($targetCatalog | ConvertTo-Json -Depth 8) -replace "`r`n", "`n") + "`n"
    $assetLinksJson = ((ConvertTo-Json -InputObject $assetLinks -Depth 6) -replace "`r`n", "`n") + "`n"
    [System.IO.File]::WriteAllText($catalogFile, $catalogJson, $utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $target '.well-known/assetlinks.json'), $assetLinksJson, $utf8NoBom)
    Write-Output "Wrote brand center ($Mode mode) to $target"
}
Write-Output ("Catalog: " + (($catalogBrands | ForEach-Object { "$($_.id) v$($_.version)" }) -join ', '))