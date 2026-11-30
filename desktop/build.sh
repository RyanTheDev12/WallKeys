#!/bin/sh
# Cross-compiles WallKeys.exe from Linux/macOS (Go 1.22+).
set -e
cd "$(dirname "$0")"
python3 tools/mkrsrc.py assets/icon.ico 2.0.0.0 rsrc_windows_amd64.syso
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags "-H windowsgui -s -w -X main.buildVersion=2.0.0" -o ../WallKeys.exe .
echo "Built ../WallKeys.exe"
