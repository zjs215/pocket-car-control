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
& "$PSScriptRoot/publish-cf-pages.ps1" -CompanionTag $tag -InstallerTag $installerTag -OutputDir $output
$html = Get-Content -LiteralPath "$output/index.html" -Raw
foreach ($pkg in 'wrist-car-control-installer.apk', 'pocket-car-control.apk', 'wrist-car-control-watch.apk', 'wrist-car-control.rpk', 'wrist-car-control-lite.rpk') {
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
foreach ($fgSlug in 'leapmotor', 'chery') {
    $fgBrand = @($previewCatalog.brands | Where-Object { $_.id -eq $fgSlug })[0]
    if (!$fgBrand -or ($fgBrand.features -notcontains $foregroundTag)) {
        throw "Foreground-launch brand '$fgSlug' is missing required catalog feature tag '$foregroundTag'."
    }
}
