@echo off
setlocal
rem Windows PowerShell must discover its own built-in modules, even when called from pwsh.
set "PSModulePath="
set "ENTRY=%~dp0jev-server\quickstart.ps1"
if not exist "%ENTRY%" set "ENTRY=%~dp0..\jev-server\quickstart.ps1"
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%ENTRY%" %*
if errorlevel 1 (
    echo.
    pause
    exit /b 1
)
exit /b 0
