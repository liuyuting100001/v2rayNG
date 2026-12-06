# Independent HTTPS requests via the Android Xray SOCKS listener.
# No network settings changed. Never falls back to direct Internet access.
param([ValidateRange(1,65535)][int]$SocksPort=10808,[ValidateRange(1,100)][int]$Rounds=10)
$ErrorActionPreference='Stop'
$adb=@(
    (Get-Command adb.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
    "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    "$env:USERPROFILE\platform-tools\adb.exe"
    "$env:USERPROFILE\Downloads\platform-tools\adb.exe"
    "C:\platform-tools\adb.exe"
    (Get-Process adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Path -ErrorAction SilentlyContinue)
) | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
if (!$adb) { throw 'ADB not found' }
$curl=(Get-Command curl.exe -ErrorAction Stop).Source
$serials=@(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] } })
if (!$serials.Count) { throw 'No authorized Android device' }
$log=Join-Path ([Environment]::GetFolderPath('Desktop')) 'VRNG-ColdConnection.txt'
"VRNG connection audit $(Get-Date -Format o)" | Set-Content -LiteralPath $log -Encoding UTF8
function Log([string]$line) { Write-Host $line; Add-Content -LiteralPath $log -Value $line -Encoding UTF8 }
Log 'Each request uses a new curl process and new SOCKS connection; Xray DNS and other internal state are not forcibly cleared.'
Log 'connect measures the local SOCKS endpoint TCP connection; appconnect includes proxy negotiation and target TLS, not a standalone VPS handshake.'
$urls=@('https://www.google.com/generate_204','https://www.cloudflare.com/cdn-cgi/trace','https://www.gstatic.com/generate_204')
foreach($serial in $serials) {
    $model=((& $adb -s $serial shell getprop ro.product.model) -join '').Trim()
    Log "===== $model ====="
    $port=((& $adb -s $serial forward tcp:0 "tcp:$SocksPort") -join '').Trim()
    if ($LASTEXITCODE -ne 0 -or $port -notmatch '^\d+$') { Log 'ADB forward failed'; continue }
    try {
        $proxy="socks5h://127.0.0.1:$port"
        $samples=@()
        for($i=0;$i -lt $Rounds;$i++) {
            foreach($url in $urls) {
                $format='http=%{http_code} connect=%{time_connect} tls=%{time_appconnect} first=%{time_starttransfer} total=%{time_total}'
                $oldPreference=$ErrorActionPreference
                try {
                    $ErrorActionPreference='Continue'
                    $result=(& $curl --disable --noproxy 'invalid.invalid' --proxy $proxy --http1.1 --header 'Connection: close' --header 'Cache-Control: no-cache' --connect-timeout 8 --max-time 20 --silent --show-error --output NUL --write-out $format $url 2>&1 | Out-String).Trim()
                    $rc=$LASTEXITCODE
                } finally {$ErrorActionPreference=$oldPreference}
                Log "round=$($i+1) url=$url rc=$rc $result"
                if($rc -eq 0 -and $result -match 'http=(200|204)\b.*first=([0-9.]+)') {
                    $samples += [double]::Parse($Matches[2],[Globalization.CultureInfo]::InvariantCulture)*1000
                }
            }
        }
        if ($samples.Count) {
            $sorted=@($samples | Sort-Object)
            foreach($p in @(50,95,99)) {
                $index=[Math]::Max(0,[Math]::Ceiling($sorted.Count*$p/100)-1)
                Log ('TTFB p{0}={1:N1}ms' -f $p,$sorted[$index])
            }
        }
        Log "Successful responses: $($samples.Count)/$($Rounds*$urls.Count)"
    } finally {
        & $adb -s $serial forward --remove "tcp:$port" | Out-Null
    }
}
Log "Report: $log"
