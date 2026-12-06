# Local ARM64 Xray build. Verified portable Go and NDK are provisioned on demand.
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
# Use a pinned, official portable Go toolchain; no global install/PATH changes.
$goHome = Join-Path $Cache 'go1.27.4-windows-amd64'
$goExe = Join-Path $goHome 'go\bin\go.exe'
$goZip = Join-Path $Cache 'go1.27.4.windows-amd64.zip'
$goSha = '178ab98950ac69ab25069307dc6ade79f3816e414cce95b4da166a115cde1e7e'
if (!(Test-Path -LiteralPath $goExe)) {
    if (!(Test-Path -LiteralPath $goZip) -or (Get-FileHash -LiteralPath $goZip -Algorithm SHA256).Hash -ne $goSha) {
        Write-Host 'Downloading verified portable Go 1.27.4...'
        Invoke-WebRequest -UseBasicParsing 'https://go.dev/dl/go1.27.4.windows-amd64.zip' -OutFile "$goZip.partial" -TimeoutSec 600
        if ((Get-FileHash -LiteralPath "$goZip.partial" -Algorithm SHA256).Hash -ne $goSha) {
            Remove-Item -LiteralPath "$goZip.partial" -Force
            throw 'Go archive SHA256 mismatch'
        }
        Move-Item -LiteralPath "$goZip.partial" -Destination $goZip -Force
    }
    $stageGo = "$goHome.partial"
    if (Test-Path -LiteralPath $stageGo) { Remove-Item -LiteralPath $stageGo -Recurse -Force }
    Expand-Archive -LiteralPath $goZip -DestinationPath $stageGo
    if (!(Test-Path -LiteralPath (Join-Path $stageGo 'go\bin\go.exe'))) { throw 'Portable Go extraction failed' }
    if (Test-Path -LiteralPath $goHome) { Remove-Item -LiteralPath $goHome -Recurse -Force }
    Move-Item -LiteralPath $stageGo -Destination $goHome
}
$ndk = Join-Path $Sdk 'ndk\29.0.14206865'
if (!(Test-Path -LiteralPath (Join-Path $ndk 'source.properties'))) {
    $manager = @("$Sdk\cmdline-tools\latest\bin\sdkmanager.bat") +
        @(Get-ChildItem -LiteralPath "$Sdk\cmdline-tools" -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName 'bin\sdkmanager.bat' })
    $manager = $manager | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    if (!$manager) { throw 'Android SDK command-line tools are missing; cannot install the required NDK.' }
    Write-Host 'Installing Android NDK 29.0.14206865 (one-time)...'
    # Windows PowerShell 5.1 / cmd.exe can split the semicolon in SDK package IDs.
    # sdkmanager's documented package-file mode avoids passing that ID on the command line.
    $packageFile = Join-Path $Cache ("ndk-packages-" + [Guid]::NewGuid().ToString('N') + ".txt")
    try {
        [IO.File]::WriteAllText($packageFile, "ndk;29.0.14206865" + [Environment]::NewLine, [Text.Encoding]::ASCII)
        & $manager "--sdk_root=$Sdk" "--package_file=$packageFile" | Out-Host
        $installExit = $LASTEXITCODE
        if ($installExit -ne 0 -or !(Test-Path -LiteralPath (Join-Path $ndk 'source.properties'))) {
            throw "NDK installation failed (sdkmanager exit $installExit); expected $ndk. See SDK manager output above."
        }
    } finally {
        Remove-Item -LiteralPath $packageFile -Force -ErrorAction SilentlyContinue
    }
}
$work = Join-Path $Cache ("preconnect-work-" + [Guid]::NewGuid().ToString('N'))
$oldPath = $env:PATH
$oldGobin = $env:GOBIN
$oldNdk = $env:ANDROID_NDK_HOME
$oldNdkRoot = $env:ANDROID_NDK_ROOT
$oldGoRoot = $env:GOROOT
$oldGoToolchain = $env:GOTOOLCHAIN
New-Item -ItemType Directory -Path $work -Force | Out-Null
Push-Location $work
try {
    $env:GOROOT = Join-Path $goHome 'go'
    $env:GOTOOLCHAIN = 'local'
    $env:PATH = "$env:GOROOT\bin;$oldPath"
    function NativeCheck([string]$step) {
        if ($LASTEXITCODE -ne 0) { throw "$step failed ($LASTEXITCODE)" }
    }
    $archive = Join-Path $work 'source.zip'
    & git -C $library archive --format=zip "--output=$archive" HEAD
    NativeCheck 'Export native source'
    $src = Join-Path $work 'source'
    Expand-Archive -LiteralPath $archive -DestinationPath $src
    Set-Location $src
    $module = & $goExe mod download -json 'github.com/xtls/xray-core@v1.260327.1-0.20261109052709-676eaf66f8f0' | Out-String
    NativeCheck 'Download pinned Xray source'
    $module = $module | ConvertFrom-Json
    if (!$module.Dir -or $module.Error) { throw 'Pinned Xray source download failed' }
    $core = Join-Path $src 'xray-local'
    Copy-Item -LiteralPath $module.Dir -Destination $core -Recurse
    Get-ChildItem -LiteralPath $core -Recurse -File | Where-Object IsReadOnly | ForEach-Object { $_.IsReadOnly = $false }
    Push-Location $core
    try {
        # Use a dedicated Git root and a normalized patch file. Never apply against
        # a parent repository or silently accept a mismatched upstream source.
        & git init --quiet .
        NativeCheck 'Initialize isolated native source repository'
        $normalizedPatch = Join-Path $work 'xray-safe-preconnect.normalized.patch'
        $patchText = [IO.File]::ReadAllText($patch).Replace("`r`n", "`n").TrimEnd("`r", "`n") + "`n"
        [IO.File]::WriteAllText($normalizedPatch, $patchText, (New-Object System.Text.UTF8Encoding($false)))
        function Apply-NativePatch([bool]$CheckOnly) {
            $oldPreference = $ErrorActionPreference
            try {
                $ErrorActionPreference = 'Continue'
                $gitArgs = @('-c', 'core.autocrlf=false', 'apply', '--recount', '--verbose')
                if ($CheckOnly) { $gitArgs += '--check' }
                $gitArgs += $normalizedPatch
                $messages = & git @gitArgs 2>&1
                $code = $LASTEXITCODE
                $messages | ForEach-Object { Write-Host $_.ToString() }
                if ($code -ne 0) {
                    throw "Native patch failed (check=$CheckOnly, exit=$code): $($messages -join ' | ')"
                }
            } finally { $ErrorActionPreference = $oldPreference }
        }
        Apply-NativePatch $true
        Apply-NativePatch $false
        if (!(Test-Path -LiteralPath 'proxy/vless/outbound/safe_preconnect.go') -or
            !(Test-Path -LiteralPath 'proxy/vless/outbound/safe_preconnect_test.go') -or
            !(Select-String -LiteralPath 'proxy/vless/outbound/outbound.go' -SimpleMatch 'h.prePool.take()' -Quiet)) {
            throw 'Native patch verification failed: expected files or handler changes missing.'
        }
        & (Join-Path $env:GOROOT 'bin\gofmt.exe') -w 'proxy/vless/outbound/outbound.go' 'proxy/vless/outbound/safe_preconnect.go' 'proxy/vless/outbound/safe_preconnect_test.go'
        NativeCheck 'Format native patch'
    } finally { Pop-Location }
    & $goExe mod edit '-replace=github.com/xtls/xray-core=./xray-local'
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
    $env:PATH = "$env:GOBIN;$env:GOROOT\bin;$oldPath"
    $mobile = 'v0.0.0-20261117202452-47699113848a'
    & $goExe install "golang.org/x/mobile/cmd/gomobile@$mobile" "golang.org/x/mobile/cmd/gobind@$mobile"
    NativeCheck 'Install pinned gomobile tools'
    $mobileExe = Join-Path $env:GOBIN 'gomobile.exe'
    & $mobileExe init | Out-Host
    NativeCheck 'Initialize gomobile'
    & $goExe mod tidy | Out-Host
    NativeCheck 'Resolve native binding dependencies'
    & $goExe test github.com/xtls/xray-core/proxy/vless/outbound -run '^TestSafePreconnect' -count=1 | Out-Host
    NativeCheck 'Native preconnect regression tests'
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
    $env:GOROOT = $oldGoRoot
    $env:GOTOOLCHAIN = $oldGoToolchain
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
