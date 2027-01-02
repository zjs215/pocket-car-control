param(
    [switch]$ValidateOnly,
    [ValidateSet('debug', 'release')]
    [string]$Mode = 'release',
    [string]$SigningDir = 'D:\zzz\huawei-watch-stage-signing',
    [string]$ProfileFiles = '',
    [string]$UnsignedHap = '',
    [string]$OutputDir = '',
    [switch]$SkipSign
)

$ErrorActionPreference = 'Stop'

& node (Join-Path $PSScriptRoot 'sync-wear-session-core.mjs') --check
if ($LASTEXITCODE -ne 0) { throw 'Wearable shared session core drift check failed.' }

$nodeArgs = @(
    (Join-Path $PSScriptRoot 'build-huawei-watch-stage.mjs'),
    '--mode', $Mode,
    '--signing-dir', $SigningDir
)
if (![string]::IsNullOrWhiteSpace($ProfileFiles)) {
    $nodeArgs += @('--profile-files', $ProfileFiles)
}
if (![string]::IsNullOrWhiteSpace($UnsignedHap)) {
    $nodeArgs += @('--unsigned-hap', $UnsignedHap)
}
if (![string]::IsNullOrWhiteSpace($OutputDir)) {
    $nodeArgs += @('--output-dir', $OutputDir)
}
if ($SkipSign) {
    $nodeArgs += '--skip-sign'
}
if ($ValidateOnly) {
    $nodeArgs += '--validate-only'
}

& node @nodeArgs
if ($LASTEXITCODE -ne 0) {
    throw "Huawei Stage Wearable build/validation failed (exit code $LASTEXITCODE)."
}
