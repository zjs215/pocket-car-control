param(
    [string]$BaseUrl = 'https://car.otrong.com',
    [string]$OutputDir,
    [string]$ArtifactsDir,
    [string]$CompanionTag,
    [string]$InstallerTag,
    [string[]]$ArchiveTags = @(),
    [string]$VivoTag
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (!$ArtifactsDir) { $ArtifactsDir = Join-Path $project 'artifacts' }
if (!$CompanionTag) {
    $manifest = Get-Content -LiteralPath (Join-Path $project 'band\src\manifest.json') -Raw | ConvertFrom-Json
    $CompanionTag = 'v' + $manifest.versionName
}
if ($CompanionTag -notmatch '^v\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid companion release tag.' }
$installerName = 'wrist-car-control-installer.apk'
if (!$InstallerTag) {
    $bundledInstaller = Join-Path $ArtifactsDir "$CompanionTag/$installerName"
    if (!(Test-Path -LiteralPath $bundledInstaller -PathType Leaf)) {
        throw 'Set -InstallerTag to the separately published installer release.'
    }
    $InstallerTag = $CompanionTag
}
if ($InstallerTag -notmatch '^(installer-)?v\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid installer release tag.' }
$tag = $CompanionTag
$version = $tag.Substring(1)

if (!$OutputDir) {
    $OutputDir = Join-Path $project 'artifacts\cf-pages'
}
$base = $BaseUrl.TrimEnd('/')
function Copy-VerifiedRelease([string]$ReleaseTag, [string[]]$Required) {
    $artifacts = Join-Path $ArtifactsDir $ReleaseTag
    $versionDir = Join-Path $OutputDir $ReleaseTag
    $checksumFile = Join-Path $artifacts 'SHA256SUMS.txt'
    New-Item -ItemType Directory -Path $versionDir -Force | Out-Null
    $assets = foreach ($line in Get-Content -LiteralPath $checksumFile) {
        if ($line -notmatch '^([a-fA-F0-9]{64})\s+([a-zA-Z0-9][a-zA-Z0-9_.-]+\.(apk|rpk|zip|brandpack))$') {
            throw "Invalid checksum line in $checksumFile"
        }
        $digest = $Matches[1].ToLowerInvariant()
        $name = $Matches[2]
        $file = Get-Item -LiteralPath (Join-Path $artifacts $name)
        if ((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash -ine $digest) {
            throw "Checksum mismatch for $ReleaseTag/$name"
        }
        if ($name -like '*.brandpack') {
            continue
        }
        Copy-Item -LiteralPath $file.FullName -Destination $versionDir -Force
        [ordered]@{
            name = $name
            size = [int64]$file.Length
            state = 'uploaded'
            digest = 'sha256:' + $digest
            browser_download_url = "$base/$ReleaseTag/$name"
        }
    }
    foreach ($name in $Required) {
        if ($name -notin @($assets | ForEach-Object { $_.name })) { throw "Missing $ReleaseTag/$name" }
    }
    Copy-Item -LiteralPath $checksumFile -Destination $versionDir -Force
    return $assets
}

$companionNames = @('pocket-car-control.apk','wrist-car-control-watch.apk','wrist-car-control.rpk','wrist-car-control-lite.rpk')
$assets = @(Copy-VerifiedRelease $tag @($companionNames[0]))
$iconAsset = 'vela-icon-variants.zip'
$iconTags = @{}
if ($iconAsset -in $assets.name) {
    $iconTags[$tag] = $true
    $assets = @($assets | Where-Object { $_.name -ne $iconAsset })
}
if ($InstallerTag -eq $tag) {
    $installerAssets = @($assets | Where-Object { $_.name -eq $installerName })
    if ($installerAssets.Count -ne 1) { throw "Missing $InstallerTag/$installerName" }
} else {
    $assets = @($assets | Where-Object { $_.name -in $companionNames })
    $installerAssets = @(Copy-VerifiedRelease $InstallerTag @($installerName) | Where-Object { $_.name -eq $installerName })
}
$channelReleases = @()
foreach ($archiveTag in ($ArchiveTags | Select-Object -Unique)) {
    if ($archiveTag -eq $tag -or $archiveTag -eq $InstallerTag) { continue }
    if ($archiveTag -notmatch '^(installer-|phone-|wear-)?v\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid archive release tag.' }
    $required = switch -Regex ($archiveTag) {
        '^installer-' { $installerName }
        '^phone-' { $companionNames[0] }
        '^v' { $companionNames }
    }
    $archivedAssets = @(Copy-VerifiedRelease $archiveTag $required)
    if ($archiveTag -match '^(phone|wear)-') {
        if ($archiveTag.StartsWith('wear-') -and $iconAsset -in $archivedAssets.name) {
            $iconTags[$archiveTag] = $true
        }
        $targetNames = if ($archiveTag.StartsWith('phone-')) { $companionNames[0] } else { $companionNames[1..3] }
        $channelAssets = @($archivedAssets | Where-Object { $_.name -in $targetNames })
        if ($channelAssets.Count -eq 0) { throw "No compatible packages in $archiveTag" }
        $notesFile = Join-Path (Join-Path $ArtifactsDir $archiveTag) 'RELEASE-NOTES.md'
        $channelNotes = if (Test-Path -LiteralPath $notesFile -PathType Leaf) {
            Get-Content -LiteralPath $notesFile -Raw
        } else { '' }
        $channelReleases += [ordered]@{
            tag_name = $archiveTag
            name = $archiveTag
            draft = $false
            prerelease = $false
            body = $channelNotes
            assets = $channelAssets
        }
    }
}

$notes = ''
$changelogPath = Join-Path $project 'CHANGELOG.md'
if (Test-Path -LiteralPath $changelogPath -PathType Leaf) {
    $changelog = Get-Content -LiteralPath $changelogPath -Raw
    $pattern = "(?ms)^## $([regex]::Escape($version))\r?\n\r?\n(.*?)(?=\r?\n## |\z)"
    if ($changelog -match $pattern) {
        $notes = $Matches[1].Trim()
    }
}
if (!$notes) {
    $companionNotesFile = Join-Path (Join-Path $ArtifactsDir $tag) 'RELEASE-NOTES.md'
    if (Test-Path -LiteralPath $companionNotesFile -PathType Leaf) {
        $notes = (Get-Content -LiteralPath $companionNotesFile -Raw).Trim()
    }
}

$release = [ordered]@{
    tag_name = $tag
    name = $tag
    draft = $false
    prerelease = $false
    body = $notes
    assets = $assets
}
$latestJson = $release | ConvertTo-Json -Depth 5
[IO.File]::WriteAllText((Join-Path $OutputDir 'latest.json'), $latestJson, (New-Object System.Text.UTF8Encoding($false)))

$updateDir = Join-Path $OutputDir 'updates'
New-Item -ItemType Directory -Path $updateDir -Force | Out-Null
$byVersion = @(@($release) + $channelReleases | Sort-Object `
    @{Expression = { [version]($_.tag_name -replace '^(phone-|wear-)?v', '') }; Descending = $true},
    @{Expression = { $_.tag_name -notmatch '^v' }; Descending = $false})
$shownAssets = @{}
foreach ($entry in $byVersion) {
    foreach ($asset in $entry.assets) {
        if (!$shownAssets.ContainsKey($asset.name)) {
            $shownAssets[$asset.name] = @{
                version = $entry.tag_name -replace '^(phone-|wear-)?v', 'v'
                tag = $entry.tag_name
            }
        }
    }
}
foreach ($name in $companionNames) {
    if (!$shownAssets.ContainsKey($name)) { throw "Missing latest release asset: $name" }
}
$vivoCard = ''
if ($VivoTag) {
    if ($VivoTag -notmatch '^vivo-v(\d{1,6}\.\d{1,6}\.\d{1,6})$') { throw 'Invalid vivo release tag.' }
    $vivoVersion = $Matches[1]
    $vivoAssetName = "wrist-car-control-vivo-$vivoVersion.rpk"
    $vivoPhoneAssetName = "pocket-car-control-vivo-ble-$vivoVersion.apk"
    $vivoAssets = @($vivoAssetName)
    $vivoPhoneItem = ''
    if (Test-Path -LiteralPath (Join-Path (Join-Path $ArtifactsDir $VivoTag) $vivoPhoneAssetName)) {
        $vivoAssets += $vivoPhoneAssetName
        $vivoPhoneItem = @"
      <li id="vivo-phone-beta" class="pkg">
        <a class="pkg-link" href="./$VivoTag/$vivoPhoneAssetName">vivo 蓝河测试配套手机端 APK v$vivoVersion</a><span class="badge badge-beta">内测</span>
        <span class="desc">含蓝河手表 BLE 直连通道（未纳入正式版自动更新）。安装并授予「附近设备」权限后，在「穿戴设备 → 蓝河手表直连」中连接。</span>
        <span class="desc"><a href="./$VivoTag/SHA256SUMS.txt">SHA-256 校验</a> · 独立标签 $VivoTag</span>
      </li>
"@
    }
    $vivoVerifiedAssets = @(Copy-VerifiedRelease $VivoTag $vivoAssets)
    $vivoManifestDir = Join-Path $OutputDir 'vivo'
    New-Item -ItemType Directory -Path $vivoManifestDir -Force | Out-Null
    $vivoNotesFile = Join-Path (Join-Path $ArtifactsDir $VivoTag) 'RELEASE-NOTES.md'
    $vivoNotes = if (Test-Path -LiteralPath $vivoNotesFile -PathType Leaf) {
        (Get-Content -LiteralPath $vivoNotesFile -Raw).Trim()
    } else { '' }
    $vivoRelease = [ordered]@{
        tag_name = $VivoTag
        name = "v$vivoVersion"
        draft = $false
        prerelease = $true
        body = $vivoNotes
        assets = $vivoVerifiedAssets
    }
    [IO.File]::WriteAllText((Join-Path $vivoManifestDir 'latest.json'), ($vivoRelease | ConvertTo-Json -Depth 5), (New-Object System.Text.UTF8Encoding($false)))
    $vivoCard = @"

  <div class="card card-beta">
    <p class="section-title">蓝河手表体验版 · 独立下载</p>
    <ul>
      <li id="vivo-beta" class="pkg">
        <a class="pkg-link" href="./$VivoTag/$vivoAssetName">腕上车控 vivo 蓝河手表版 RPK v$vivoVersion</a><span class="badge badge-beta">独立体验版</span>
        <span class="desc">适配 vivo WATCH 3 / 5 / 6 / GT 与 iQOO WATCH 蓝河系统系列（圆屏与方屏自适应，未纳入安装助手自动更新）。手机端直接安装上方正式版「口袋车控」即可（无需独立手机包），表端通过 OrbitV 蓝牙安装后在手机端「穿戴设备」启动通信。</span>
        <span class="desc"><a href="./$VivoTag/SHA256SUMS.txt">SHA-256 校验</a> · 独立标签 $VivoTag</span>
      </li>
$vivoPhoneItem
    </ul>
  </div>
"@
}

$iconLink = ''
$velaTag = $shownAssets[$companionNames[2]].tag
if ($iconTags.ContainsKey($velaTag)) {
    $iconLink = "<li class=`"pkg`"><a class=`"pkg-link`" href=`"./$velaTag/$iconAsset`">Vela 可选桌面图标</a><span class=`"desc`">可选的 Vela 穿戴端桌面图标样式包，按需下载。</span></li>"
} elseif ($iconTags.ContainsKey($tag)) {
    $iconLink = "<li class=`"pkg`"><a class=`"pkg-link`" href=`"./$tag/$iconAsset`">Vela 可选桌面图标</a><span class=`"desc`">可选的 Vela 穿戴端桌面图标样式包，按需下载。</span></li>"
}
$activeTags = @($shownAssets.Values.tag) + @($tag)
$catalog = @{ releases = @($byVersion | Where-Object { $_.tag_name -in $activeTags }) }
[IO.File]::WriteAllText((Join-Path $updateDir 'latest.json'),
    ($catalog | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))

function PackageLink([string]$name, [string]$label, [string]$desc) {
    $selected = $shownAssets[$name]
    return "<li class=`"pkg`"><a class=`"pkg-link`" href=`"./$($selected.tag)/$name`">$label $($selected.version)</a><span class=`"desc`">$desc</span></li>"
}

$installerManifestDir = Join-Path $OutputDir 'installer'
New-Item -ItemType Directory -Path $installerManifestDir -Force | Out-Null
$installerVersion = $InstallerTag -replace '^installer-', ''
$installerNotesFile = Join-Path (Join-Path $ArtifactsDir $InstallerTag) 'RELEASE-NOTES.md'
$installerNotes = if (Test-Path -LiteralPath $installerNotesFile -PathType Leaf) {
    (Get-Content -LiteralPath $installerNotesFile -Raw).Trim()
} else { '' }
$installerRelease = [ordered]@{
    tag_name = $InstallerTag
    name = $installerVersion
    draft = $false
    prerelease = $false
    body = $installerNotes
    assets = $installerAssets
}
[IO.File]::WriteAllText((Join-Path $installerManifestDir 'latest.json'), ($installerRelease | ConvertTo-Json -Depth 5), (New-Object System.Text.UTF8Encoding($false)))

$indexHtml = @"
<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>口袋车控与腕上车控 · 下载</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #101318; color: #e8edf2; max-width: 640px; margin: 36px auto; padding: 0 18px 28px; line-height: 1.55; }
    h1 { font-size: 24px; margin: 0 0 6px; }
    .subtitle { color: #9aa7b5; font-size: 14px; margin: 0; }
    a { color: #75dcc2; text-decoration: none; }
    a:hover { text-decoration: underline; }
    .card { background: #181d24; border: 1px solid #27303c; border-radius: 14px; padding: 16px 18px; margin-top: 14px; }
    .card-featured { border-color: rgba(117, 220, 194, 0.45); }
    .card-quark { border-color: rgba(117, 220, 194, 0.65); background: linear-gradient(135deg, rgba(117, 220, 194, 0.14), rgba(117, 220, 194, 0.03)); }
    .quark-btn { display: inline-block; margin-top: 12px; background: #75dcc2; color: #101318; font-weight: 700; font-size: 15px; border-radius: 10px; padding: 11px 22px; }
    .quark-btn:hover { filter: brightness(1.06); text-decoration: none; }
    .card-beta { border-color: rgba(245, 185, 81, 0.4); }
    .badge-beta { background: #f5b951; color: #101318; }
    .section-title { font-size: 12px; font-weight: 600; color: #9aa7b5; letter-spacing: 0.04em; margin: 0 0 10px; }
    .group-title { font-size: 12px; font-weight: 600; color: #9aa7b5; margin: 14px 0 8px; }
    ul { list-style: none; padding: 0; margin: 0; }
    .pkg { padding: 10px 0; border-top: 1px solid #232b36; }
    ul > .pkg:first-child { border-top: none; padding-top: 2px; }
    ul > .pkg:last-child { padding-bottom: 2px; }
    .pkg-link { font-weight: 600; font-size: 15px; display: inline-block; }
    .badge { font-size: 11px; font-weight: 600; color: #101318; background: #75dcc2; border-radius: 999px; padding: 2px 8px; margin-left: 8px; vertical-align: middle; }
    .desc { display: block; color: #9aa7b5; font-size: 13px; margin-top: 3px; line-height: 1.5; }
    .nav-links { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
    .nav-pill { display: inline-block; font-size: 13px; font-weight: 600; color: #75dcc2; background: #181d24; border: 1px solid rgba(117, 220, 194, 0.35); border-radius: 999px; padding: 5px 12px; }
    .nav-pill:hover { background: rgba(117, 220, 194, 0.12); text-decoration: none; }
    .guide-steps { padding-left: 18px; margin: 4px 0 0; color: #c7d1dc; font-size: 13px; line-height: 1.65; }
    .guide-steps li { margin: 6px 0; }
    .guide-steps strong { color: #e8edf2; }
    .meta-links { font-size: 14px; }
    .hint { color: #9aa7b5; font-size: 13px; margin-top: 14px; line-height: 1.6; }
  </style>
</head>
<body>
  <h1>口袋车控与腕上车控</h1>
  <p class="subtitle">国内加速分发镜像 · 完整图文教程与选包向导请访问 <a href="https://otrong.com">官方网站 otrong.com ↗</a></p>
  <nav class="nav-links" aria-label="官方网站导航">
    <a class="nav-pill" href="https://otrong.com/quark">夸克网盘下载 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=download">官网下载向导 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=guide">分步使用指南 ↗</a>
    <a class="nav-pill" href="https://otrong.com/brands">品牌中心与许愿池 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=compatibility">设备兼容性 ↗</a>
  </nav>

  <div class="card card-quark">
    <p class="section-title">推荐下载 · 夸克网盘全套合集</p>
    <ul>
      <li class="pkg">
        <a class="pkg-link" href="https://otrong.com/quark">夸克网盘下载</a><span class="badge">推荐</span>
        <span class="desc">手机端、穿戴端与车控安装助手全套安装包一次保存到夸克网盘，版本自动同步更新，保存后即可下载安装；下方直链为单个安装包下载。</span>
        <a class="quark-btn" href="https://otrong.com/quark">前往夸克网盘下载 ↗</a>
      </li>
    </ul>
  </div>

  <div class="card card-featured">
    <p class="section-title">直链下载 · 第一步先装安装助手</p>
    <ul>
      <li id="installer" class="pkg">
        <a class="pkg-link" href="./$InstallerTag/$installerName">车控安装助手 $installerVersion</a><span class="badge">推荐首选</span>
        <span class="desc">自动检查并校验手机/穿戴端稳定版（支持离线内置包），按设备型号一键安装或更新；手环通过蓝牙直推安装 RPK，小米 Watch 5 / 6 等手表通过局域网无线调试安装 APK，省去手动选包与电脑 ADB 折腾。</span>
      </li>
    </ul>
  </div>

  <div class="card">
    <p class="section-title">上手操作指引（三步完成）</p>
    <ol class="guide-steps">
      <li><strong>安装应用</strong>：推荐在 Android 手机先装上方「车控安装助手」一键部署手机与穿戴端；也可前往 <a href="https://otrong.com/?tab=download">官网下载中心</a> 按设备向导选包，或在下方手动下载对应安装包。</li>
      <li><strong>选品牌并绑定官方小组件</strong>：内置 4 个品牌开箱即用；理想、比亚迪、深蓝、蔚来、小米汽车等在线品牌适配包统一在手机端 App「品牌资源中心」内一键下载导入，支持车型详见 <a href="https://otrong.com/brands">官网品牌中心</a>。</li>
      <li><strong>连接穿戴与开启车控</strong>：小组件配置、Vela 手环蓝牙直装、小米 Watch 5 / 6 无线调试配对、小爱语音与控制中心快捷磁贴设置，请对照 <a href="https://otrong.com/?tab=guide">官网使用指南</a> 逐步完成。</li>
    </ol>
  </div>

  <div class="card">
    <p class="section-title">手动下载安装包</p>
    <ul>
      $(PackageLink $companionNames[0] '口袋车控手机端' '手机端主控 App，用于连接车辆与穿戴设备。品牌适配包请在 App 内「品牌资源中心」下载。')
    </ul>
    <p class="group-title">穿戴端（按设备选择）</p>
    <ul>
      $(PackageLink $companionNames[2] '普通版 RPK' '适配最近发布的新款小米穿戴设备（手环 / 手表），性能充足、推荐优先安装。')
      $(PackageLink $companionNames[3] 'Lite RPK' '适配发布较早或性能/内存相对受限的旧款穿戴设备，精简界面与资源，运行更流畅。')
      $(PackageLink $companionNames[1] '穿戴版 APK' '适配支持直接安装 APK 的智能手表（如小米 Watch 5 / 6、OPPO 手表、Wear OS 等安卓手表）。')
      $iconLink
    </ul>
  </div>

  $vivoCard
  <div class="card">
    <p class="section-title">校验与更新清单</p>
    <ul>
      <li class="pkg">
        <span class="meta-links"><a href="./$($shownAssets[$companionNames[0]].tag)/SHA256SUMS.txt">手机端 SHA-256</a> · <a href="./$velaTag/SHA256SUMS.txt">穿戴端 SHA-256</a> · <a href="./$InstallerTag/SHA256SUMS.txt">安装助手 SHA-256</a></span>
        <span class="desc">用于手动校验下载文件的完整性。</span>
      </li>
      <li class="pkg">
        <a class="meta-links" href="./latest.json">latest.json</a>
        <span class="desc">供安装助手与客户端自动检查更新使用的版本清单。</span>
      </li>
    </ul>
  </div>

  <p class="hint">本页为高速文件分发镜像；查看在线日夜主题、版本更新说明或提交问题反馈，请前往 <a href="https://otrong.com">口袋车控官方网站（otrong.com）</a>。</p>
</body>
</html>
"@
[IO.File]::WriteAllText((Join-Path $OutputDir 'index.html'), $indexHtml, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "Prepared Cloudflare Pages bundle at $OutputDir (companion $tag, installer $InstallerTag)"
