# Run after build.ps1 -IncludeInstaller. Verifies mirror bundle excludes brand packs and built APKs are non-debuggable.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$manifest = Get-Content -LiteralPath "$root/band/src/manifest.json" -Raw | ConvertFrom-Json
$tag = 'v' + $manifest.versionName
$installer = Get-Content -LiteralPath "$root/android/installer/build/outputs/apk/release/output-metadata.json" -Raw | ConvertFrom-Json
$installerVersion = $installer.elements[0].versionName
$installerTag = 'installer-v' + $installerVersion

$aaptCmd = Get-Command aapt -ErrorAction SilentlyContinue
$aapt = if ($aaptCmd) { $aaptCmd.Source } else { $null }
if (!$aapt) {
    $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    if ($env:LOCALAPPDATA) { $sdkRoots += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    foreach ($sdkRoot in $sdkRoots) {
        $buildToolsDir = if ($sdkRoot) { Join-Path $sdkRoot 'build-tools' } else { $null }
        if ($buildToolsDir -and (Test-Path -LiteralPath $buildToolsDir)) {
            $candidate = Get-ChildItem -LiteralPath $buildToolsDir -Recurse -File -ErrorAction SilentlyContinue |
                Where-Object { @('aapt.exe', 'aapt') -contains $_.Name } |
                Sort-Object FullName -Descending | Select-Object -First 1
            if ($candidate) { $aapt = $candidate.FullName; break }
        }
    }
}
if (!$aapt) {
    throw 'aapt not found; set ANDROID_HOME or add build-tools to PATH to verify release APKs.'
}
$releaseApks = @(
    "$root/artifacts/v$($manifest.versionName)/pocket-car-control.apk",
    "$root/artifacts/v$($manifest.versionName)/wrist-car-control-watch.apk",
    "$root/artifacts/installer-v$installerVersion/wrist-car-control-installer.apk"
)
foreach ($apk in $releaseApks) {
    if (!(Test-Path -LiteralPath $apk -PathType Leaf)) {
        throw "Expected release APK is missing: $apk"
    }
    $badging = (& $aapt dump badging $apk 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { throw "aapt dump badging failed for $apk`n$badging" }
    $xmlTree = (& $aapt dump xmltree $apk AndroidManifest.xml 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { throw "aapt dump xmltree failed for $apk`n$xmlTree" }
    if (($badging -match '(?m)^application-debuggable\b') -or
        ($xmlTree -match 'android:debuggable\(0x0101000f\)=\(type 0x12\)0xffffffff')) {
        throw "Release APK must not have android:debuggable=true: $apk"
    }
}

$output = Join-Path $root 'artifacts/brand-pack-preview'
if (Test-Path -LiteralPath $output) {
    Remove-Item -LiteralPath $output -Recurse -Force
}
$mockVivoTag = 'vivo-v9.9.9'
$mockVivoDir = Join-Path $root "artifacts/$mockVivoTag"
New-Item -ItemType Directory -Force -Path $mockVivoDir | Out-Null
try {
    [IO.File]::WriteAllText((Join-Path $mockVivoDir 'wrist-car-control-vivo-9.9.9.rpk'), 'mock-vivo-std-rpk')
    [IO.File]::WriteAllText((Join-Path $mockVivoDir 'wrist-car-control-vivo-lite-9.9.9.rpk'), 'mock-vivo-lite-rpk')
    $stdHash = (Get-FileHash -LiteralPath (Join-Path $mockVivoDir 'wrist-car-control-vivo-9.9.9.rpk') -Algorithm SHA256).Hash.ToLowerInvariant()
    $liteHash = (Get-FileHash -LiteralPath (Join-Path $mockVivoDir 'wrist-car-control-vivo-lite-9.9.9.rpk') -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllLines((Join-Path $mockVivoDir 'SHA256SUMS.txt'), @(
        "$stdHash  wrist-car-control-vivo-9.9.9.rpk",
        "$liteHash  wrist-car-control-vivo-lite-9.9.9.rpk"
    ), [Text.Encoding]::ASCII)
    $mockPreviewTag = 'phone-v9.9.9-rc.1'
    $mockPreviewDir = Join-Path $root "artifacts/$mockPreviewTag"
    New-Item -ItemType Directory -Force -Path $mockPreviewDir | Out-Null
    [IO.File]::WriteAllText((Join-Path $mockPreviewDir 'pocket-car-control.apk'), 'mock-preview-phone-apk')
    $previewHash = (Get-FileHash -LiteralPath (Join-Path $mockPreviewDir 'pocket-car-control.apk') -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllLines((Join-Path $mockPreviewDir 'SHA256SUMS.txt'), @("$previewHash  pocket-car-control.apk"), [Text.Encoding]::ASCII)
    [IO.File]::WriteAllText((Join-Path $mockPreviewDir 'PREVIEW-META.json'), '{"versionCode":999,"previewBadge":"RC1","minInstallerCode":103,"knownRisks":"preview-isolation-test"}', [Text.Encoding]::UTF8)

    $mockOcrDir = Join-Path $root 'artifacts/mock-ocr-source'
    New-Item -ItemType Directory -Force -Path (Join-Path $mockOcrDir 'v1.0.0') | Out-Null
    $mockOcrPackPath = Join-Path $mockOcrDir 'v1.0.0/parking-ocr-arm64-v8a.ocrpack'
    # Valid ZIP local file header PK\x03\x04 + payload
    $zipBytes = [byte[]]@(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x00, 0x00, 0x6F, 0x63, 0x72)
    [IO.File]::WriteAllBytes($mockOcrPackPath, $zipBytes)
    $mockOcrSha = (Get-FileHash -LiteralPath $mockOcrPackPath -Algorithm SHA256).Hash.ToLowerInvariant()
    $mockOcrManifest = @{
        schema = 1
        engineId = 'rapidocr-ncnn-zh'
        version = '1.0.0'
        minPhoneVersionCode = 242
        abi = 'arm64-v8a'
        size = $zipBytes.Length
        sha256 = $mockOcrSha
        downloadUrl = 'https://otrong.com/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack'
        entryClass = 'com.otrong.carcontrol.ocr.OcrPackEntry'
    } | ConvertTo-Json -Depth 4
    [IO.File]::WriteAllText((Join-Path $mockOcrDir 'latest.json'), $mockOcrManifest, (New-Object System.Text.UTF8Encoding($false)))

    & "$PSScriptRoot/publish-cf-pages.ps1" -CompanionTag $tag -InstallerTag $installerTag -VivoTag $mockVivoTag -PreviewTags @($mockPreviewTag) -OcrSourceDir $mockOcrDir -RequireOcr -OutputDir $output
} finally {
    Remove-Item -LiteralPath $mockVivoDir -Recurse -Force -ErrorAction SilentlyContinue
    if ($mockPreviewDir) { Remove-Item -LiteralPath $mockPreviewDir -Recurse -Force -ErrorAction SilentlyContinue }
    if ($mockOcrDir) { Remove-Item -LiteralPath $mockOcrDir -Recurse -Force -ErrorAction SilentlyContinue }
}
$ocrOutManifest = Get-Content -LiteralPath "$output/ocr/latest.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if ($ocrOutManifest.downloadUrl -ne 'https://car.otrong.com/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack') {
    throw "Expected ocr/latest.json downloadUrl to point to car.otrong.com, got $($ocrOutManifest.downloadUrl)"
}
if (!(Test-Path -LiteralPath "$output/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack" -PathType Leaf)) {
    throw 'Expected ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack in Cloudflare Pages mirror output.'
}
$cfHeadersOut = Get-Content -LiteralPath "$output/_headers" -Raw -Encoding UTF8
if (!$cfHeadersOut.Contains('/ocr/latest.json') -or !$cfHeadersOut.Contains('/ocr/v:version/*.ocrpack')) {
    throw 'Expected /ocr/latest.json and /ocr/v:version/*.ocrpack rules in mirror _headers.'
}
$previewManifest = Get-Content -LiteralPath "$output/updates/preview.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if (!$previewManifest.active -or @($previewManifest.releases).Count -ne 1 -or $previewManifest.releases[0].tag_name -ne 'phone-v9.9.9-rc.1' -or $previewManifest.releases[0].version_code -ne 999) {
    throw 'updates/preview.json must expose active phone-v9.9.9-rc.1 with version_code 999.'
}
$vivoManifest = Get-Content -LiteralPath "$output/vivo/latest.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if (@($vivoManifest.assets).Count -ne 2 -or
    $vivoManifest.assets[0].name -ne 'wrist-car-control-vivo-9.9.9.rpk' -or
    $vivoManifest.assets[1].name -ne 'wrist-car-control-vivo-lite-9.9.9.rpk') {
    throw 'vivo/latest.json must list Standard RPK first and Lite RPK second.'
}
$html = Get-Content -LiteralPath "$output/index.html" -Raw
foreach ($pkg in 'wrist-car-control-installer.apk', 'pocket-car-control.apk', 'wrist-car-control-watch.apk', 'wrist-car-control.rpk', 'wrist-car-control-lite.rpk', 'wrist-car-control-vivo-9.9.9.rpk', 'wrist-car-control-vivo-lite-9.9.9.rpk') {
    if (!$html.Contains($pkg)) {
        throw "Mirror index.html is missing core package link: $pkg"
    }
}
if ($html -match '(?i)cloudflare') {
    throw 'Mirror index.html must not expose Cloudflare branding copy.'
}
if ($html.Contains('.brandpack')) {
    throw 'Mirror index.html must not expose .brandpack download links (managed via in-app Brand Resource Center).'
}
if (@(Get-ChildItem -Path $output -Filter '*.brandpack' -Recurse -File).Count -gt 0) {
    throw 'Mirror output directory must not bundle .brandpack files.'
}
foreach ($file in 'latest.json', 'updates/latest.json', 'installer/latest.json') {
    if ((Get-Content -LiteralPath "$output/$file" -Raw).Contains('.brandpack')) {
        throw "Brand pack leaked into application updates: $file"
    }
}
foreach ($copy in '车控安装助手', '口袋车控手机端', '普通版 RPK', 'Lite RPK', '穿戴版 APK', '品牌资源中心') {
    if (!$html.Contains($copy)) {
        throw "Mirror index.html is missing expected copy: $copy"
    }
}
foreach ($file in 'latest.json', 'updates/latest.json', 'installer/latest.json') {
    $manifestText = Get-Content -LiteralPath "$output/$file" -Raw
    if ($manifestText.Contains('wrist-car-control-vivo-')) {
        throw "Experimental vivo package leaked into application updates: $file"
    }
    if ($manifestText.Contains('wrist-car-control-zepp-')) {
        throw "Experimental zepp package leaked into application updates: $file"
    }
    if ($manifestText -match '-rc\.\d+') {
        throw "Preview RC package leaked into stable manifest: $file"
    }
}

$activePacks = @(& "$PSScriptRoot/Get-ActiveBrandPacks.ps1")
if ($activePacks.Count -lt 19) {
    throw "Expected at least 19 active brand packs from active-brands.json, got $($activePacks.Count)."
}
if ((@($activePacks | ForEach-Object { $_.Slug })) -notcontains 'leapmotor') {
    throw 'Relisted brand leapmotor must appear in active brand packs.'
}
$previewCenter = Join-Path $root 'artifacts/brand-center-preview-check'
if (Test-Path -LiteralPath $previewCenter) {
    Remove-Item -LiteralPath $previewCenter -Recurse -Force
}
& "$PSScriptRoot/build-brand-center.ps1" -Mode preview -OutputDir $previewCenter
$previewCatalog = Get-Content -LiteralPath "$previewCenter/brands/catalog.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if (@($previewCatalog.brands).Count -ne $activePacks.Count) {
    throw "Preview catalog brand count ($(@($previewCatalog.brands).Count)) does not match active packs ($($activePacks.Count))."
}
$foregroundTag = [regex]::Unescape('\u9700\u8df3\u5b98\u65b9App\uff08\u89e3\u9501/\u8bed\u97f3\uff09')
foreach ($fgSlug in 'leapmotor', 'chery', 'roewe', 'jetour', 'cheryqq', 'freelander', 'nio', 'gwm') {
    $fgBrand = @($previewCatalog.brands | Where-Object { $_.id -eq $fgSlug })[0]
    if (!$fgBrand -or ($fgBrand.features -notcontains $foregroundTag)) {
        throw "Foreground-launch brand '$fgSlug' is missing required catalog feature tag '$foregroundTag'."
    }
}
