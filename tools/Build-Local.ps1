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
        $elapsed = $overallTimer.Elapsed.ToString('mm\:ss')
        if ($completed -eq 7) { return }
        Write-Host ("  [{0}/7] {1}  ({2})" -f ($completed + 1),$name,$elapsed) -ForegroundColor Cyan
    }
    Show-Stage 0 '检测 Android SDK 与 Java'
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

    Show-Stage 1 '检查 Xray 与 HEV 依赖'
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

    # Keep the original verified release separate from the locally patched AAR.
    # Default builds require the patched core. Only an explicit =0 selects stock.
    $stockAar = Join-Path $cache 'stock-libv2ray.aar'
    $oldAar = Join-Path $libs 'libv2ray.aar'
    if (!(Test-Path $stockAar) -and (Test-Path $oldAar) -and (Test-Path "$oldAar.release-cache.json")) {
        Copy-Item -LiteralPath $oldAar -Destination $stockAar
        Copy-Item -LiteralPath "$oldAar.release-cache.json" -Destination "$stockAar.release-cache.json"
    }
    Get-ReleaseAsset '2dust/AndroidLibXrayLite' $tag 'libv2ray.aar' $stockAar
    $selectedAar = $stockAar
    $preconnect = 'false'
    if ($env:V2NG_PRECONNECT_BUILD -ne '0') {
        $selectedAar = & (Join-Path $PSScriptRoot 'Build-PreconnectCore.ps1') -Root $root -Cache $cache -Sdk $sdk -StockAar $stockAar
        if ($selectedAar -isnot [string] -or !(Test-Path -LiteralPath $selectedAar -PathType Leaf)) {
            throw 'Patched AAR was not produced. No replacement APK will be published.'
        }
        $preconnect = 'true'
        Write-Host 'Fast connection: patched native core selected' -ForegroundColor Green
    }
    $aarTemp = "$oldAar.partial"
    Copy-Item -LiteralPath $selectedAar -Destination $aarTemp -Force
    Publish-IfChanged $aarTemp $oldAar
    # The legacy metadata belongs to the old location and must not attest to a patched AAR.
    Remove-Item -LiteralPath "$oldAar.release-cache.json" -Force -ErrorAction SilentlyContinue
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

    Show-Stage 2 '准备网络资源'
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
    Show-Stage 3 '编译、单元测试与打包'
    $buildTimer = [Diagnostics.Stopwatch]::StartNew()
    $gradleLog = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-Gradle.txt'
    # Use the job's native LASTEXITCODE, not Start-Process/Refresh/ExitCode.
    # The log is independent from the console and never contains spinner frames.
    Set-Content -LiteralPath $gradleLog -Value '' -Encoding UTF8
    $job = Start-Job -ArgumentList (Get-Location).Path,$gradleLog,$preconnect -ScriptBlock {
        param($project,$output,$preconnect)
        Set-Location -LiteralPath $project -ErrorAction Stop
        $ErrorActionPreference = 'Continue'
        $global:LASTEXITCODE = $null
        # Flush each actual output line; the monitor never has to wait for Out-File's buffer.
        $writer = New-Object IO.StreamWriter($output, $true, (New-Object Text.UTF8Encoding($false)))
        $writer.AutoFlush = $true
        try {
            & .\gradlew.bat :app:licenseFdroidReleaseReport :app:testFdroidDebugUnitTest :app:assembleFdroidRelease --build-cache --console=plain --stacktrace -PABI_FILTERS=arm64-v8a "-PLOCAL_SAFE_PRECONNECT=$preconnect" 2>&1 |
                ForEach-Object { $writer.WriteLine($_.ToString()) }
            $code = $LASTEXITCODE
        } finally { $writer.Dispose() }
        if ($null -eq $code) { throw 'Gradle did not return a native exit code' }
        [pscustomobject]@{ GradleExit = [int]$code }
    }
    $frames = @('|','/','-','\')
    $frame = 0
    $lastTask = 'Gradle initializing'
    $taskCount = 0
    $live = $false
    $liveLength = 0
    $originalColor = $null
    # Keep animation outside the PowerShell host/transcript. Use actual visible width,
    # ASCII task names and explicit cursor movement; never write the last console cell.
    try {
        if (-not [Console]::IsOutputRedirected -and [Console]::WindowWidth -ge 30) {
            $originalColor = [Console]::ForegroundColor
            [Console]::CursorLeft = 0
            $live = $true
        }
    } catch { }
    try {
        while ($job.State -in @('NotStarted','Running','Blocked')) {
            $lines = @(Get-Content -LiteralPath $gradleLog -ErrorAction SilentlyContinue)
            $tasks = @($lines | Where-Object { $_ -match '^> Task ' })
            if ($tasks.Count -gt 0) {
                $lastTask = $tasks[-1] -replace '^> Task :app:', ''
                $taskCount = @($tasks | ForEach-Object { ($_ -split ' ')[2] } | Sort-Object -Unique).Count
            }
            if ($live) {
                try {
                    $width = [Math]::Min([Console]::WindowWidth,[Console]::BufferWidth) - 2
                    if ($width -lt 20) { throw 'Console too narrow' }
                    $status = '  {0} {1}  |  Tasks: {2}  |  {3}' -f $frames[$frame % $frames.Count],$buildTimer.Elapsed.ToString('mm\:ss'),$taskCount,$lastTask
                    $status = $status -replace '[^\x20-\x7E]', '?'
                    $visible = $status.Substring(0,[Math]::Min($width,$status.Length))
                    $pad = [Math]::Min($width,[Math]::Max($liveLength,$visible.Length))
                    [Console]::CursorLeft = 0
                    [Console]::ForegroundColor = [ConsoleColor]::Cyan
                    [Console]::Write($visible.PadRight($pad))
                    $liveLength = $visible.Length
                } catch {
                    # No spinner fallback in redirected/unsupported hosts: retain clean logs.
                    try { [Console]::WriteLine() } catch { }
                    $live = $false
                }
            }
            $frame++
            Start-Sleep -Milliseconds 400
        }
        $result = @(Receive-Job -Job $job -ErrorAction Stop)
        if ($job.State -ne 'Completed' -or $result.Count -ne 1 -or $null -eq $result[0].GradleExit) {
            throw '无法取得构建结果，请查看完整 Gradle 日志'
        }
        $gradleExit = [int]$result[0].GradleExit
    } finally {
        if ($live) {
            try {
                [Console]::CursorLeft = 0
                [Console]::Write((' ' * [Math]::Min($liveLength,[Math]::Max(0,[Console]::WindowWidth - 2))))
                [Console]::CursorLeft = 0
            } catch { try { [Console]::WriteLine() } catch { } }
        }
        if ($null -ne $originalColor) {
            try { [Console]::ForegroundColor = $originalColor } catch { }
        }
        if ($job.State -in @('NotStarted','Running','Blocked')) { Stop-Job -Job $job -ErrorAction SilentlyContinue }
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        # Full output remains in the separate Gradle log.
    }
    if ($gradleExit -ne 0) {
        Write-Host "编译失败（退出码 $gradleExit）" -ForegroundColor Red
        $errorsFound = @(Select-String -LiteralPath $gradleLog -Pattern '^e: |^FAILURE:|^\* What went wrong:|^Execution failed for task' | Select-Object -First 20)
        if ($errorsFound.Count -gt 0) {
            $errorsFound | ForEach-Object { Write-Host $_.Line -ForegroundColor Red }
        } else {
            Get-Content -LiteralPath $gradleLog -Tail 40 | ForEach-Object { Write-Host $_ }
        }
        throw "Gradle failed (exit $gradleExit); see $gradleLog"
    }
    Write-Host ("  [OK] 编译与单元测试通过 | {0:N1}s" -f $buildTimer.Elapsed.TotalSeconds) -ForegroundColor Green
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

    Show-Stage 4 '读取本地签名密钥'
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
    Show-Stage 5 '签名 APK'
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
    Show-Stage 6 '验证签名并发布到桌面'
    $newCert = Get-Cert $stagedApk
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $apkZip = [IO.Compression.ZipFile]::OpenRead($stagedApk)
    try {
        foreach ($name in @('libgojni.so','libhevsockstun.so','libhev-socks5-tunnel.so')) {
            $entry = $apkZip.GetEntry("lib/arm64-v8a/$name")
            if (!$entry -or $entry.Length -le 0) { throw "APK native library missing: $name" }
        }
    } finally { $apkZip.Dispose() }
    Write-Host "Fast connection core packaged: $preconnect"
    # Preserve the previous successful APK until the new one has passed verification.
    $publishTemp = "$out.partial"
    Copy-Item -LiteralPath $stagedApk -Destination $publishTemp -Force
    if ((File-Hash $publishTemp) -ne (File-Hash $stagedApk)) { throw 'Desktop copy verification failed' }
    Move-Item -LiteralPath $publishTemp -Destination $out -Force
    Remove-Item -LiteralPath $stagedApk -Force
    Remove-Item -LiteralPath "$out.idsig" -Force -ErrorAction SilentlyContinue
    Show-Stage 7 '全部完成'
    Write-Host "APK: $out"
    Write-Host "Local signing certificate: $newCert"
    Write-Host ('BUILD SUCCESS: APK signed and verified. Total: {0:N1}s' -f $overallTimer.Elapsed.TotalSeconds) -ForegroundColor Green
} catch {
    Write-Host ('构建失败：' + $_.Exception.Message) -ForegroundColor Red
    throw
} finally {
    Remove-Item Env:V2NG_SIGN_PASS -ErrorAction SilentlyContinue
    Stop-Transcript
    Write-Host "构建日志：$log"
    if ($gradleLog) { Write-Host "Gradle 日志：$gradleLog" }
}
