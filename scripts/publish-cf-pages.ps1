param(
    [string]$BaseUrl = 'https://car.otrong.com',
    [string]$OutputDir,
    [string]$ArtifactsDir,
    [string]$CompanionTag,
    [string]$InstallerTag,
    [string[]]$ArchiveTags = @(),
    [string]$VivoTag,
    [string]$ZeppTag,
    [string[]]$PreviewTags = @(),
    [string]$InstallerPreviewTag = '',
    [bool]$PreviewActive = $true,
    [string]$OcrSourceDir = '',
    [switch]$RequireOcr,
    [int64]$MaxAssetBytes = 25690112 # 24.5 MiB (safety margin under Cloudflare Pages 25 MiB limit)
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
function Copy-VerifiedRelease([string]$ReleaseTag, [string[]]$Required, [switch]$AllowOversizedSkip) {
    $artifacts = Join-Path $ArtifactsDir $ReleaseTag
    $versionDir = Join-Path $OutputDir $ReleaseTag
    $checksumFile = Join-Path $artifacts 'SHA256SUMS.txt'
    New-Item -ItemType Directory -Path $versionDir -Force | Out-Null
    $assets = @(foreach ($line in Get-Content -LiteralPath $checksumFile) {
        if ($line -notmatch '^([a-fA-F0-9]{64})\s+([a-zA-Z0-9][a-zA-Z0-9_.-]+\.(apk|rpk|zip|brandpack|zab))$') {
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
        if ([int64]$file.Length -gt $MaxAssetBytes) {
            $sizeMiB = [math]::Round([int64]$file.Length / 1MB, 2)
            $limitMiB = [math]::Round($MaxAssetBytes / 1MB, 2)
            if ($AllowOversizedSkip) {
                Write-Warning "Skipping oversized historical archive asset $ReleaseTag/$name ($sizeMiB MiB > $limitMiB MiB Cloudflare Pages limit)."
                continue
            }
            throw "Active release asset $ReleaseTag/$name exceeds Cloudflare Pages single-file limit ($sizeMiB MiB > $limitMiB MiB)."
        }
        Copy-Item -LiteralPath $file.FullName -Destination $versionDir -Force
        [ordered]@{
            name = $name
            size = [int64]$file.Length
            state = 'uploaded'
            digest = 'sha256:' + $digest
            browser_download_url = "$base/$ReleaseTag/$name"
        }
    })
    if (!$AllowOversizedSkip) {
        foreach ($name in $Required) {
            if ($name -notin @($assets | ForEach-Object { $_.name })) { throw "Missing $ReleaseTag/$name" }
        }
    }
    if ($assets.Count -eq 0) {
        if ($AllowOversizedSkip) {
            Write-Warning "Historical archive release $ReleaseTag has no eligible assets within the Cloudflare Pages limit; skipping copy."
            Remove-Item -LiteralPath $versionDir -Recurse -Force -ErrorAction SilentlyContinue
            return @()
        }
        throw "No eligible assets found for $ReleaseTag"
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
$uniqueArchiveTags = @($ArchiveTags | Select-Object -Unique)
$activeArchiveTags = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
$sortedCandidateTags = @(@($tag) + @($uniqueArchiveTags | Where-Object { $_ -match '^(phone-|wear-)?v\d{1,6}\.\d{1,6}\.\d{1,6}$' }) | Select-Object -Unique | Sort-Object `
    @{Expression = { [version]($_ -replace '^(phone-|wear-)?v', '') }; Descending = $true},
    @{Expression = { $_ -notmatch '^v' }; Descending = $false})
foreach ($pkgName in $companionNames) {
    foreach ($candidateTag in $sortedCandidateTags) {
        $isPhonePkg = ($pkgName -eq $companionNames[0])
        if ($isPhonePkg -and $candidateTag -match '^wear-') { continue }
        if (!$isPhonePkg -and $candidateTag -match '^phone-') { continue }
        $candidateChecksum = Join-Path (Join-Path $ArtifactsDir $candidateTag) 'SHA256SUMS.txt'
        if ((Test-Path -LiteralPath $candidateChecksum -PathType Leaf) -and
            ((Get-Content -LiteralPath $candidateChecksum) -match ("\s" + [regex]::Escape($pkgName) + "$"))) {
            [void]$activeArchiveTags.Add($candidateTag)
            break
        }
    }
}

$channelReleases = @()
foreach ($archiveTag in $uniqueArchiveTags) {
    if ($archiveTag -eq $tag -or $archiveTag -eq $InstallerTag) { continue }
    if ($archiveTag -notmatch '^(installer-|phone-|wear-)?v\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid archive release tag.' }
    $required = switch -Regex ($archiveTag) {
        '^installer-' { $installerName }
        '^phone-' { $companionNames[0] }
        '^v' { $companionNames }
    }
    $isActiveArchive = $activeArchiveTags.Contains($archiveTag)
    $archivedAssets = @(Copy-VerifiedRelease $archiveTag $required -AllowOversizedSkip:(-not $isActiveArchive))
    if ($archiveTag -match '^(phone|wear)-') {
        if ($archiveTag.StartsWith('wear-') -and $iconAsset -in $archivedAssets.name) {
            $iconTags[$archiveTag] = $true
        }
        $targetNames = if ($archiveTag.StartsWith('phone-')) { $companionNames[0] } else { $companionNames[1..3] }
        $channelAssets = @($archivedAssets | Where-Object { $_.name -in $targetNames })
        if ($channelAssets.Count -eq 0) {
            if (!$isActiveArchive) {
                Write-Warning "Skipping historical archive release $archiveTag because no compatible assets remain under the Cloudflare Pages limit."
                continue
            }
            throw "No compatible packages in $archiveTag"
        }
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
$companionNotesFile = Join-Path (Join-Path $ArtifactsDir $tag) 'RELEASE-NOTES.md'
if (Test-Path -LiteralPath $companionNotesFile -PathType Leaf) {
    $notes = (Get-Content -LiteralPath $companionNotesFile -Raw).Trim()
}
if (!$notes) {
    $changelogPath = Join-Path $project 'CHANGELOG.md'
    $releaseNotesScript = Join-Path $project 'scripts/lib/release-notes.mjs'
    if ((Test-Path -LiteralPath $changelogPath -PathType Leaf) -and (Test-Path -LiteralPath $releaseNotesScript -PathType Leaf) -and (Get-Command node -ErrorAction SilentlyContinue)) {
        $extracted = & node $releaseNotesScript extract --file $changelogPath --channel companion --version $version --fallback-title '' 2>$null
        if ($LASTEXITCODE -eq 0 -and $extracted) {
            $notes = ($extracted -join "`n").Trim()
        }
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
# Root latest.json must track the newest phone release, not the legacy
# companion tag (GitHub 'latest' designation can lag behind phone-v* tags).
$phoneChannel = @($channelReleases | Where-Object { $_.tag_name -match '^phone-v' } |
    Sort-Object { [version]($_.tag_name -replace '^phone-v', '') } -Descending)
$rootRelease = if ($phoneChannel.Count -gt 0) { $phoneChannel[0] } else { $release }
$latestJson = $rootRelease | ConvertTo-Json -Depth 5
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
$vivoTile = ''
$vivoPhoneExtra = ''
$vivoChecksumLink = ''
if ($VivoTag) {
    if ($VivoTag -notmatch '^vivo-v(\d{1,6}\.\d{1,6}\.\d{1,6})$') { throw 'Invalid vivo release tag.' }
    $vivoVersion = $Matches[1]
    $vivoAssetName = "wrist-car-control-vivo-$vivoVersion.rpk"
    $vivoLiteAssetName = "wrist-car-control-vivo-lite-$vivoVersion.rpk"
    $vivoPhoneAssetName = "pocket-car-control-vivo-ble-$vivoVersion.apk"
    $vivoAssets = @($vivoAssetName)
    $vivoLiteDownloadLine = ''
    if (Test-Path -LiteralPath (Join-Path (Join-Path $ArtifactsDir $VivoTag) $vivoLiteAssetName)) {
        $vivoAssets += $vivoLiteAssetName
        $vivoLiteDownloadLine = @"
        <span class="desc">轻量流畅版：<a href="./$VivoTag/$vivoLiteAssetName">vivo / iQOO 蓝河 Lite RPK v$vivoVersion</a>（纯色无壁纸、高帧率省电，推荐觉得完整版卡顿的表友安装）</span>
"@
    }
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
    $vivoTile = @"
      <div id="vivo-beta" class="pkg-tile pkg-tile-vivo">
        <a class="pkg-link" href="./$VivoTag/$vivoAssetName">vivo / iQOO 蓝河手表 RPK v$vivoVersion</a><span class="badge badge-beta">独立体验版</span>
        <span class="desc">适配 vivo WATCH 3 / 5 / 6 / GT 与 iQOO WATCH 蓝河系统系列（圆屏与方屏自适应，未纳入安装助手自动更新）。手机端直接装正式版「口袋车控」即可，表端用 OrbitV 蓝牙安装后在手机端「穿戴设备」启动通信。</span>
$vivoLiteDownloadLine        <span class="desc"><a href="./$VivoTag/SHA256SUMS.txt">SHA-256 校验</a> · 独立标签 $VivoTag</span>
      </div>
"@
    if ($vivoPhoneItem) {
        $vivoPhoneExtra = @"
    <ul class="pkg-extra">
$vivoPhoneItem
    </ul>
"@
    }
    $vivoChecksumLink = " · <a href=`"./$VivoTag/SHA256SUMS.txt`">vivo 蓝河 SHA-256</a>" 
}

$zeppTile = ''
$zeppChecksumLink = ''
if ($ZeppTag) {
    if ($ZeppTag -notmatch '^zepp-v(\d{1,6}\.\d{1,6}\.\d{1,6})$') { throw 'Invalid zepp release tag.' }
    $zeppVersion = $Matches[1]
    $zeppAssetName = "wrist-car-control-zepp-$zeppVersion.zab"
    $zeppVerifiedAssets = @(Copy-VerifiedRelease $ZeppTag @($zeppAssetName))
    $zeppManifestDir = Join-Path $OutputDir 'zepp'
    New-Item -ItemType Directory -Path $zeppManifestDir -Force | Out-Null
    $zeppNotesFile = Join-Path (Join-Path $ArtifactsDir $ZeppTag) 'RELEASE-NOTES.md'
    $zeppNotes = if (Test-Path -LiteralPath $zeppNotesFile -PathType Leaf) {
        (Get-Content -LiteralPath $zeppNotesFile -Raw).Trim()
    } else { '' }
    $zeppRelease = [ordered]@{
        tag_name = $ZeppTag
        name = "v$zeppVersion"
        draft = $false
        prerelease = $true
        body = $zeppNotes
        assets = $zeppVerifiedAssets
    }
    [IO.File]::WriteAllText((Join-Path $zeppManifestDir 'latest.json'), ($zeppRelease | ConvertTo-Json -Depth 5), (New-Object System.Text.UTF8Encoding($false)))
    $zeppTile = @"
      <div id="zepp-beta" class="pkg-tile pkg-tile-zepp">
        <a class="pkg-link" href="./$ZeppTag/$zeppAssetName">华米 / Amazfit（Zepp OS）.zab v$zeppVersion</a><span class="badge badge-beta">独立预发布</span>
        <span class="desc">适配 Zepp OS 2.0–5.0 华米 / Amazfit 手表（圆表与方表独立 .zab 安装包，未纳入安装助手自动更新）。配合手机端正式版「口袋车控」经官方 Zepp App 本机回环连接。</span>
        <span class="desc"><a href="./$ZeppTag/SHA256SUMS.txt">SHA-256 校验</a> · 独立标签 $ZeppTag</span>
      </div>
"@
    $zeppChecksumLink = " · <a href=`"./$ZeppTag/SHA256SUMS.txt`">华米 Zepp SHA-256</a>"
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
function PackageTile([string]$name, [string]$label, [string]$desc) {
    $selected = $shownAssets[$name]
    return "<div class=`"pkg-tile`"><a class=`"pkg-link`" href=`"./$($selected.tag)/$name`">$label $($selected.version)</a><span class=`"desc`">$desc</span></div>"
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
    body { font-family: system-ui, -apple-system, sans-serif; background: #101318; color: #e8edf2; max-width: 740px; margin: 36px auto; padding: 0 18px 28px; line-height: 1.55; }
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
    .pkg-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
    .pkg-tile { background: #141920; border: 1px solid #27303c; border-radius: 10px; padding: 12px 13px; display: flex; flex-direction: column; gap: 4px; }
    .pkg-tile-vivo { border-color: rgba(245, 185, 81, 0.45); }
    .pkg-tile-zepp { border-color: rgba(117, 220, 194, 0.45); }
    .pkg-tile .badge { margin-left: 0; align-self: flex-start; margin-top: 2px; }
    .pkg-extra { margin-top: 10px; border-top: 1px solid #232b36; padding-top: 8px; }
    @media (max-width: 560px) { .pkg-grid { grid-template-columns: 1fr; } }
    .hint { color: #9aa7b5; font-size: 13px; margin-top: 14px; line-height: 1.6; }
  </style>
</head>
<body>
  <h1>口袋车控与腕上车控</h1>
  <p class="subtitle">国内加速分发镜像 · 完整图文教程与选包向导请访问 <a href="https://otrong.com">官方网站 otrong.com ↗</a></p>
  <nav class="nav-links" aria-label="官方网站导航">
    <a class="nav-pill" href="https://otrong.com/quark?src=car_nav">夸克网盘下载 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=download">官网下载向导 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=guide">分步使用指南 ↗</a>
    <a class="nav-pill" href="https://otrong.com/brands">品牌中心与许愿池 ↗</a>
    <a class="nav-pill" href="https://otrong.com/?tab=compatibility">设备兼容性 ↗</a>
  </nav>

  <div class="card card-quark">
    <p class="section-title">推荐下载 · 夸克网盘全套合集</p>
    <ul>
      <li class="pkg">
        <a class="pkg-link" href="https://otrong.com/quark?src=car_card">夸克网盘下载</a><span class="badge">推荐</span>
        <span class="desc">手机打开、先保存整包、再下载安装；涵盖手机端、小米手环/手表、华米 / Amazfit（.zab）、vivo 蓝河包和车控安装助手，版本自动同步更新（保存整包可支持作者持续维护）；下方直链为备用单个安装包下载。</span>
        <a class="quark-btn" href="https://otrong.com/quark?src=car_card">前往夸克网盘下载 ↗</a>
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
    <p class="group-title">穿戴端（按手表 / 手环平台并排选择）</p>
    <div class="pkg-grid">
      $(PackageTile $companionNames[2] '普通版 RPK' '适配新款小米手环 / Vela 手表（如手环 10 Pro、Watch S3/S4、REDMI Watch 5/6），支持双屏切换与日夜主题。')
      $(PackageTile $companionNames[3] 'Lite RPK' '适配小米手环 8 Pro / 9 Pro / 9 / 10 与 Watch S4 等机型，精简界面与资源，运行更流畅。')
      $(PackageTile $companionNames[1] '穿戴版 APK' '适配支持直接安装 APK 的智能手表（如小米 Watch 5 / 6、OPPO / 一加、Wear OS 等安卓手表）。')
      $vivoTile
      $zeppTile
    </div>
    $vivoPhoneExtra
    $(if ($iconLink) { "<ul>$iconLink</ul>" })
  </div>
  <div class="card">
    <p class="section-title">校验与更新清单</p>
    <ul>
      <li class="pkg">
        <span class="meta-links"><a href="./$($shownAssets[$companionNames[0]].tag)/SHA256SUMS.txt">手机端 SHA-256</a> · <a href="./$velaTag/SHA256SUMS.txt">穿戴端 SHA-256</a> · <a href="./$InstallerTag/SHA256SUMS.txt">安装助手 SHA-256</a>$vivoChecksumLink$zeppChecksumLink</span>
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

# --- Isolated Preview Channel Manifests (updates/preview.json & installer/preview.json) ---
$previewTagRegex = '^(phone|wear)-v(\d{1,6}\.\d{1,6}\.\d{1,6})-rc\.([1-9]\d{0,3})$'
$installerPreviewRegex = '^installer-v(\d{1,6}\.\d{1,6}\.\d{1,6})-rc\.([1-9]\d{0,3})$'
$nowIso = [DateTimeOffset]::UtcNow.ToOffset([TimeSpan]::FromHours(8)).ToString('yyyy-MM-ddTHH:mm:sszzz')
$previewReleaseEntries = @()

if ($PreviewActive -and $PreviewTags) {
    foreach ($pTag in @($PreviewTags | Where-Object { $_ } | Select-Object -Unique)) {
        if ($pTag -notmatch $previewTagRegex) {
            throw "Invalid preview release tag '$pTag': expected <phone|wear>-v<X.Y.Z>-rc.<N>."
        }
        $pChannel = $Matches[1]
        $pTargetVer = $Matches[2]
        $pSeq = [int]$Matches[3]
        $pRequired = if ($pChannel -eq 'phone') { @($companionNames[0]) } else { $companionNames[1..3] }
        $pVerified = @(Copy-VerifiedRelease $pTag $pRequired)
        $pFiltered = @($pVerified | Where-Object { $_.name -in $pRequired })
        if ($pFiltered.Count -eq 0) {
            throw "Preview release $pTag contains no eligible channel assets."
        }

        $pArtDir = Join-Path $ArtifactsDir $pTag
        $pMetaPath = Join-Path $pArtDir 'PREVIEW-META.json'
        $pMeta = if (Test-Path -LiteralPath $pMetaPath -PathType Leaf) {
            Get-Content -LiteralPath $pMetaPath -Raw -Encoding UTF8 | ConvertFrom-Json
        } else { $null }
        $pNotesPath = Join-Path $pArtDir 'RELEASE-NOTES.md'
        $pNotes = if (Test-Path -LiteralPath $pNotesPath -PathType Leaf) {
            (Get-Content -LiteralPath $pNotesPath -Raw -Encoding UTF8).Trim()
        } elseif ($pMeta -and $pMeta.cleanBody) {
            ([string]$pMeta.cleanBody).Trim()
        } else { '' }
        $pCode = if ($pMeta -and $pMeta.versionCode) { [int]$pMeta.versionCode } else { 0 }
        $pBadge = if ($pMeta -and $pMeta.previewBadge) { [string]$pMeta.previewBadge } else { "RC$pSeq" }
        $pMinInst = if ($pMeta -and $pMeta.minInstallerCode) { [int]$pMeta.minInstallerCode } else { 102 }
        $pRisks = if ($pMeta -and $pMeta.knownRisks) { [string]$pMeta.knownRisks } else { '' }
        $pTitle = if ($pChannel -eq 'phone') { "口袋车控 $pTargetVer 预览版 $pBadge" } else { "腕上车控 $pTargetVer 预览版 $pBadge" }
        if ($pCode -gt 0) { $pTitle += "（构建号 #$pCode）" }

        $previewReleaseEntries += [ordered]@{
            tag_name = $pTag
            target_version = $pTargetVer
            version_code = $pCode
            preview_seq = $pSeq
            preview_badge = $pBadge
            name = $pTitle
            draft = $false
            prerelease = $true
            min_installer_code = $pMinInst
            known_risks = $pRisks
            body = $pNotes
            assets = $pFiltered
        }
    }
}

$updatesPreviewPayload = [ordered]@{
    schema = 1
    channel = 'preview'
    active = [bool]($PreviewActive -and $previewReleaseEntries.Count -gt 0)
    updated_at = $nowIso
    fallback_stable_note = '预览通道暂无高于正式版的测试包，当前为您提供最新稳定版。'
    releases = $previewReleaseEntries
}
[IO.File]::WriteAllText((Join-Path $updateDir 'preview.json'),
    ($updatesPreviewPayload | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))

$installerPreviewEntries = @()
if ($PreviewActive -and $InstallerPreviewTag) {
    if ($InstallerPreviewTag -notmatch $installerPreviewRegex) {
        throw "Invalid installer preview tag '$InstallerPreviewTag': expected installer-v<X.Y.Z>-rc.<N>."
    }
    $ipTargetVer = $Matches[1]
    $ipSeq = [int]$Matches[2]
    $ipVerified = @(Copy-VerifiedRelease $InstallerPreviewTag @($installerName) | Where-Object { $_.name -eq $installerName })
    $ipArtDir = Join-Path $ArtifactsDir $InstallerPreviewTag
    $ipMetaPath = Join-Path $ipArtDir 'PREVIEW-META.json'
    $ipMeta = if (Test-Path -LiteralPath $ipMetaPath -PathType Leaf) {
        Get-Content -LiteralPath $ipMetaPath -Raw -Encoding UTF8 | ConvertFrom-Json
    } else { $null }
    $ipNotesPath = Join-Path $ipArtDir 'RELEASE-NOTES.md'
    $ipNotes = if (Test-Path -LiteralPath $ipNotesPath -PathType Leaf) {
        (Get-Content -LiteralPath $ipNotesPath -Raw -Encoding UTF8).Trim()
    } elseif ($ipMeta -and $ipMeta.cleanBody) {
        ([string]$ipMeta.cleanBody).Trim()
    } else { '' }
    $ipCode = if ($ipMeta -and $ipMeta.versionCode) { [int]$ipMeta.versionCode } else { 0 }
    $ipBadge = if ($ipMeta -and $ipMeta.previewBadge) { [string]$ipMeta.previewBadge } else { "RC$ipSeq" }
    $ipMinInst = if ($ipMeta -and $ipMeta.minInstallerCode) { [int]$ipMeta.minInstallerCode } else { 102 }

    $installerPreviewEntries += [ordered]@{
        tag_name = $InstallerPreviewTag
        target_version = $ipTargetVer
        version_code = $ipCode
        preview_seq = $ipSeq
        preview_badge = $ipBadge
        name = "车控安装助手 $ipTargetVer 预览版 $ipBadge"
        draft = $false
        prerelease = $true
        min_installer_code = $ipMinInst
        body = $ipNotes
        assets = $ipVerified
    }
}

$installerPreviewPayload = [ordered]@{
    schema = 1
    channel = 'preview'
    active = [bool]($PreviewActive -and $installerPreviewEntries.Count -gt 0)
    updated_at = $nowIso
    releases = $installerPreviewEntries
}
[IO.File]::WriteAllText((Join-Path $installerManifestDir 'preview.json'),
    ($installerPreviewPayload | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))

# --- Offline Parking OCR Engine Mirror (car.otrong.com/ocr/latest.json + .ocrpack) ---
$resolvedOcrDir = $OcrSourceDir
if ([string]::IsNullOrWhiteSpace($resolvedOcrDir)) {
    foreach ($candidateOcrDir in @(
        (Join-Path $ArtifactsDir 'ocr'),
        (Join-Path (Split-Path -Parent $project) 'pocket-car-control-website\public\ocr')
    )) {
        if (Test-Path -LiteralPath (Join-Path $candidateOcrDir 'latest.json') -PathType Leaf) {
            $resolvedOcrDir = $candidateOcrDir
            break
        }
    }
}

$ocrMirroredCount = 0
if (![string]::IsNullOrWhiteSpace($resolvedOcrDir) -and (Test-Path -LiteralPath (Join-Path $resolvedOcrDir 'latest.json') -PathType Leaf)) {
    $ocrRawManifest = Get-Content -LiteralPath (Join-Path $resolvedOcrDir 'latest.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    if ([int]$ocrRawManifest.schema -ne 1) {
        throw "Invalid OCR manifest schema in $resolvedOcrDir/latest.json: $($ocrRawManifest.schema)"
    }
    $ocrPackages = if ($null -ne $ocrRawManifest.packages) { @($ocrRawManifest.packages) } else { @($ocrRawManifest) }
    if ($ocrPackages.Count -lt 1 -or $ocrPackages.Count -gt 16) {
        throw "Invalid OCR package count in $resolvedOcrDir/latest.json: $($ocrPackages.Count)"
    }
    $ocrOutRoot = Join-Path $OutputDir 'ocr'
    New-Item -ItemType Directory -Path $ocrOutRoot -Force | Out-Null
    $mirroredOcrItems = @()
    foreach ($ocrPkg in $ocrPackages) {
        $ocrEngineId = [string]$ocrPkg.engineId
        $ocrVersion = [string]$ocrPkg.version
        $ocrAbi = [string]$ocrPkg.abi
        $ocrMinPhone = [int]$ocrPkg.minPhoneVersionCode
        $ocrExpectedSize = [int64]$ocrPkg.size
        $ocrExpectedSha = ([string]$ocrPkg.sha256).Trim().ToLowerInvariant()
        $ocrEntryClass = [string]$ocrPkg.entryClass
        if ($ocrEngineId -notmatch '^[a-z0-9][a-z0-9._-]{1,31}$') { throw "Invalid OCR engineId: $ocrEngineId" }
        if ($ocrVersion -notmatch '^\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw "Invalid OCR version: $ocrVersion" }
        if ($ocrAbi -ne 'arm64-v8a') { throw "Unsupported OCR ABI: $ocrAbi" }
        if ($ocrMinPhone -lt 1) { throw "Invalid OCR minPhoneVersionCode: $ocrMinPhone" }
        if ($ocrExpectedSha -notmatch '^[0-9a-f]{64}$') { throw "Invalid OCR sha256: $ocrExpectedSha" }
        if ($ocrEntryClass -ne 'com.otrong.carcontrol.ocr.OcrPackEntry') { throw "Unexpected OCR entryClass: $ocrEntryClass" }

        $ocrPackName = "parking-ocr-$ocrAbi.ocrpack"
        $nestedOcrFile = Join-Path (Join-Path $resolvedOcrDir "v$ocrVersion") $ocrPackName
        $flatOcrFile = Join-Path $resolvedOcrDir $ocrPackName
        $ocrSrcFile = if (Test-Path -LiteralPath $nestedOcrFile -PathType Leaf) {
            Get-Item -LiteralPath $nestedOcrFile
        } elseif (Test-Path -LiteralPath $flatOcrFile -PathType Leaf) {
            Get-Item -LiteralPath $flatOcrFile
        } else {
            throw "Missing OCR pack binary for v$ocrVersion ($ocrPackName) under $resolvedOcrDir"
        }

        if ([int64]$ocrSrcFile.Length -le 0 -or [int64]$ocrSrcFile.Length -gt $MaxAssetBytes) {
            throw "OCR pack $($ocrSrcFile.FullName) exceeds Cloudflare Pages size limit ($($ocrSrcFile.Length) > $MaxAssetBytes)."
        }
        if ([int64]$ocrSrcFile.Length -ne $ocrExpectedSize) {
            throw "OCR pack size mismatch for ${ocrPackName}: expected $ocrExpectedSize, got $($ocrSrcFile.Length)."
        }
        $ocrMagic = New-Object byte[] 4
        $ocrStream = [IO.File]::OpenRead($ocrSrcFile.FullName)
        try {
            if ($ocrStream.Read($ocrMagic, 0, 4) -ne 4 -or
                $ocrMagic[0] -ne 0x50 -or $ocrMagic[1] -ne 0x4B -or $ocrMagic[2] -ne 0x03 -or $ocrMagic[3] -ne 0x04) {
                throw "OCR pack $ocrPackName is not a valid ZIP archive."
            }
        } finally {
            $ocrStream.Dispose()
        }
        $ocrActualSha = (Get-FileHash -LiteralPath $ocrSrcFile.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($ocrActualSha -ne $ocrExpectedSha) {
            throw "OCR pack SHA-256 mismatch for ${ocrPackName}: expected $ocrExpectedSha, got $ocrActualSha."
        }

        $ocrVerDir = Join-Path $ocrOutRoot "v$ocrVersion"
        New-Item -ItemType Directory -Path $ocrVerDir -Force | Out-Null
        Copy-Item -LiteralPath $ocrSrcFile.FullName -Destination (Join-Path $ocrVerDir $ocrPackName) -Force

        $mirroredOcrItems += [ordered]@{
            schema = 1
            engineId = $ocrEngineId
            version = $ocrVersion
            minPhoneVersionCode = $ocrMinPhone
            abi = $ocrAbi
            size = $ocrExpectedSize
            sha256 = $ocrExpectedSha
            downloadUrl = "$base/ocr/v$ocrVersion/$ocrPackName"
            entryClass = $ocrEntryClass
        }
        $ocrMirroredCount++
    }

    $ocrOutPayload = if ($null -ne $ocrRawManifest.packages) {
        [ordered]@{
            schema = 1
            packages = @($mirroredOcrItems | ForEach-Object {
                $item = [ordered]@{}
                foreach ($k in $_.Keys) {
                    if ($k -ne 'schema') { $item[$k] = $_[$k] }
                }
                $item
            })
        }
    } else {
        $mirroredOcrItems[0]
    }
    [IO.File]::WriteAllText((Join-Path $ocrOutRoot 'latest.json'),
        ($ocrOutPayload | ConvertTo-Json -Depth 6), (New-Object System.Text.UTF8Encoding($false)))
} elseif ($RequireOcr) {
    throw "Required OCR source directory is missing latest.json (searched OcrSourceDir='$OcrSourceDir', resolved='$resolvedOcrDir')."
}

$cfHeaders = @"
/latest.json
  Cache-Control: no-cache, must-revalidate
/updates/latest.json
  Cache-Control: no-cache, must-revalidate
/updates/preview.json
  Cache-Control: no-cache, must-revalidate
/installer/latest.json
  Cache-Control: no-cache, must-revalidate
/installer/preview.json
  Cache-Control: no-cache, must-revalidate
/ocr/latest.json
  Cache-Control: public, max-age=60, s-maxage=300, stale-while-revalidate=86400
  Content-Type: application/json; charset=utf-8
/ocr/v:version/*.ocrpack
  Cache-Control: public, max-age=31536000, immutable
  Content-Type: application/octet-stream
  X-Content-Type-Options: nosniff
"@
[IO.File]::WriteAllText((Join-Path $OutputDir '_headers'), $cfHeaders.Trim() + "`n", (New-Object System.Text.UTF8Encoding($false)))

# Hard zero-leakage post-check on all stable surfaces
$stableSurfaces = @('latest.json', 'updates/latest.json', 'installer/latest.json', 'index.html')
if ($ocrMirroredCount -gt 0) { $stableSurfaces += 'ocr/latest.json' }
foreach ($stableSurface in $stableSurfaces) {
    $surfaceContent = Get-Content -LiteralPath (Join-Path $OutputDir $stableSurface) -Raw -Encoding UTF8
    if ($surfaceContent -match '-rc\.\d+') {
        throw "Preview RC tag leaked into stable surface: $stableSurface"
    }
    if ($stableSurface.EndsWith('.json') -and ($surfaceContent -match '"prerelease"\s*:\s*true')) {
        throw "Prerelease flag leaked into stable JSON manifest: $stableSurface"
    }
}

Write-Output "Prepared Cloudflare Pages bundle at $OutputDir (companion $tag, installer $InstallerTag, activePreviews=$($previewReleaseEntries.Count))" 
