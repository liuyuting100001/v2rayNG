# Explicit recovery only. Never run as part of an ordinary build.
param([switch]$ConfirmRelease)
$ErrorActionPreference = 'Stop'
if (!$ConfirmRelease) { throw 'This removes v2rayNG privacy enforcement. Stop the proxy and explicitly supply -ConfirmRelease.' }
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path $adb)) { throw 'ADB not found' }
$serial = 'R5CX21RL8BE'
$log = Join-Path ([Environment]::GetFolderPath('Desktop')) 'v2rayNG-PrivacyRecovery.txt'
Start-Transcript -Path $log -Force
try {
    $state = & $adb -s $serial get-state
    if ($LASTEXITCODE -ne 0 -or $state -ne 'device') { throw 'Target phone not connected' }
    $identity = & $adb -s $serial shell "su -c 'id -u'"
    if ($LASTEXITCODE -ne 0 -or ($identity -join '').Trim() -ne '0') { throw 'Root unavailable' }
    # Do not stop services, clear app data, change SELinux, or touch carrier rules.
    $active = & $adb -s $serial shell "su -c 'ip link show utun7788 2>/dev/null'"
    if ($LASTEXITCODE -eq 0 -and $active) { throw 'Root tunnel is active; stop the proxy before recovery' }
    foreach ($cmd in @('iptables','ip6tables')) {
        foreach ($chain in @('V2NG_PRIVACY_OUT','V2NG_EGRESS_OUT')) {
            $remote = "while $cmd -t filter -C OUTPUT -j $chain 2>/dev/null; do $cmd -t filter -D OUTPUT -j $chain || exit 1; done; if $cmd -t filter -S $chain >/dev/null 2>&1; then $cmd -t filter -F $chain && $cmd -t filter -X $chain || exit 1; fi; $cmd -t filter -S OUTPUT >/dev/null || exit 1; if $cmd -t filter -C OUTPUT -j $chain 2>/dev/null; then exit 1; fi"
            & $adb -s $serial shell "su -c '$remote'"
            if ($LASTEXITCODE -ne 0) { throw "Recovery failed for $cmd $chain" }
        }
    }
    Write-Host 'Owned privacy rules removed. Direct internet may now be available.'
} finally {
    Stop-Transcript
}
