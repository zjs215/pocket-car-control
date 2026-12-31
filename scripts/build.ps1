param(
    [switch]$IncludeVelaIconVariants,
    [switch]$FailOnSizeBudget,
    [switch]$IncludeInstaller,
    [switch]$RequireV3Rotation,
    [ValidateSet('Release', 'Debug')]
    [string]$Variant = 'Release'
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'prepare.ps1')

& node (Join-Path $PSScriptRoot 'sync-wear-session-core.mjs') --check
if ($LASTEXITCODE -ne 0) { throw 'Wearable shared session core drift check failed.' }

$variantLower = $Variant.ToLowerInvariant()
Push-Location (Join-Path $project 'android')
try {
    if ($Variant -eq 'Release') {
        & .\gradlew.bat :app:assembleRelease :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintRelease :watch:assembleRelease :watch:testDebugUnitTest :watch:testReleaseUnitTest :watch:lintRelease
    } else {
        & .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :watch:assembleDebug :watch:testDebugUnitTest :watch:lintDebug
    }
    if ($LASTEXITCODE -ne 0) { throw 'Android build or tests failed.' }
} finally {
    Pop-Location
}

if ($Variant -eq 'Release') {
    & (Join-Path $PSScriptRoot 'sign-apk-v3-rotation.ps1') -ApkPaths @(
        (Join-Path $project 'android\app\build\outputs\apk\release\app-release.apk'),
        (Join-Path $project 'android\watch\build\outputs\apk\release\watch-release.apk')
    ) -RequireV3Rotation:$RequireV3Rotation
}

$bandDir = Join-Path $project 'band'
Push-Location $bandDir
try {
    & npm.cmd ci --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw 'Vela dependency installation failed.' }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Vela build failed.' }
    & npm.cmd run build:lite
    if ($LASTEXITCODE -ne 0) { throw 'Vela lite build failed.' }
    & node --test test/garage.test.cjs test/garage-lite.test.cjs test/lynkco-regression.test.cjs test/protocol-contract.test.cjs
    if ($LASTEXITCODE -ne 0) { throw 'Vela protocol or control tests failed.' }
} finally {
    Pop-Location
}

$vivoWatchDir = Join-Path $project 'vivo\watch'
if (Test-Path -LiteralPath (Join-Path $vivoWatchDir 'package.json')) {
    Push-Location $vivoWatchDir
    try {
        & node --test test/runtime-guards.test.mjs test/frames-and-vectors.test.mjs test/ble-server.test.mjs test/garage-controller.test.mjs test/lite-build.test.mjs test/protocol-contract.test.mjs test/car-image-cache.test.mjs
        if ($LASTEXITCODE -ne 0) { throw 'BlueOS watch protocol or UI controller tests failed.' }
    } finally {
        Pop-Location
    }
}

$zeppDir = Join-Path $project 'zepp'
if (Test-Path -LiteralPath (Join-Path $zeppDir 'package.json')) {
    Push-Location $zeppDir
    try {
        & node --test test/side-bridge.test.mjs test/zepp-garage-controller.test.mjs test/protocol-contract.test.mjs
        if ($LASTEXITCODE -ne 0) { throw 'Zepp OS watch protocol or UI controller tests failed.' }
    } finally {
        Pop-Location
    }
}

$huaweiWatchDir = Join-Path $project 'huawei\watch-lite'
if (Test-Path -LiteralPath (Join-Path $huaweiWatchDir 'package.json')) {
    & node (Join-Path $PSScriptRoot 'build-huawei-watch.mjs') --validate-only
    if ($LASTEXITCODE -ne 0) { throw 'Huawei Lite Wearable validation or unit tests failed.' }
}

$manifest = Get-Content -LiteralPath (Join-Path $project 'band\src\manifest.json') -Raw | ConvertFrom-Json
$liteVersion = Get-Content -LiteralPath (Join-Path $bandDir 'lite-version.json') -Raw | ConvertFrom-Json
$artifacts = Join-Path $project ('artifacts\v' + $manifest.versionName)
New-Item -ItemType Directory -Force -Path $artifacts | Out-Null
$rpk = '{0}.debug.{1}.rpk' -f $manifest.package,$manifest.versionName
$liteRpk = '{0}.lite.{1}.rpk' -f $manifest.package,$liteVersion.versionName
$packages = [ordered]@{
    'pocket-car-control.apk' = Join-Path $project ("android\app\build\outputs\apk\{0}\app-{0}.apk" -f $variantLower)
    'wrist-car-control-watch.apk' = Join-Path $project ("android\watch\build\outputs\apk\{0}\watch-{0}.apk" -f $variantLower)
    'wrist-car-control.rpk' = Join-Path $bandDir "dist\$rpk"
    'wrist-car-control-lite.rpk' = Join-Path $bandDir "dist\$liteRpk"
}
foreach ($bp in @(& (Join-Path $PSScriptRoot 'Get-ActiveBrandPacks.ps1'))) {
    $packages[$bp.PackName] = $bp.PackPath
}
$checksums = foreach ($name in $packages.Keys) {
    $target = Join-Path $artifacts $name
    Copy-Item -LiteralPath $packages[$name] -Destination $target -Force
    '{0}  {1}' -f (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant(), $name
}
Set-Content -LiteralPath (Join-Path $artifacts 'SHA256SUMS.txt') -Value $checksums -Encoding Ascii
if ($IncludeVelaIconVariants) {
    & node (Join-Path $bandDir 'scripts\build-icon-variants.cjs') (Join-Path $artifacts 'icons')
    if ($LASTEXITCODE -ne 0) { throw 'Vela icon variant builds failed.' }
}
Get-ChildItem -LiteralPath $artifacts -File | Select-Object Name,Length

# Phone APK size is logged purely for visibility (no size budget gate on pocket-car-control.apk).
$phoneApkFile = Join-Path $artifacts 'pocket-car-control.apk'
if (Test-Path -LiteralPath $phoneApkFile) {
    $phoneKb = [math]::Round(((Get-Item -LiteralPath $phoneApkFile).Length) / 1KB, 1)
    Write-Host ("Package size: pocket-car-control.apk = {0} KB (no size limit)" -f $phoneKb)
}

# Wearable package size budget monitoring (bytes).
$sizeBudgets = [ordered]@{
    'wrist-car-control-watch.apk'  = 4MB
    'wrist-car-control.rpk'        = 1536KB
    'wrist-car-control-lite.rpk'   = 512KB
}
$overBudget = @()
foreach ($name in $sizeBudgets.Keys) {
    $file = Join-Path $artifacts $name
    if (-not (Test-Path -LiteralPath $file)) { continue }
    $bytes = (Get-Item -LiteralPath $file).Length
    $limit = $sizeBudgets[$name]
    $kb = [math]::Round($bytes / 1KB, 1)
    $limitKb = [math]::Round($limit / 1KB, 1)
    if ($bytes -gt $limit) {
        $msg = "Size budget exceeded: $name is ${kb} KB (limit ${limitKb} KB)"
        Write-Warning $msg
        $overBudget += $msg
    } else {
        Write-Host ("Size budget OK: {0} = {1} KB (limit {2} KB)" -f $name, $kb, $limitKb)
    }
}
if ($FailOnSizeBudget -and $overBudget.Count -gt 0) {
    throw ("Build artifact size budget exceeded:`n" + ($overBudget -join "`n"))
}

if ($IncludeInstaller) {
    & (Join-Path $PSScriptRoot 'build-installer.ps1') -PackageDirectory $artifacts -Variant $Variant
}
