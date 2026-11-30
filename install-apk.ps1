<#
  Installs WallKeys.apk onto every connected tablet (Meta Portal or any Android device) and launches it.

  Usage:  double-click install-apk.bat
          install-apk.bat -Ip 192.168.1.40     connect to a tablet over Wi-Fi first
          install-apk.bat -Kiosk               also make WallKeys the tablet's home screen
          install-apk.bat -Apk path\to\file.apk

  adb comes from .buildtools (created by build-apk.bat), from PATH, or is downloaded
  automatically (Google platform-tools, ~10 MB) into .buildtools\platform-tools.
#>
param([string]$Ip = '', [switch]$Kiosk, [string]$Apk = '', [switch]$NoPause)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root    = $PSScriptRoot
$Tools   = Join-Path $Root '.buildtools'
$IpFile  = Join-Path $Tools 'last-tablet-ip.txt'
$Package = 'com.wallkeys'
$OldPackage = 'com.portaldeck'

function Step($m) { Write-Host "`n==> $m" -ForegroundColor Cyan }
function Info($m) { Write-Host "    $m" -ForegroundColor DarkGray }
function Warn($m) { Write-Host "    $m" -ForegroundColor Yellow }

# Native tools write progress to stderr; don't let PowerShell 5.1 treat that as a fatal error.
function Invoke-Native([scriptblock]$cmd) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $cmd 2>&1 | ForEach-Object { "$_" } } finally { $ErrorActionPreference = $prev }
}

function Find-Adb {
    $candidates = @(
        (Join-Path $Tools 'android-sdk\platform-tools\adb.exe'),
        (Join-Path $Tools 'platform-tools\adb.exe')
    )
    if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe') }
    $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
    foreach ($c in $candidates) { if (Test-Path $c) { return $c } }
    $onPath = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }

    Info "adb not found - downloading Android platform-tools (~10 MB) from Google"
    New-Item -ItemType Directory -Force $Tools | Out-Null
    $zip = Join-Path $Tools 'platform-tools.zip'
    $url = 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip'
    if (Get-Command curl.exe -ErrorAction SilentlyContinue) {
        & curl.exe -L --fail --retry 3 --progress-bar -o $zip $url
        if ($LASTEXITCODE -ne 0) { throw "Download failed (curl exit $LASTEXITCODE)" }
    } else {
        Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    }
    & tar.exe -xf $zip -C $Tools
    if ($LASTEXITCODE -ne 0) { Expand-Archive -Force $zip $Tools }
    Remove-Item -Force $zip
    $adb = Join-Path $Tools 'platform-tools\adb.exe'
    if (-not (Test-Path $adb)) { throw "platform-tools download didn't contain adb.exe" }
    return $adb
}

# Returns @{ ready = @(serials); unauthorized = @(serials); offline = @(serials) }
function Get-Devices($adb) {
    $r = @{ ready = @(); unauthorized = @(); offline = @() }
    foreach ($line in (Invoke-Native { & $adb devices })) {
        if ($line -match '^(\S+)\s+(device|unauthorized|offline)\s*$') {
            switch ($Matches[2]) {
                'device'       { $r.ready += $Matches[1] }
                'unauthorized' { $r.unauthorized += $Matches[1] }
                'offline'      { $r.offline += $Matches[1] }
            }
        }
    }
    return $r
}

function Connect-Wifi($adb, $addr) {
    if ($addr -notmatch ':\d+$') { $addr = "$addr`:5555" }
    Info "connecting to $addr ..."
    $out = (Invoke-Native { & $adb connect $addr }) -join ' '
    Info $out
    if ($out -match 'connected to') {
        New-Item -ItemType Directory -Force $Tools | Out-Null
        Set-Content -Encoding ASCII $IpFile ($addr -replace ':5555$', '')
        return $true
    }
    Warn "Couldn't connect. On the tablet, ADB over network must be enabled (connect it by USB once and run: adb tcpip 5555)."
    return $false
}

function Describe($adb, $serial) {
    $model = ((Invoke-Native { & $adb -s $serial shell getprop ro.product.model }) -join '').Trim()
    if ($model) { "$model ($serial)" } else { $serial }
}

