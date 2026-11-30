@echo off
rem Builds WallKeys.apk (downloads build tools into .buildtools on first run).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-apk.ps1" %*
