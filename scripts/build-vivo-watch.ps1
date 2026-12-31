param(
    [string]$BlueOsStudio = '',
    [ValidateSet('watch', 'watch-round', 'watch-square')]
    [string]$DeviceType = 'watch',
    [switch]$Lite,
    [switch]$Release,
    [switch]$PushToPhone,
    [string]$Serial = ''
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$watchDir = Join-Path $projectRoot 'vivo\watch'

# 1. Resolve BlueOS Studio installation and bundled Node / blueos-pack
$candidates = @()
if ($BlueOsStudio) { $candidates += $BlueOsStudio }
if ($env:BLUEOS_STUDIO_HOME) { $candidates += $env:BLUEOS_STUDIO_HOME }
$candidates += @(
    (Join-Path $env:LOCALAPPDATA 'Programs\BlueOS Studio'),
    (Join-Path $env:LOCALAPPDATA 'Programs\BlueOSStudio'),
    'C:\Program Files\BlueOS Studio',
    'D:\DevTools\BlueOSStudio'
)

$resolvedStudio = $null
foreach ($candidate in $candidates) {
    if ($candidate -and (Test-Path -LiteralPath (Join-Path $candidate 'resources\app\extensions\blueos-debugger\node_modules\blueos-pack\bin\index.js'))) {
        $resolvedStudio = $candidate
        break
    }
}

$nodeCmd = Get-Command node -ErrorAction SilentlyContinue
if ($resolvedStudio) {
    $extRoot = Join-Path $resolvedStudio 'resources\app\extensions\blueos-debugger'
    $nodeBin = Join-Path $extRoot 'media\node\node.exe'
    $packScript = Join-Path $extRoot 'node_modules\blueos-pack\bin\index.js'
} else {
    throw '未找到 BlueOS Studio（需包含 blueos-pack）。请通过 -BlueOsStudio "安装目录" 或环境变量 BLUEOS_STUDIO_HOME 指定路径（可从 https://blueos.vivo.com/develop 免费下载）。'
}

$testNode = if ($nodeCmd) { $nodeCmd.Source } else { $nodeBin }
& $testNode (Join-Path $PSScriptRoot 'sync-wear-session-core.mjs') --check
if ($LASTEXITCODE -ne 0) { throw '蓝河共享会话核心未同步，请先运行 node scripts/sync-wear-session-core.mjs。' }

Push-Location $watchDir
try {
    & $testNode --test (Get-ChildItem -Path 'test/*.test.mjs' -File).FullName
    if ($LASTEXITCODE -ne 0) { throw '蓝河手表端单元测试未通过。' }
} finally {
    Pop-Location
}

# 2. blueos-pack rejects paths containing spaces; stage into a space-free temporary directory.
$tempBase = [System.IO.Path]::GetTempPath()
if ($tempBase.Contains(' ')) {
    $tempBase = 'C:\Temp'
    New-Item -ItemType Directory -Force -Path $tempBase | Out-Null
}
$stageDir = Join-Path $tempBase ('pcc-vivo-watch-' + [Guid]::NewGuid().ToString('N'))

try {
    if ($Lite) {
        & $testNode (Join-Path $watchDir 'scripts\stage-lite.mjs') --dest $stageDir
        if ($LASTEXITCODE -ne 0) { throw '蓝河 Lite 目录裁剪失败。' }
    } else {
        New-Item -ItemType Directory -Force -Path $stageDir | Out-Null
        Copy-Item -LiteralPath (Join-Path $watchDir 'package.json') -Destination $stageDir
        Copy-Item -LiteralPath (Join-Path $watchDir 'src') -Destination $stageDir -Recurse
        if (Test-Path -LiteralPath (Join-Path $watchDir 'sign')) {
            Copy-Item -LiteralPath (Join-Path $watchDir 'sign') -Destination $stageDir -Recurse
        }
    }

    $modeFlag = if ($Release) { '--release' } else { '--debug' }
    $env:PATH = (Split-Path $nodeBin -Parent) + ';' + $env:PATH
    Push-Location $stageDir
    try {
        & $nodeBin $packScript build --device-type $DeviceType $modeFlag 2>&1 | Tee-Object -Variable packOutput
        if ($LASTEXITCODE -ne 0 -or ($packOutput -match '\[ERROR\]')) {
            throw 'blueos-pack 编译报错，已中止导出 RPK。'
        }
        if (!(Test-Path -LiteralPath 'dist')) {
            throw 'blueos-pack 未生成 dist 目录，请检查上方编译输出。'
        }
        $builtRpk = Get-ChildItem -LiteralPath 'dist' -Recurse -Filter '*.rpk' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (!$builtRpk) { throw '未在 dist 目录找到编译产物 .rpk。' }

        $manifest = Get-Content -LiteralPath (Join-Path $watchDir 'src\manifest.json') -Raw | ConvertFrom-Json
        $outDir = Join-Path $projectRoot 'artifacts\vivo'
        New-Item -ItemType Directory -Force -Path $outDir | Out-Null
        $liteSuffix = if ($Lite) { '-lite' } else { '' }
        $shapeSuffix = if ($DeviceType -eq 'watch') { '' } else { '-' + $DeviceType.Replace('watch-', '') }
        $outFile = Join-Path $outDir ("wrist-car-control-vivo{0}{1}-{2}.rpk" -f $liteSuffix, $shapeSuffix, $manifest.versionName)
        Copy-Item -LiteralPath $builtRpk.FullName -Destination $outFile -Force
        $hash = (Get-FileHash -LiteralPath $outFile -Algorithm SHA256).Hash.ToLowerInvariant()
        Write-Host ("Built BlueOS RPK: {0} ({1} bytes, sha256={2})" -f $outFile, (Get-Item -LiteralPath $outFile).Length, $hash)

        if ($PushToPhone) {
            $sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
            $adb = if ($sdkRoot) { Join-Path $sdkRoot 'platform-tools\adb.exe' } else { 'adb' }
            $adbArgs = @()
            if ($Serial) { $adbArgs += @('-s', $Serial) }
            $remotePath = "/sdcard/Download/" + (Split-Path $outFile -Leaf)
            $adbArgs += @('push', $outFile, $remotePath)
            & $adb @adbArgs
            if ($LASTEXITCODE -ne 0) { throw 'ADB 推送 RPK 到手机失败。' }
            Write-Host ("Pushed to phone: {0} (use OrbitV to install onto watch)" -f $remotePath)
        }
    } finally {
        Pop-Location
    }
} finally {
    Remove-Item -LiteralPath $stageDir -Recurse -Force -ErrorAction SilentlyContinue
}
