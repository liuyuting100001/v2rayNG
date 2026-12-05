# Windows local build; desktop APK only; no ADB and no signing secrets in Git.
$ErrorActionPreference = 'Stop'
$env:GIT_TERMINAL_PROMPT = '0'
$env:GCM_INTERACTIVE = 'Never'
$overallTimer = [Diagnostics.Stopwatch]::StartNew()
$root = Split-Path $PSScriptRoot -Parent
$log = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-LocalBuild.txt'
Start-Transcript -Path $log -Force
try {
    function Show-Stage([int]$completed, [string]$name) {
        $total = 7
        $width = 28
        $filled = [int][Math]::Floor($width * $completed / $total)
        $bar = ([string][char]0x2588 * $filled) + ([string][char]0x2591 * ($width - $filled))
        $elapsed = $overallTimer.Elapsed.ToString('mm\:ss')
        Write-Host ""
        $percent = [int][Math]::Floor(100 * $completed / $total)
        Write-Host ("  [{0}] {1,3}% | {2}/{3} | {4} | {5}" -f $bar,$percent,$completed,$total,$elapsed,$name) -ForegroundColor Cyan
        if ($completed -eq $total) {
            Write-Progress -Id 71 -Activity 'v2rayNG local build' -Completed
        } else {
            Write-Progress -Id 71 -Activity 'v2rayNG local build' -Status $name -PercentComplete $percent
        }
    }
    Show-Stage 0 'Check local SDK and Java'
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

    Show-Stage 1 'Resolve Xray and native libraries'
    Set-Location $root
    & git submodule update --init AndroidLibXrayLite
    Check-Exit 'Xray submodule'
    $tag = (& git -C AndroidLibXrayLite describe --tags --abbrev=0).Trim()
    Check-Exit 'Xray tag'
    $libs = Join-Path $root 'V2rayNG\app\libs'
    New-Item -ItemType Directory -Force "$libs\arm64-v8a" | Out-Null

    $cache = Join-Path $env:LOCALAPPDATA 'v2rayNG-LocalBuild'
    New-Item -ItemType Directory -Force $cache | Out-Null
    $refresh = $env:V2NG_CACHE_REFRESH -eq '1'
    $prepareTimer = [Diagnostics.Stopwatch]::StartNew()
    function File-Hash([string]$file) { (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash }
    function Read-Metadata([string]$file) {
        if (Test-Path $file) {
            try { Get-Content -LiteralPath $file -Raw | ConvertFrom-Json } catch { $null }
        }
    }
    function Save-Metadata([string]$file, $value) {
        $value | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath "$file.partial" -Encoding UTF8
        Move-Item -LiteralPath "$file.partial" -Destination $file -Force
    }
    function Is-Fresh([string]$file) {
        (!$refresh) -and (Test-Path $file) -and ((Get-Item $file).LastWriteTimeUtc -gt [DateTime]::UtcNow.AddHours(-24))
    }
    function Publish-IfChanged([string]$temp, [string]$dest) {
        if ((Test-Path $dest) -and ((File-Hash $temp) -eq (File-Hash $dest))) {
            Remove-Item -LiteralPath $temp -Force
        } else {
            Move-Item -LiteralPath $temp -Destination $dest -Force
        }
    }
    function Get-ReleaseAsset($repo, $tag, $name, $dest) {
        $metadataPath = "$dest.release-cache.json"
        $meta = Read-Metadata $metadataPath
        $identity = "$repo/$tag/$name"
        if ($meta -and $meta.identity -eq $identity -and (Is-Fresh $metadataPath) -and
            (Test-Path $dest) -and ((File-Hash $dest) -eq $meta.sha256)) {
            Write-Host "CACHE HIT release: $identity"
            return
        }
        $release = Invoke-RestMethod "https://api.github.com/repos/$repo/releases/tags/$tag" -TimeoutSec 45
        $asset = $release.assets | Where-Object { $_.name -eq $name } | Select-Object -First 1
        if (!$asset) { throw "Asset $name not found for $repo $tag" }
        $expected = if ($asset.digest -and $asset.digest.StartsWith('sha256:')) { $asset.digest.Substring(7) } else { $null }
        $verified = $false
        if (Test-Path $dest) {
            $actual = File-Hash $dest
            $verified = ($expected -and $actual -eq $expected) -or
                (!$expected -and $meta -and $meta.identity -eq $identity -and
                    "$($meta.assetId)" -eq "$($asset.id)" -and $actual -eq $meta.sha256)
        }
        if (!$verified) {
            Invoke-WebRequest -UseBasicParsing $asset.browser_download_url -OutFile "$dest.partial" -TimeoutSec 180
            $actual = File-Hash "$dest.partial"
            if ($expected -and $actual -ne $expected) { throw "SHA256 mismatch: $name" }
            if ((Get-Item "$dest.partial").Length -ne $asset.size) { throw "Size mismatch: $name" }
            Publish-IfChanged "$dest.partial" $dest
        }
        Save-Metadata $metadataPath @{ identity = $identity; assetId = "$($asset.id)"; sha256 = $actual }
        Write-Host "Release verified: $identity"
    }

    Get-ReleaseAsset '2dust/AndroidLibXrayLite' $tag 'libv2ray.aar' "$libs\libv2ray.aar"
    $apk = Join-Path $cache 'upstream-2.4.4-arm64.apk'
    $apkMeta = Read-Metadata "$apk.release-cache.json"
    if ($apkMeta -and $apkMeta.identity -like '2dust/v2rayNG/v2.4.4/*') {
        $apkTag = 'v2.4.4'
    } else { $apkTag = '2.4.4' }
    try {
        Get-ReleaseAsset '2dust/v2rayNG' $apkTag 'v2rayNG_2.4.4-fdroid_arm64-v8a.apk' $apk
    } catch {
        $alternate = if ($apkTag -eq '2.4.4') { 'v2.4.4' } else { '2.4.4' }
        Get-ReleaseAsset '2dust/v2rayNG' $alternate 'v2rayNG_2.4.4-fdroid_arm64-v8a.apk' $apk
    }
    $nativeMetaPath = Join-Path $libs 'native-arm64-cache.json'
    $nativeMeta = Read-Metadata $nativeMetaPath
    $apkHash = File-Hash $apk
    $nativeNames = @('libhevsockstun.so','libhev-socks5-tunnel.so')
    $nativeValid = $nativeMeta -and $nativeMeta.apkSha256 -eq $apkHash
    foreach ($name in $nativeNames) {
        $dest = Join-Path "$libs\arm64-v8a" $name
        if (!$nativeValid -or !(Test-Path $dest) -or (File-Hash $dest) -ne $nativeMeta.hashes.PSObject.Properties[$name].Value) {
            $nativeValid = $false
        }
    }
    if ($nativeValid) {
        Write-Host 'CACHE HIT native HEV libraries'
    } else {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [IO.Compression.ZipFile]::OpenRead($apk)
        $hashes = @{}
        try {
            foreach ($name in $nativeNames) {
                $entry = $zip.GetEntry("lib/arm64-v8a/$name")
                if (!$entry) { throw "Native dependency missing: $name" }
                $dest = Join-Path "$libs\arm64-v8a" $name
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, "$dest.partial", $true)
                Publish-IfChanged "$dest.partial" $dest
                $hashes[$name] = File-Hash $dest
            }
        } finally { $zip.Dispose() }
        Save-Metadata $nativeMetaPath @{ apkSha256 = $apkHash; hashes = $hashes }
    }

    Show-Stage 2 'Prepare network client assets'
    # Remove only the retired feature's generated data from previous local builds.
    $privacyAssets = Join-Path $root 'V2rayNG\app\src\main\assets\privacy'
    foreach ($name in @('native.samsung-onlydomains.txt','HAGEZI-LICENSE.txt','HAGEZI-SOURCE.txt','exodus-trackers.json','EXODUS-SOURCE.txt')) {
        $oldAsset = Join-Path $privacyAssets $name
        if (Test-Path -LiteralPath $oldAsset -PathType Leaf) { Remove-Item -LiteralPath $oldAsset -Force }
    }
    Write-Host ("Dependency preparation: {0:N1}s" -f $prepareTimer.Elapsed.TotalSeconds)

    Set-Location "$root\V2rayNG"
    $sdkProperty = 'sdk.dir=' + $sdk.Replace('\','/')
    if (!(Test-Path local.properties) -or (Get-Content local.properties -Raw).Trim() -ne $sdkProperty) {
        Set-Content -Path local.properties -Value $sdkProperty -Encoding ASCII
    }
    # Confirmed by the actual Windows task listing for this project.
    # No extra Gradle task-discovery invocation; tests remain mandatory.
    Show-Stage 3 'Gradle compilation and unit tests (live task progress below)'
    # Clear the host progress region so Gradle owns the live rich console.
    Write-Progress -Id 71 -Activity 'v2rayNG local build' -Completed
    $buildTimer = [Diagnostics.Stopwatch]::StartNew()
    # Rich Gradle rendering bypasses PowerShell 5.1 transcripts. Capture both native
    # streams on disk first, then render progress independently of the compiler.
    $gradleLog = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-Gradle.txt'
    $gradleErr = Join-Path $env:TEMP 'v2rayNG-Gradle-stderr.txt'
    $gradleArgs = '/d /c gradlew.bat :app:licenseFdroidReleaseReport :app:testFdroidDebugUnitTest :app:assembleFdroidRelease --build-cache --console=plain --stacktrace -PABI_FILTERS=arm64-v8a 2>&1'
    $proc = Start-Process -FilePath $env:ComSpec -ArgumentList $gradleArgs -WorkingDirectory (Get-Location).Path -NoNewWindow -PassThru -RedirectStandardOutput $gradleLog -RedirectStandardError $gradleErr
    # Retain the native handle so Windows PowerShell 5.1 can retrieve ExitCode.
    $null = $proc.Handle
    $frames = @('|','/','-','\')
    $frame = 0
    $lastTask = 'Gradle'
    $lastReported = ''
    try {
        while (!$proc.HasExited) {
            $tail = @(Get-Content -LiteralPath $gradleLog -Tail 20 -ErrorAction SilentlyContinue)
            $task = $tail | Where-Object { $_ -match '^> Task ' } | Select-Object -Last 1
            if ($task) { $lastTask = $task }
            $elapsed = $buildTimer.Elapsed.ToString('mm\:ss')
            $status = '{0}  {1}  {2}' -f $frames[$frame % $frames.Count], $elapsed, $lastTask
            Write-Progress -Id 72 -Activity 'Gradle: compile / test / package' -Status $status -PercentComplete -1
            if ($lastTask -ne $lastReported) {
                Write-Host $lastTask -ForegroundColor Cyan
                $lastReported = $lastTask
            }
            $frame++
            Start-Sleep -Milliseconds 350
            $proc.Refresh()
        }
        $proc.WaitForExit()
        $gradleExit = $proc.ExitCode
        if ($null -eq $gradleExit) { throw 'Gradle exit code unavailable; inspect the complete Gradle log' }
    } finally {
        Write-Progress -Id 72 -Activity 'Gradle: compile / test / package' -Completed
        if (Test-Path $gradleErr) {
            $extra = Get-Content -LiteralPath $gradleErr -Raw -ErrorAction SilentlyContinue
            if ($extra) { Add-Content -LiteralPath $gradleLog -Value $extra }
        }
        Write-Host "Gradle log: $gradleLog"
    }
    if ($gradleExit -ne 0) {
        Write-Host '===== GRADLE ERROR =====' -ForegroundColor Red
        $errorsFound = @(Select-String -LiteralPath $gradleLog -Pattern '^e: |^FAILURE:|^\* What went wrong:|^Execution failed for task' | Select-Object -First 20)
        if ($errorsFound.Count -gt 0) {
            $errorsFound | ForEach-Object { Write-Host $_.Line -ForegroundColor Red }
        } else {
            Get-Content -LiteralPath $gradleLog -Tail 40 | ForEach-Object { Write-Host $_ }
        }
        throw "Gradle failed (exit $gradleExit); see $gradleLog"
    }
    Write-Host ("Gradle build and tests: {0:N1}s" -f $buildTimer.Elapsed.TotalSeconds)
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

    Show-Stage 4 'Load or generate the persistent signing key'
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
    Show-Stage 5 'Sign the APK'
    $stagedApk = Join-Path $cache 'signed-output.partial.apk'
    & $signer sign --ks $keystore --ks-key-alias local --ks-pass env:V2NG_SIGN_PASS --key-pass env:V2NG_SIGN_PASS --v4-signing-enabled false --out $stagedApk $unsigned.FullName
    Check-Exit 'APK signing'
    function Get-Cert($path) {
        $result = & $signer verify --print-certs $path
        Check-Exit 'APK certificate verification'
        $cert = @($result | Select-String 'certificate SHA-256 digest:' | ForEach-Object { ($_.Line -split ': ',2)[1].Trim() })
        if ($cert.Count -ne 1) { throw 'Expected exactly one APK signer' }
        return $cert[0]
    }
    Show-Stage 6 'Verify signature and publish desktop APK'
    $newCert = Get-Cert $stagedApk
    # Preserve the previous successful APK until the new one has passed verification.
    $publishTemp = "$out.partial"
    Copy-Item -LiteralPath $stagedApk -Destination $publishTemp -Force
    if ((File-Hash $publishTemp) -ne (File-Hash $stagedApk)) { throw 'Desktop copy verification failed' }
    Move-Item -LiteralPath $publishTemp -Destination $out -Force
    Remove-Item -LiteralPath $stagedApk -Force
    Remove-Item -LiteralPath "$out.idsig" -Force -ErrorAction SilentlyContinue
    Show-Stage 7 'Complete'
    Write-Host "APK: $out"
    Write-Host "Local signing certificate: $newCert"
    Write-Host ('BUILD SUCCESS: APK signed and verified. Total: {0:N1}s' -f $overallTimer.Elapsed.TotalSeconds) -ForegroundColor Green
} catch {
    Write-Host ('BUILD FAILED: ' + $_.Exception.Message) -ForegroundColor Red
    throw
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Write-Progress -Id 71 -Activity 'v2rayNG local build' -Completed
    Stop-Transcript
    Write-Host "Log: $log"
}