$code = 0
try {
    Write-Host "WallKeys tablet installer" -ForegroundColor Green

    # ------------------------------------------------------------ APK
    Step "Finding the APK"
    if (-not $Apk) { $Apk = Join-Path $Root 'WallKeys.apk' }
    if (-not (Test-Path $Apk)) {
        Warn "WallKeys.apk not found in $Root"
        $build = Join-Path $Root 'build-apk.ps1'
        if ((Test-Path $build) -and ((Read-Host "    Build it now with build-apk? [Y/n]") -notmatch '^[nN]')) {
            & powershell -NoProfile -ExecutionPolicy Bypass -File $build -NoPause
            if (-not (Test-Path $Apk)) { throw "The build didn't produce WallKeys.apk" }
        } else {
            throw "No APK to install. Run build-apk.bat first (or pass -Apk path\to\WallKeys.apk)."
        }
    }
    Info "$Apk  ($([math]::Round((Get-Item $Apk).Length / 1KB)) KB)"

    # ------------------------------------------------------------ adb
    Step "Finding adb"
    $adb = Find-Adb
    Info $adb
    Invoke-Native { & $adb start-server } | Out-Null

    # ------------------------------------------------------------ devices
    Step "Looking for tablets"
    if ($Ip) { Connect-Wifi $adb $Ip | Out-Null }
    $devs = Get-Devices $adb

    if (-not $devs.ready -and -not $Ip -and (Test-Path $IpFile)) {
        $last = (Get-Content $IpFile -ErrorAction SilentlyContinue | Select-Object -First 1)
        if ($last) {
            Info "no USB device - trying the last tablet used ($last)"
            if (Connect-Wifi $adb $last) { Start-Sleep -Milliseconds 800; $devs = Get-Devices $adb }
        }
    }

    while (-not $devs.ready) {
        if ($devs.unauthorized) {
            Warn "Tablet found but not authorized: $($devs.unauthorized -join ', ')"
            Warn "Look at the tablet screen and tap 'Allow' on the USB debugging prompt (tick 'Always allow')."
            Read-Host "    Press Enter once you've allowed it" | Out-Null
        } else {
            Write-Host ""
            Write-Host "    No tablet connected." -ForegroundColor Yellow
            Write-Host "      - USB: plug the tablet in (USB debugging on), then press Enter"
            Write-Host "      - Wi-Fi: type the tablet's IP address (e.g. 192.168.1.40) and press Enter"
            Write-Host "      - Q to quit"
            $answer = (Read-Host "    USB / IP / Q").Trim()
            if ($answer -match '^[qQ]$') { throw "Cancelled." }
            if ($answer) { Connect-Wifi $adb $answer | Out-Null; Start-Sleep -Milliseconds 800 }
        }
        $devs = Get-Devices $adb
    }

    # ------------------------------------------------------------ install
    foreach ($d in $devs.ready) {
        $name = Describe $adb $d
        Step "Installing on $name"

        $out = (Invoke-Native { & $adb -s $d install -r $Apk }) -join "`n"
        if ($out -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_VERSION_DOWNGRADE|signatures do not match') {
            Warn "The installed WallKeys was signed by a different build, so it can't be updated in place."
            Warn "Reinstalling removes it first (you'll just pair the tablet again)."
            if ((Read-Host "    Uninstall and reinstall? [Y/n]") -notmatch '^[nN]') {
                Invoke-Native { & $adb -s $d uninstall $Package } | Out-Null
                $out = (Invoke-Native { & $adb -s $d install $Apk }) -join "`n"
            }
        }
        if ($out -notmatch 'Success') {
            Write-Host $out -ForegroundColor Red
            Warn "Install failed on $name"
            $code = 1
            continue
        }
        Info "installed"

        # Old app from before the rename
        $old = (Invoke-Native { & $adb -s $d shell pm list packages $OldPackage }) -join ' '
        if ($old -match "package:$([regex]::Escape($OldPackage))(\s|$)") {
            Invoke-Native { & $adb -s $d uninstall $OldPackage } | Out-Null
            Info "removed the old 'Portal Deck' app"
        }

        # Lets "Sleep with PC" switch the tablet's display off (optional; harmless if refused)
        Invoke-Native { & $adb -s $d shell appops set $Package WRITE_SETTINGS allow } | Out-Null

        if ($Kiosk) {
            Invoke-Native { & $adb -s $d shell pm enable "$Package/.HomeAlias" } | Out-Null
            $r = (Invoke-Native { & $adb -s $d shell cmd package set-home-activity "$Package/.MainActivity" }) -join ' '
            if ($r -match 'Success') { Info "WallKeys is now the home screen" }
            else { Info "kiosk alias enabled - press Home on the tablet and choose WallKeys / Always" }
        }

        Invoke-Native { & $adb -s $d shell am start -n "$Package/.MainActivity" } | Out-Null
        Write-Host "    WallKeys is open on $name - tap your PC in the list to pair." -ForegroundColor Green
    }
} catch {
    Write-Host "`nFAILED: $_" -ForegroundColor Red
    $code = 1
}
if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
exit $code
