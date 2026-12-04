@echo off
setlocal
set "GIT_TERMINAL_PROMPT=0"
set "GCM_INTERACTIVE=Never"
set "V2NG_REPO=%USERPROFILE%\source\v2rayNG-Privacy"
set "V2NG_BRANCH=feature/root-privacy-m3e"
powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $p=$env:V2NG_REPO; $b=$env:V2NG_BRANCH; if (!(Test-Path (Join-Path $p '.git'))) { git clone --branch $b https://github.com/liuyuting100001/v2rayNG.git $p; if ($LASTEXITCODE -ne 0) { throw 'Clone failed' } } else { if ((git -C $p branch --show-current) -ne $b) { throw 'Unexpected branch' }; git -C $p pull --ff-only origin $b; if ($LASTEXITCODE -ne 0) { throw 'Update failed' } }; & (Join-Path $p 'tools\Build-Local.ps1'); if (!$?) { exit 1 }"
set "BUILD_EXIT=%ERRORLEVEL%"
echo.
echo Build exit code: %BUILD_EXIT%
echo See v2rayNG-LocalBuild.txt on Desktop.
exit /b %BUILD_EXIT%
