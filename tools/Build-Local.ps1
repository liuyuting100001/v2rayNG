# Windows local build; desktop APK only; no ADB and no signing secrets in Git.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$log = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-LocalBuild.txt'
Start-Transcript -Path $log -Force
try {
    function Check-Exit([string]$step) {
        if ($LASTEXITCODE -ne 0) { throw "$step failed (exit $LASTEXITCODE)" }
    }
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
        Where-Object { $_ -and (Test-Path "$_\platforms") } | Select-Object -First 1
    if (!$sdk) { throw 'Android SDK not found' }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    $java = @($env:JAVA_HOME, "$env:ProgramFiles\Android\Android Studio\jbr") |
        Where-Object { $_ -and (Test-Path "$_\bin\java.exe") -and (Test-Path "$_\bin\keytool.exe") } | Select-Object -First 1
    if (!$java) { throw 'JDK not found; set JAVA_HOME to Android Studio jbr or JDK 21' }
    $env:JAVA_HOME = $java
    $env:Path = "$java\bin;$env:Path"
    & "$java\bin\java.exe" -version
    # Let AGP resolve the exact SDK and build-tools packages from the project.
    # sdkmanager's new CLI forwarding can split semicolon package names on Windows.
    # AGP downloads missing packages when their licenses have already been accepted.
    $signer = "$sdk\build-tools\37.0.0\apksigner.bat"

    Set-Location $root
    & git submodule update --init AndroidLibXrayLite
    Check-Exit 'Xray submodule'
    $tag = (& git -C AndroidLibXrayLite describe --tags --abbrev=0).Trim()
    Check-Exit 'Xray tag'
    $libs = Join-Path $root 'V2rayNG\app\libs'
    New-Item -ItemType Directory -Force "$libs\arm64-v8a" | Out-Null

    function Get-ReleaseAsset($repo, $tag, $name, $dest) {
        $release = Invoke-RestMethod "https://api.github.com/repos/$repo/releases/tags/$tag"
        $asset = $release.assets | Where-Object { $_.name -eq $name } | Select-Object -First 1
        if (!$asset) { throw "Asset $name not found for $repo $tag" }
        if (!(Test-Path $dest) -or !(Test-Path "$dest.asset-id") -or (Get-Content "$dest.asset-id" -Raw).Trim() -ne "$($asset.id)") {
            Invoke-WebRequest -UseBasicParsing $asset.browser_download_url -OutFile "$dest.partial"
            Move-Item "$dest.partial" $dest -Force
            Set-Content "$dest.asset-id" "$($asset.id)"
        }
        if ($asset.digest -and $asset.digest.StartsWith('sha256:')) {
            if ((Get-FileHash $dest -Algorithm SHA256).Hash -ne $asset.digest.Substring(7)) { throw "SHA256 mismatch: $name" }
        }
    }

    Get-ReleaseAsset '2dust/AndroidLibXrayLite' $tag 'libv2ray.aar' "$libs\libv2ray.aar"
    $cache = Join-Path $env:LOCALAPPDATA 'v2rayNG-LocalBuild'
    New-Item -ItemType Directory -Force $cache | Out-Null
    $apk = Join-Path $cache 'upstream-2.4.4-arm64.apk'
    try {
        Get-ReleaseAsset '2dust/v2rayNG' '2.4.4' 'v2rayNG_2.4.4-fdroid_arm64-v8a.apk' $apk
    } catch {
        Get-ReleaseAsset '2dust/v2rayNG' 'v2.4.4' 'v2rayNG_2.4.4-fdroid_arm64-v8a.apk' $apk
    }
    # Reuse the exact release's unmodified native HEV libraries. Kotlin-only development.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($apk)
    try {
        foreach ($name in @('libhevsockstun.so','libhev-socks5-tunnel.so')) {
            $entry = $zip.GetEntry("lib/arm64-v8a/$name")
            if (!$entry) { throw "Native dependency missing: $name" }
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, "$libs\arm64-v8a\$name", $true)
        }
    } finally { $zip.Dispose() }

    # Resolve public blocklist data at a specific upstream revision.
    $privacyAssets = Join-Path $root 'V2rayNG\app\src\main\assets\privacy'
    New-Item -ItemType Directory -Force $privacyAssets | Out-Null
    $listRevision = (Invoke-RestMethod 'https://api.github.com/repos/hagezi/dns-blocklists/commits/main').sha
    if ($listRevision -notmatch '^[a-f0-9]{40}$') { throw 'Invalid tracker-list revision' }
    $raw = "https://raw.githubusercontent.com/hagezi/dns-blocklists/$listRevision"
    $listTemp = Join-Path $privacyAssets 'native.samsung-onlydomains.txt.partial'
    $licenseTemp = Join-Path $privacyAssets 'HAGEZI-LICENSE.txt.partial'
    Invoke-WebRequest -UseBasicParsing "$raw/wildcard/native.samsung-onlydomains.txt" -OutFile $listTemp
    Invoke-WebRequest -UseBasicParsing "$raw/LICENSE" -OutFile $licenseTemp
    $validDomains = @(Get-Content $listTemp | Where-Object { $_ -match '^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+$' })
    if ($validDomains.Count -lt 20 -or $validDomains.Count -gt 20000) { throw 'Unexpected tracker-list format or size' }
    if ((Get-Content $licenseTemp -Raw) -notmatch 'GNU GENERAL PUBLIC LICENSE') { throw 'Unexpected tracker-list license' }
    Move-Item $listTemp (Join-Path $privacyAssets 'native.samsung-onlydomains.txt') -Force
    Move-Item $licenseTemp (Join-Path $privacyAssets 'HAGEZI-LICENSE.txt') -Force
    Set-Content (Join-Path $privacyAssets 'HAGEZI-SOURCE.txt') "https://github.com/hagezi/dns-blocklists/tree/$listRevision" -Encoding ASCII
    Write-Host "HaGeZi revision: $listRevision"
    Get-FileHash (Join-Path $privacyAssets 'native.samsung-onlydomains.txt') -Algorithm SHA256

    # Bundle only the publicly distributed, offline Exodus signature snapshot.
    $exodusRevision = (Invoke-RestMethod 'https://api.github.com/repos/TrackerControl/tracker-control-android/commits/master').sha
    if ($exodusRevision -notmatch '^[a-f0-9]{40}$') { throw 'Invalid Exodus snapshot revision' }
    $exodusTemp = Join-Path $privacyAssets 'exodus-trackers.json.partial'
    $exodusUrl = "https://raw.githubusercontent.com/TrackerControl/tracker-control-android/$exodusRevision/app/src/main/assets/trackers.json"
    Invoke-WebRequest -UseBasicParsing $exodusUrl -OutFile $exodusTemp
    $db = Get-Content $exodusTemp -Raw -Encoding UTF8 | ConvertFrom-Json
    if (@($db.trackers.PSObject.Properties).Count -lt 100) { throw 'Invalid Exodus snapshot' }
    Move-Item $exodusTemp (Join-Path $privacyAssets 'exodus-trackers.json') -Force
    Set-Content (Join-Path $privacyAssets 'EXODUS-SOURCE.txt') @(
        'Exodus Privacy tracker database, Open Database License 1.0',
        'https://opendatacommons.org/licenses/odbl/1-0/',
        'Original database: https://reports.exodus-privacy.eu.org/',
        "Unmodified snapshot: $exodusUrl"
    ) -Encoding UTF8
    Write-Host "Exodus snapshot: $exodusRevision"
    Get-FileHash (Join-Path $privacyAssets 'exodus-trackers.json') -Algorithm SHA256

    Set-Location "$root\V2rayNG"
    Set-Content -Path local.properties -Value ('sdk.dir=' + $sdk.Replace('\','/')) -Encoding ASCII
    # Discover tasks instead of assuming a variant-specific test name.
    $taskOutput = & .\gradlew.bat :app:tasks --all --console=plain '-PABI_FILTERS=arm64-v8a'
    Check-Exit 'Gradle task discovery'
    $taskText = $taskOutput -join [Environment]::NewLine
    $taskOutput | Out-Host
    $buildTasks = @()
    if ($taskText -match '(?m)^\s*licenseFdroidReleaseReport(?:\s|$)') { $buildTasks += ':app:licenseFdroidReleaseReport' }
    if ($taskText -match '(?m)^\s*testFdroidReleaseUnitTest(?:\s|$)') {
        $buildTasks += ':app:testFdroidReleaseUnitTest'
    } elseif ($taskText -match '(?m)^\s*testFdroidDebugUnitTest(?:\s|$)') {
        $buildTasks += ':app:testFdroidDebugUnitTest'
    } elseif ($taskText -match '(?m)^\s*test(?:\s|$)') {
        $buildTasks += ':app:test'
    } else {
        Write-Warning 'No JVM unit-test task exposed by AGP; APK will be built without a unit-test pass.'
    }
    $buildTasks += ':app:assembleFdroidRelease'
    Write-Host "Selected tasks: $($buildTasks -join ' ')"
    & .\gradlew.bat @buildTasks --console=plain '-PABI_FILTERS=arm64-v8a'
    Check-Exit 'Gradle'
    if (!(Test-Path $signer)) {
        $candidate = Get-ChildItem "$sdk\build-tools" -Directory -ErrorAction SilentlyContinue |
            Where-Object { Test-Path (Join-Path $_.FullName 'apksigner.bat') } |
            Sort-Object { try { [version]($_.Name -replace '-.*$','') } catch { [version]'0.0' } } -Descending |
            Select-Object -First 1
        if (!$candidate) { throw 'APK signing tool missing after SDK resolution' }
        $signer = Join-Path $candidate.FullName 'apksigner.bat'
    }
    $unsigned = Get-ChildItem 'app\build\outputs\apk\fdroid\release' -Filter '*arm64-v8a*.apk' | Select-Object -First 1
    if (!$unsigned) { throw 'Built ARM64 APK not found' }

    # Separate persistent local release key. DPAPI binds password to Windows user.
    $keystore = Join-Path $cache 'local-release.jks'
    $passwordFile = Join-Path $cache 'local-release.dpapi'
    if ((Test-Path $keystore) -xor (Test-Path $passwordFile)) { throw 'Local signing key/password pair incomplete; restore your backup' }
    if (!(Test-Path $keystore)) {
        $bytes = New-Object byte[] 24
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:V2NG_SIGN_PASS = [BitConverter]::ToString($bytes).Replace('-','')
        ConvertTo-SecureString $env:V2NG_SIGN_PASS -AsPlainText -Force | ConvertFrom-SecureString | Set-Content $passwordFile
        & "$java\bin\keytool.exe" -genkeypair -keystore $keystore -storetype PKCS12 -storepass:env V2NG_SIGN_PASS -keypass:env V2NG_SIGN_PASS -alias local -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=v2rayNG Local Build'
        Check-Exit 'Signing key creation'
    } else {
        $secret = Get-Content $passwordFile | ConvertTo-SecureString
        $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        try { $env:V2NG_SIGN_PASS = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
    }
    $desktop = [Environment]::GetFolderPath('Desktop')
    $out = Join-Path $desktop 'v2rayNG-local-arm64.apk'
    & $signer sign --ks $keystore --ks-key-alias local --ks-pass env:V2NG_SIGN_PASS --key-pass env:V2NG_SIGN_PASS --out $out $unsigned.FullName
    Check-Exit 'APK signing'
    function Get-Cert($path) {
        $result = & $signer verify --print-certs $path
        Check-Exit 'APK certificate verification'
        $cert = @($result | Select-String 'certificate SHA-256 digest:' | ForEach-Object { ($_.Line -split ': ',2)[1].Trim() })
        if ($cert.Count -ne 1) { throw 'Expected exactly one APK signer' }
        return $cert[0]
    }
    $newCert = Get-Cert $out
    Write-Host "APK: $out"
    Write-Host "Local signing certificate: $newCert"
    Write-Host 'BUILD SUCCESS: APK signed and verified. Desktop output only.'
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Stop-Transcript
    Write-Host "Log: $log"
}
