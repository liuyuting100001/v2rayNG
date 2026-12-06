# Read-only LocalSend path diagnostic; no proxy, firewall, DNS or Wi-Fi settings changed.
$ErrorActionPreference = 'Stop'
$adb = @(
    (Get-Command adb.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
    "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    "$env:USERPROFILE\platform-tools\adb.exe"
    "$env:USERPROFILE\Downloads\platform-tools\adb.exe"
    "C:\platform-tools\adb.exe"
    (Get-Process adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Path -ErrorAction SilentlyContinue)
) | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
if (!$adb) { throw 'ADB not found' }
$serials = @(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] } })
$devices = @($serials | ForEach-Object {
    $model = ((& $adb -s $_ shell getprop ro.product.model) -join '').Trim()
    if ($model -in @('SM-S9280','SM-X930')) { [pscustomobject]@{Serial=$_;Model=$model} }
})
if (!$devices.Count) { throw 'No authorized S24 Ultra or Tab S11 Ultra detected' }
$desktop = [Environment]::GetFolderPath('Desktop')
$log = Join-Path $desktop 'LocalSend-Diagnostic.txt'
"LocalSend audit $(Get-Date)" | Set-Content -LiteralPath $log -Encoding UTF8
function Log($value) {
    ($value | Out-String -Width 240).TrimEnd() | Add-Content -LiteralPath $log -Encoding UTF8
}
Log '===== WINDOWS ADAPTERS ====='
Log (Get-NetAdapter | Select-Object Name,Status,LinkSpeed,InterfaceDescription)
Log (Get-NetIPAddress -AddressFamily IPv4 | Select-Object InterfaceAlias,IPAddress,PrefixLength)
Log '===== LAST BUILD CORE STATUS ====='
$build = Join-Path $desktop 'v2rayNG-LocalBuild.txt'
if (Test-Path -LiteralPath $build) {
    Log (Select-String -LiteralPath $build -Pattern 'Fast connection|Patched AAR|NDK|requires Go|构建失败|BUILD SUCCESS' | Select-Object -Last 20 -ExpandProperty Line)
}
$jobs = @()
try {
    foreach ($device in $devices) {
        $jobs += Start-Job -ArgumentList $adb,$device.Serial,$device.Model -ScriptBlock {
            param($adb,$serial,$model)
            "===== ANDROID $model ====="
            & $adb -s $serial shell "ip -4 addr show; ip -4 rule show; ip -4 route show table 2024"
            & $adb -s $serial shell "cmd wifi status" | ForEach-Object {
                if ($_ -match '(?i)RSSI|Link speed|Frequency|standard') {
                    $line = $_
                    [regex]::Matches($line,'(?i)(RSSI|(?:Tx |Rx )?Link speed|Frequency|Wi-Fi standard):\s*[-\w.]+(?:Mbps|MHz)?') | ForEach-Object { $_.Value }
                }
            }
            "===== ROOT / LOCALSEND PACKET HEADERS ====="
            & $adb -s $serial shell "su -c 'id; iptables -w 1 -t mangle -vnL CORE_FILTER; iptables -w 1 -t mangle -vnL V2NG_EGRESS_OUT; timeout -s INT -k 2 25 tcpdump -i any -nn -q -l -s 96 -c 800 port 53317; ss -tin | grep -A1 53317'" 2>&1
            "===== ANDROID END ====="
        }
    }
    Write-Host '开始 LocalSend 传输（保持现在的代理状态）。正在采集局域网连接。' -ForegroundColor Cyan
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.Elapsed.TotalSeconds -lt 27) {
        $connections = @(Get-NetTCPConnection -ErrorAction SilentlyContinue | Where-Object {
            $_.LocalPort -eq 53317 -or $_.RemotePort -eq 53317
        } | Select-Object LocalAddress,LocalPort,RemoteAddress,RemotePort,State,OwningProcess)
        if ($connections.Count) {
            Log ("===== WINDOWS TCP " + $timer.Elapsed.ToString('mm\:ss') + " =====")
            Log $connections
        }
        Start-Sleep -Seconds 2
    }
    foreach ($job in $jobs) {
        Wait-Job -Job $job -Timeout 10 | Out-Null
        Log (Receive-Job -Job $job -ErrorAction SilentlyContinue)
        Log ("Job state: " + $job.State)
    }
} finally {
    foreach ($job in $jobs) {
        if ($job.State -in @('Running','NotStarted','Blocked')) { Stop-Job -Job $job -ErrorAction SilentlyContinue }
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
    }
}
Write-Host "日志：$log" -ForegroundColor Green
