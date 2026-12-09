param(
    [Parameter(Mandatory)][string]$PhoneApk,
    [string]$WearEngineSdkZip,
    [string]$ProjectDirectory
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$apk = (Resolve-Path -LiteralPath $PhoneApk).Path
$androidSdk = $env:ANDROID_HOME
if (-not $androidSdk) { $androidSdk = $env:ANDROID_SDK_ROOT }
if (-not $androidSdk) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
$tools = Get-ChildItem -LiteralPath (Join-Path $androidSdk 'build-tools') -Directory |
    Where-Object {
        $_.Name -match '^\d+\.\d+\.\d+$' -and
        (Test-Path -LiteralPath (Join-Path $_.FullName 'apksigner.bat')) -and
        (Test-Path -LiteralPath (Join-Path $_.FullName 'aapt2.exe'))
    } | Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (-not $tools) { throw 'Android SDK Build-Tools with aapt2 and apksigner are required.' }

$phonePackage = 'com.otrong.carcontrol.phone'
$apkTool = Join-Path $tools.FullName 'aapt2.exe'
$badging = & $apkTool dump badging $apk
if ($LASTEXITCODE -ne 0 -or -not ($badging -match "^package: name='$phonePackage'")) {
    throw 'Choose the signed Pocket Car Control Android phone APK.'
}
$manifest = & $apkTool dump xmltree $apk --file AndroidManifest.xml
if ($LASTEXITCODE -ne 0 -or -not ($manifest -match 'com\.huawei\.hms\.client\.appid')) {
    throw 'Choose the watch preview phone APK with Wear Engine support.'
}
$resources = & $apkTool dump resources $apk
if ($LASTEXITCODE -ne 0 -or ($resources -join "`n") -notmatch 'string/huawei_wear_app_id\r?\n\s+\(\) "120082997"') {
    throw 'The preview APK must use the approved Wear Engine App ID 120082997.'
}
$cert = & (Join-Path $tools.FullName 'apksigner.bat') verify --print-certs $apk
if ($LASTEXITCODE -ne 0) { throw 'Phone APK signature verification failed.' }
$match = [regex]::Match(($cert -join [Environment]::NewLine), 'Signer #1 certificate SHA-256 digest: ([a-fA-F0-9]{64})')
if (-not $match.Success) { throw 'Could not read the phone APK signing fingerprint.' }
$fingerprint = $match.Groups[1].Value.ToUpperInvariant()

$archiveHash = '64130a347647f00d734662523b5a26daca015e87ece7d5d916f19753759a1b56'
if (-not $WearEngineSdkZip) {
    $sdkCache = Join-Path $repo '.local\huawei-lite-sdk'
    New-Item -ItemType Directory -Path $sdkCache -Force | Out-Null
    $WearEngineSdkZip = Join-Path $sdkCache 'WearEngine-LiteWearable-5.0.2.306.zip'
    if (-not (Test-Path -LiteralPath $WearEngineSdkZip)) {
        $url = 'https://appfile1.hicloud.com/FileServer/getFile/app/011/111/111/0000000000011111111.20220209161346.43522763262440395126943714914431:20471231000000:0001:8EDF4876685B8F87BCACBB9324B8D8323327254529AC2EC0D784E297D66CA9CD.zip?needInitFileName=true'
        $download = $WearEngineSdkZip + '.download'
        & curl.exe --fail --silent --show-error --location --connect-timeout 15 --max-time 60 $url -o $download
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $download -Algorithm SHA256).Hash -ne $archiveHash) {
            throw 'Wear Engine SDK download failed verification. Supply the official ZIP with -WearEngineSdkZip.'
        }
        Move-Item -LiteralPath $download -Destination $WearEngineSdkZip
    }
}
$sdkZip = (Resolve-Path -LiteralPath $WearEngineSdkZip).Path
if ((Get-FileHash -LiteralPath $sdkZip -Algorithm SHA256).Hash -ne $archiveHash) {
    throw 'The Wear Engine Lite 5.0.2.306 ZIP fingerprint does not match the Huawei download.'
}

if (-not $ProjectDirectory) {
    $ProjectDirectory = Join-Path $repo 'artifacts\huawei-gt6-preview\wrist-car-control-huawei-lite'
}
$destination = [System.IO.Path]::GetFullPath($ProjectDirectory)
if (Test-Path -LiteralPath $destination) {
    throw 'Choose a new output directory to preserve any existing DevEco project and signing configuration.'
}
New-Item -ItemType Directory -Path $destination | Out-Null
Get-ChildItem -LiteralPath (Join-Path $repo 'huawei\watch-lite') -Force |
    Copy-Item -Destination $destination -Recurse
$pages = Join-Path $destination 'entry\src\main\js\MainAbility\pages'
$utf8 = [System.Text.UTF8Encoding]::new($false)
$phoneIdentity = @(
    "export const PHONE_PACKAGE = '$phonePackage';"
    "export const PHONE_CERT_SHA256 = '$fingerprint';"
)
[System.IO.File]::WriteAllLines((Join-Path $pages 'phone-identity.js'), $phoneIdentity, $utf8)
$config = Join-Path $destination 'entry\src\main\config.json'
$watch = Get-Content -Raw -Encoding utf8 -LiteralPath $config | ConvertFrom-Json
$watch.module | Add-Member -NotePropertyName metaData -NotePropertyValue @{
    customizeData = @(@{ name = 'supportLists'; value = "${phonePackage}:${fingerprint}"; extra = '' })
}
[System.IO.File]::WriteAllText($config, ($watch | ConvertTo-Json -Depth 20) + [Environment]::NewLine, $utf8)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::OpenRead($sdkZip)
try {
    $sdkEntry = $archive.GetEntry('wearengine-litewearable-5.0.2.306/wearengine.js')
    if (-not $sdkEntry) { throw 'The verified SDK ZIP did not contain wearengine.js.' }
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($sdkEntry, (Join-Path $pages 'wearengine.js'))
} finally {
    $archive.Dispose()
}

$media = Join-Path $destination 'entry\src\main\resources\base\media'
New-Item -ItemType Directory -Path $media | Out-Null
Copy-Item -LiteralPath (Join-Path $repo 'band\src\common\icon.png') -Destination (Join-Path $media 'icon.png')
Get-Item -LiteralPath $destination
