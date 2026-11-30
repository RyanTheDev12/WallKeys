@echo off
rem Rebuilds WallKeys.exe. Needs Go 1.22+ (https://go.dev/dl/). No other dependencies.
rem The icon/version/manifest resource (rsrc_windows_amd64.syso) is already generated;
rem regenerate it with: python tools\mkrsrc.py assets\icon.ico 2.0.0.0 rsrc_windows_amd64.syso
cd /d "%~dp0"
set GOOS=windows
set GOARCH=amd64
set CGO_ENABLED=0
go build -trimpath -ldflags "-H windowsgui -s -w -X main.buildVersion=2.0.0" -o ..\WallKeys.exe . || exit /b 1
echo Built ..\WallKeys.exe
