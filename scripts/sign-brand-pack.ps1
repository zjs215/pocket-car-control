param(
    [Parameter(Mandatory)] [string]$Rules,
    [Parameter(Mandatory)] [string]$Key,
    [Parameter(Mandatory)] [string]$Output,
    [string]$AssetsRoot
)
$ErrorActionPreference = 'Stop'
$openssl = Get-Command openssl -ErrorAction SilentlyContinue
$program = if ($openssl) { $openssl.Source } else { 'C:\Program Files\Git\usr\bin\openssl.exe' }
$rulesPath = (Resolve-Path -LiteralPath $Rules).Path
$keyPath = (Resolve-Path -LiteralPath $Key).Path
$rules = Get-Content -LiteralPath $rulesPath -Raw | ConvertFrom-Json
if ($rules.schema -eq 2) {
    if (!$rules.icon -or !$rules.icon.path -or !$rules.icon.sha256) { throw 'Schema 2 requires icon.path and icon.sha256.' }
    $prefix = $rules.id.ToLowerInvariant() + '/v' + $rules.version + '/'
    if (!$rules.icon.path.StartsWith($prefix)) { throw "Icon path must stay inside $prefix" }
    if ($AssetsRoot) {
        $iconPath = Join-Path (Resolve-Path -LiteralPath $AssetsRoot).Path $rules.icon.path
        if (!(Test-Path -LiteralPath $iconPath -PathType Leaf)) { throw "Missing icon: $iconPath" }
        $bytes = [IO.File]::ReadAllBytes($iconPath)
        if ($bytes.Length -eq 0 -or $bytes.Length -gt 128 * 1024) { throw 'Icon size is outside 1..131072 bytes.' }
        $hash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
        if ($hash -ne $rules.icon.sha256) { throw 'Icon SHA-256 does not match the rules file.' }
    }
} elseif ($rules.schema -eq 3) {
    foreach ($inlineKey in @('iconInline', 'darkIconInline')) {
        if ($rules.PSObject.Properties.Name -contains $inlineKey -and ![string]::IsNullOrWhiteSpace([string]$rules.$inlineKey)) {
            $rawB64 = ([string]$rules.$inlineKey).Trim()
            if ($rawB64 -match '^data:image/(?:webp|png);base64,(.+)$') { $rawB64 = $Matches[1] }
            $inlineBytes = [Convert]::FromBase64String(($rawB64 -replace '\s', ''))
            if ($inlineBytes.Length -eq 0 -or $inlineBytes.Length -gt 12 * 1024) {
                throw "Schema 3 $inlineKey must decode to 1..12288 bytes."
            }
        }
    }
}
$signatureFile = New-TemporaryFile
$pubDerFile = New-TemporaryFile
try {
    & $program pkey -in $keyPath -pubout -outform DER -out $pubDerFile.FullName
    if ($LASTEXITCODE -ne 0) { throw 'Failed to derive public key SPKI DER for kid.' }
    $pubDerBytes = [IO.File]::ReadAllBytes($pubDerFile.FullName)
    $kid = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($pubDerBytes)).ToLowerInvariant().Substring(0, 16)

    & $program dgst -sha256 -sign $keyPath -out $signatureFile.FullName $rulesPath
    if ($LASTEXITCODE -ne 0) { throw 'Brand pack signing failed.' }
    [ordered]@{
        kid       = $kid
        payload   = [Convert]::ToBase64String([IO.File]::ReadAllBytes($rulesPath))
        signature = [Convert]::ToBase64String([IO.File]::ReadAllBytes($signatureFile.FullName))
    } | ConvertTo-Json -Compress | Set-Content -LiteralPath $Output -Encoding ascii
} finally {
    Remove-Item -LiteralPath $signatureFile.FullName -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $pubDerFile.FullName -ErrorAction SilentlyContinue
}