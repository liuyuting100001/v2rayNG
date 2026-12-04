# Windows local build; no GitHub Actions, no uninstall, no signing secrets in Git.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$log = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-LocalBuild.txt'
Start-Transcript -Path $log -Force
try {
    function Check-Exit([string]$step) {
        if ($LASTEXITCODE -ne 0) { throw "$step failed (exit $LASTEXITCODE)" }
    }
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
        Where-Object { $_ -and (Test-Path "$_\platform-tools\adb.exe") } | Select-Object -First 1
    if (!$sdk) { throw 'Android SDK not found' }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    $java = @($env:JAVA_HOME, "$env:ProgramFiles\Android\Android Studio\jbr") |
        Where-Object { $_ -and (Test-Path "$_\bin\java.exe") -and (Test-Path "$_\bin\keytool.exe") } | Select-Object -First 1
    if (!$java) { throw 'JDK not found; set JAVA_HOME to Android Studio jbr or JDK 21' }
    $env:JAVA_HOME = $java
    $env:Path = "$java\bin;$env:Path"
    & "$java\bin\java.exe" -version
    $adb = "$sdk\platform-tools\adb.exe"
    $signer = "$sdk\build-tools\37.0.0\apksigner.bat"
    if (!(Test-Path "$sdk\platforms\android-37.1\android.jar") -or !(Test-Path $signer)) {
        $manager = Get-ChildItem "$sdk\cmdline-tools" -Filter sdkmanager.bat -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
        if (!$manager) { throw 'SDK 37.1 / Build Tools 37.0.0 missing; SDK command-line tools unavailable' }
        & $manager.FullName --sdk_root=$sdk 'platforms;android-37.1' 'build-tools;37.0.0'
        Check-Exit 'SDK installation'
    }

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

    # Resolve the maintained GPL-3.0 blocklist at a specific Git commit. Preserve
    # the original data and license, and log the source revision and SHA-256.
    $privacyAssets = Join-Path $root 'V2rayNG\app\src\main\assets\privacy'
    New-Item -ItemType Directory -Force $privacyAssets | Out-Null
    $listRevision = (Invoke-RestMethod 'https://api.github.com/repos/hagezi/dns-blocklists/commits/main').sha
    if ($listRevision -notmatch '^[a-f0-9]{40}    Set-Content -Path local.properties -Value ('sdk.dir=' + $sdk.Replace('\','/')) -Encoding ASCII
    & .\gradlew.bat :app:licenseFdroidReleaseReport :app:testFdroidReleaseUnitTest :app:assembleFdroidRelease '-PABI_FILTERS=arm64-v8a'
    Check-Exit 'Gradle'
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
    $serial = 'R5CX21RL8BE'
    if ((& $adb -s $serial get-state 2>$null) -eq 'device') {
        $paths = & $adb -s $serial shell pm path com.v2ray.ang.fdroid
        $base = $paths | Where-Object { $_ -match '^package:.*/base\.apk$' } | Select-Object -First 1
        if ($base) {
            $installed = Join-Path $cache 'installed-base.apk'
            & $adb -s $serial pull ($base.Trim() -replace '^package:','') $installed
            Check-Exit 'Read installed APK certificate'
            $oldCert = Get-Cert $installed
            Write-Host "Installed certificate: $oldCert"
            if ($newCert -eq $oldCert) {
                & $adb -s $serial install -r $out
                Check-Exit 'ADB update'
            } else {
                Write-Host 'SIGNATURE MISMATCH: existing app preserved. No installation or uninstall performed.'
            }
        } else {
            Write-Host 'Existing package not found; APK built, not installed automatically.'
        }
    }
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Stop-Transcript
    Write-Host "Log: $log"
}
) { throw 'Invalid tracker-list revision' }
    $raw = "https://raw.githubusercontent.com/hagezi/dns-blocklists/$listRevision"
    $listTemp = Join-Path $privacyAssets 'native.samsung-onlydomains.txt.partial'
    $licenseTemp = Join-Path $privacyAssets 'HAGEZI-LICENSE.txt.partial'
    Invoke-WebRequest -UseBasicParsing "$raw/wildcard/native.samsung-onlydomains.txt" -OutFile $listTemp
    Invoke-WebRequest -UseBasicParsing "$raw/LICENSE" -OutFile $licenseTemp
    $validDomains = @(Get-Content $listTemp | Where-Object { $_ -match '^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+    Set-Content -Path local.properties -Value ('sdk.dir=' + $sdk.Replace('\','/')) -Encoding ASCII
    & .\gradlew.bat :app:licenseFdroidReleaseReport :app:assembleFdroidRelease '-PABI_FILTERS=arm64-v8a'
    Check-Exit 'Gradle'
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
    $serial = 'R5CX21RL8BE'
    if ((& $adb -s $serial get-state 2>$null) -eq 'device') {
        $paths = & $adb -s $serial shell pm path com.v2ray.ang.fdroid
        $base = $paths | Where-Object { $_ -match '^package:.*/base\.apk$' } | Select-Object -First 1
        if ($base) {
            $installed = Join-Path $cache 'installed-base.apk'
            & $adb -s $serial pull ($base.Trim() -replace '^package:','') $installed
            Check-Exit 'Read installed APK certificate'
            $oldCert = Get-Cert $installed
            Write-Host "Installed certificate: $oldCert"
            if ($newCert -eq $oldCert) {
                & $adb -s $serial install -r $out
                Check-Exit 'ADB update'
            } else {
                Write-Host 'SIGNATURE MISMATCH: existing app preserved. No installation or uninstall performed.'
            }
        } else {
            Write-Host 'Existing package not found; APK built, not installed automatically.'
        }
    }
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Stop-Transcript
    Write-Host "Log: $log"
}
 })
    if ($validDomains.Count -lt 20 -or $validDomains.Count -gt 20000) { throw 'Unexpected tracker-list format or size' }
    if ((Get-Content $licenseTemp -Raw) -notmatch 'GNU GENERAL PUBLIC LICENSE') { throw 'Unexpected tracker-list license' }
    Move-Item $listTemp (Join-Path $privacyAssets 'native.samsung-onlydomains.txt') -Force
    Move-Item $licenseTemp (Join-Path $privacyAssets 'HAGEZI-LICENSE.txt') -Force
    Set-Content (Join-Path $privacyAssets 'HAGEZI-SOURCE.txt') "https://github.com/hagezi/dns-blocklists/tree/$listRevision" -Encoding ASCII
    Write-Host "HaGeZi revision: $listRevision"
    Get-FileHash (Join-Path $privacyAssets 'native.samsung-onlydomains.txt') -Algorithm SHA256

    Set-Location "$root\V2rayNG"
    Set-Content -Path local.properties -Value ('sdk.dir=' + $sdk.Replace('\','/')) -Encoding ASCII
    & .\gradlew.bat :app:licenseFdroidReleaseReport :app:assembleFdroidRelease '-PABI_FILTERS=arm64-v8a'
    Check-Exit 'Gradle'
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
    $serial = 'R5CX21RL8BE'
    if ((& $adb -s $serial get-state 2>$null) -eq 'device') {
        $paths = & $adb -s $serial shell pm path com.v2ray.ang.fdroid
        $base = $paths | Where-Object { $_ -match '^package:.*/base\.apk$' } | Select-Object -First 1
        if ($base) {
            $installed = Join-Path $cache 'installed-base.apk'
            & $adb -s $serial pull ($base.Trim() -replace '^package:','') $installed
            Check-Exit 'Read installed APK certificate'
            $oldCert = Get-Cert $installed
            Write-Host "Installed certificate: $oldCert"
            if ($newCert -eq $oldCert) {
                & $adb -s $serial install -r $out
                Check-Exit 'ADB update'
            } else {
                Write-Host 'SIGNATURE MISMATCH: existing app preserved. No installation or uninstall performed.'
            }
        } else {
            Write-Host 'Existing package not found; APK built, not installed automatically.'
        }
    }
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Stop-Transcript
    Write-Host "Log: $log"
}
