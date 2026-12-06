# Optional, local-only ARM64 Xray build. Stock builds never invoke this script.
param(
    [Parameter(Mandatory=$true)][string]$Root,
    [Parameter(Mandatory=$true)][string]$Cache,
    [Parameter(Mandatory=$true)][string]$Sdk,
    [Parameter(Mandatory=$true)][string]$StockAar
)
$ErrorActionPreference = 'Stop'
$library = Join-Path $Root 'AndroidLibXrayLite'
$patch = Join-Path $PSScriptRoot 'patches\xray-safe-preconnect.patch'
$rev = (& git -C $library rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $rev -ne '00cddceb64d03d36f872528a10138a11906456ff') {
    throw 'Preconnect patch must be reviewed against the new native dependency revision.'
}
$key = (Get-FileHash -LiteralPath $patch -Algorithm SHA256).Hash.Substring(0,16) + '-' +
    (Get-FileHash -LiteralPath $PSCommandPath -Algorithm SHA256).Hash.Substring(0,16) + '-' +
    (Get-FileHash -LiteralPath $StockAar -Algorithm SHA256).Hash.Substring(0,16)
$aar = Join-Path $Cache "preconnect-$key-arm64.aar"
$hashFile = "$aar.sha256"
if ((Test-Path -LiteralPath $aar) -and (Test-Path -LiteralPath $hashFile) -and
    (Get-FileHash -LiteralPath $aar -Algorithm SHA256).Hash -eq (Get-Content -LiteralPath $hashFile -Raw).Trim()) {
    Write-Host 'CACHE HIT: patched Xray ARM64 core'
    return $aar
}
$go = Get-Command go.exe -ErrorAction SilentlyContinue
if (!$go) { throw 'Optional preconnect build requires Go (go.exe in PATH). The stock build is unchanged.' }
$ndk = Join-Path $Sdk 'ndk\29.0.14206865'
if (!(Test-Path -LiteralPath (Join-Path $ndk 'source.properties'))) {
    throw 'Optional preconnect build requires Android SDK NDK 29.0.14206865.'
}
$work = Join-Path $Cache ("preconnect-work-" + [Guid]::NewGuid().ToString('N'))
$oldPath = $env:PATH
$oldGobin = $env:GOBIN
$oldNdk = $env:ANDROID_NDK_HOME
$oldNdkRoot = $env:ANDROID_NDK_ROOT
New-Item -ItemType Directory -Path $work -Force | Out-Null
Push-Location $work
try {
    function NativeCheck([string]$step) {
        if ($LASTEXITCODE -ne 0) { throw "$step failed ($LASTEXITCODE)" }
    }
    $archive = Join-Path $work 'source.zip'
    & git -C $library archive --format=zip "--output=$archive" HEAD
    NativeCheck 'Export native source'
    $src = Join-Path $work 'source'
    Expand-Archive -LiteralPath $archive -DestinationPath $src
    Set-Location $src
    $module = & $go.Source mod download -json 'github.com/xtls/xray-core@v1.260327.1-0.20261109052709-676eaf66f8f0' | Out-String
    NativeCheck 'Download pinned Xray source'
    $module = $module | ConvertFrom-Json
    if (!$module.Dir -or $module.Error) { throw 'Pinned Xray source download failed' }
    $core = Join-Path $src 'xray-local'
    Copy-Item -LiteralPath $module.Dir -Destination $core -Recurse
    Get-ChildItem -LiteralPath $core -Recurse -File | Where-Object IsReadOnly | ForEach-Object { $_.IsReadOnly = $false }
    Push-Location $core
    try {
        & git apply --unidiff-zero --check $patch
        NativeCheck 'Check pinned patch'
        & git apply --unidiff-zero $patch
        NativeCheck 'Apply pinned patch'
        & $go.Source fmt ./proxy/vless/outbound | Out-Host
        NativeCheck 'Format native patch'
    } finally { Pop-Location }
    & $go.Source mod edit '-replace=github.com/xtls/xray-core=./xray-local'
    NativeCheck 'Select patched module'

    # Use the same verified routing assets as the stock AAR; never change DNS/routing data.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($StockAar)
    try {
        New-Item -ItemType Directory -Path (Join-Path $src 'assets') -Force | Out-Null
        foreach ($name in @('geoip.dat','geosite.dat','geoip-only-cn-private.dat')) {
            $entry = $zip.GetEntry("assets/$name")
            if (!$entry -or $entry.Length -le 0) { throw "Stock AAR asset unavailable: $name" }
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,(Join-Path $src "assets\$name"),$true)
        }
    } finally { $zip.Dispose() }
    $env:ANDROID_NDK_HOME = $ndk
    $env:ANDROID_NDK_ROOT = $ndk
    $env:GOBIN = Join-Path $work 'bin'
    $env:PATH = "$env:GOBIN;$oldPath"
    $mobile = 'v0.0.0-20261117202452-47699113848a'
    & $go.Source install "golang.org/x/mobile/cmd/gomobile@$mobile" "golang.org/x/mobile/cmd/gobind@$mobile"
    NativeCheck 'Install pinned gomobile tools'
    & $go.Source test github.com/xtls/xray-core/proxy/vless/outbound -run '^TestSafePreconnect' -count=1 | Out-Host
    NativeCheck 'Native preconnect regression tests'
    $mobileExe = Join-Path $env:GOBIN 'gomobile.exe'
    $tmpAar = Join-Path $work 'libv2ray.aar'
    & $mobileExe bind -target=android/arm64 -androidapi 24 -trimpath '-ldflags=-s -w -buildid= -checklinkname=0' -o $tmpAar ./ | Out-Host
    NativeCheck 'Build local ARM64 AAR'
    $zip = [IO.Compression.ZipFile]::OpenRead($tmpAar)
    try {
        foreach ($name in @('jni/arm64-v8a/libgojni.so','classes.jar','assets/geoip.dat','assets/geosite.dat','assets/geoip-only-cn-private.dat')) {
            $entry = $zip.GetEntry($name)
            if (!$entry -or $entry.Length -le 0) { throw "Patched AAR missing: $name" }
        }
    } finally { $zip.Dispose() }
    Move-Item -LiteralPath $tmpAar -Destination $aar -Force
    (Get-FileHash -LiteralPath $aar -Algorithm SHA256).Hash | Set-Content -LiteralPath $hashFile -Encoding ASCII
    return $aar
} finally {
    Pop-Location
    $env:PATH = $oldPath
    $env:GOBIN = $oldGobin
    $env:ANDROID_NDK_HOME = $oldNdk
    $env:ANDROID_NDK_ROOT = $oldNdkRoot
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
