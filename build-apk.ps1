<#
  Builds the WallKeys Android app (WallKeys.apk) without installing Android Studio.

  First run downloads ~1 GB of build tools into .\.buildtools (Java 17, Android SDK, Gradle).
  Nothing is installed system-wide; delete .buildtools to remove everything.
  Later runs reuse the tools and take well under a minute.

  Usage:  double-click build-apk.bat   (or: powershell -ExecutionPolicy Bypass -File build-apk.ps1)
          add -Install to push the APK to a connected tablet over adb without asking.
#>
param([switch]$Install, [switch]$NoPause)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # makes Invoke-WebRequest ~10x faster
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root   = $PSScriptRoot
$Tools  = Join-Path $Root '.buildtools'
$Dl     = Join-Path $Tools 'downloads'
$JdkDir = Join-Path $Tools 'jdk'
$Sdk    = Join-Path $Tools 'android-sdk'
$Gradle = Join-Path $Tools 'gradle'
$GradleVersion = '8.14.3'

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Done($msg) { Write-Host "    $msg" -ForegroundColor DarkGray }

function Get-File($urls, $name) {
    $out = Join-Path $Dl $name
    if (Test-Path $out) { Done "already downloaded: $name"; return $out }
    New-Item -ItemType Directory -Force $Dl | Out-Null
    foreach ($u in @($urls)) {
        Done "downloading $u"
        try {
            if (Get-Command curl.exe -ErrorAction SilentlyContinue) {
                & curl.exe -L --fail --retry 3 --progress-bar -o "$out.part" $u
                if ($LASTEXITCODE -ne 0) { throw "curl exit $LASTEXITCODE" }
            } else {
                Invoke-WebRequest -Uri $u -OutFile "$out.part" -UseBasicParsing
            }
            Move-Item -Force "$out.part" $out
            return $out
        } catch {
            Write-Host "    failed ($_), trying next source..." -ForegroundColor Yellow
            Remove-Item -Force "$out.part" -ErrorAction SilentlyContinue
        }
    }
    throw "Couldn't download $name. Check the internet connection / proxy and run again."
}

# PowerShell 5.1 turns a native program's stderr into terminating errors under 'Stop'; relax it here.
function Invoke-Native([scriptblock]$cmd) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $cmd | ForEach-Object { "$_" } } finally { $ErrorActionPreference = $prev }
}

function Expand-Zip($zip, $dest) {
    New-Item -ItemType Directory -Force $dest | Out-Null
    # tar.exe (built into Windows 10/11) is much faster than Expand-Archive
    & tar.exe -xf $zip -C $dest
    if ($LASTEXITCODE -ne 0) { Expand-Archive -Force $zip $dest }
}

try {
    Write-Host "WallKeys APK builder" -ForegroundColor Green
    Write-Host "Project: $Root"

    # ------------------------------------------------------------ Java 17
    Step "Java 17"
    if (-not (Test-Path (Join-Path $JdkDir 'bin\java.exe'))) {
        $zip = Get-File @(
            'https://aka.ms/download-jdk/microsoft-jdk-17-windows-x64.zip',
            'https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse'
        ) 'jdk17.zip'
        $tmp = Join-Path $Tools 'jdk-extract'
        Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
        Expand-Zip $zip $tmp
        $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
        Remove-Item -Recurse -Force $JdkDir -ErrorAction SilentlyContinue
        Move-Item $inner.FullName $JdkDir
        Remove-Item -Recurse -Force $tmp
    }
    $env:JAVA_HOME = $JdkDir
    $env:Path = "$JdkDir\bin;$env:Path"
    Done (Invoke-Native { & "$JdkDir\bin\java.exe" -version 2>&1 } | Select-Object -First 1)

    # ------------------------------------------------------------ Android SDK
    Step "Android SDK"
    $sdkmanager = Join-Path $Sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
    if (-not (Test-Path $sdkmanager)) {
        $zip = Get-File @(
            'https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip',
            'https://dl.google.com/android/repository/commandlinetools-win-14742923_latest.zip'
        ) 'cmdline-tools.zip'
        $tmp = Join-Path $Tools 'clt-extract'
        Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
        Expand-Zip $zip $tmp
        New-Item -ItemType Directory -Force (Join-Path $Sdk 'cmdline-tools') | Out-Null
        Move-Item (Join-Path $tmp 'cmdline-tools') (Join-Path $Sdk 'cmdline-tools\latest')
        Remove-Item -Recurse -Force $tmp
    }
    $env:ANDROID_HOME = $Sdk
    $env:ANDROID_SDK_ROOT = $Sdk

    $need = @('platforms;android-35', 'build-tools;35.0.0', 'build-tools;34.0.0', 'platform-tools')
    $missing = $need | Where-Object { -not (Test-Path (Join-Path $Sdk ($_ -replace ';', '\'))) }
    if ($missing) {
        Done "accepting Android SDK licenses"
        (1..40 | ForEach-Object { 'y' }) | & $sdkmanager "--sdk_root=$Sdk" --licenses | Out-Null
        Done "installing: $($missing -join ', ')"
        (1..40 | ForEach-Object { 'y' }) | & $sdkmanager "--sdk_root=$Sdk" @missing | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed (exit $LASTEXITCODE)" }
    } else { Done "SDK packages already installed" }

    # ------------------------------------------------------------ Gradle
    Step "Gradle $GradleVersion"
    $gradleBat = Join-Path $Gradle 'bin\gradle.bat'
    if (-not (Test-Path $gradleBat)) {
        $zip = Get-File "https://services.gradle.org/distributions/gradle-$GradleVersion-bin.zip" "gradle-$GradleVersion.zip"
        $tmp = Join-Path $Tools 'gradle-extract'
        Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
        Expand-Zip $zip $tmp
        Move-Item (Join-Path $tmp "gradle-$GradleVersion") $Gradle
        Remove-Item -Recurse -Force $tmp
    }
    $env:GRADLE_USER_HOME = Join-Path $Tools 'gradle-home'

    # ------------------------------------------------------------ Build
    $proj = Join-Path $Root 'android'
    Set-Content -Encoding ASCII (Join-Path $proj 'local.properties') ("sdk.dir=" + ($Sdk -replace '\\', '\\' -replace ':', '\:'))

    Step "Building the APK (first build downloads Android build plugins, a few minutes)"
    & $gradleBat -p $proj --no-daemon --console=plain assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed (exit $LASTEXITCODE) - see the errors above." }

    if (-not (Test-Path (Join-Path $proj 'gradlew.bat'))) {
        Done "adding a Gradle wrapper so Android Studio / gradlew work too"
        & $gradleBat -p $proj --no-daemon -q wrapper --gradle-version $GradleVersion | Out-Null
    }

    $apk = Join-Path $proj 'app\build\outputs\apk\debug\app-debug.apk'
    $final = Join-Path $Root 'WallKeys.apk'
    Copy-Item -Force $apk $final
    Write-Host "`nBuilt: $final  ($([math]::Round((Get-Item $final).Length / 1KB)) KB)" -ForegroundColor Green

    # ------------------------------------------------------------ Optional install
    $adb = Join-Path $Sdk 'platform-tools\adb.exe'
    $devices = Invoke-Native { & $adb devices 2>$null } | Select-String "`tdevice$" | ForEach-Object { ($_ -split "`t")[0] }
    if ($devices) {
        foreach ($d in @($devices)) {
            $go = $Install
            if (-not $go) { $go = (Read-Host "Install on connected device $d ? [Y/n]") -notmatch '^[nN]' }
            if ($go) {
                & $adb -s $d install -r $final
                & $adb -s $d shell am start -n com.wallkeys/.MainActivity | Out-Null
                # Remove the app's previous incarnation (Portal Deck, package com.portaldeck) if present
                $old = Invoke-Native { & $adb -s $d shell pm list packages com.portaldeck }
                if ($old -match 'package:com.portaldeck$') {
                    if ($Install -or ((Read-Host "Remove the old 'Portal Deck' app from $d ? [Y/n]") -notmatch '^[nN]')) {
                        & $adb -s $d uninstall com.portaldeck | Out-Null
                    }
                }
            }
        }
    } else {
        Write-Host "No adb device connected. To install later:" -ForegroundColor DarkGray
        Write-Host "  `"$adb`" install -r `"$final`"" -ForegroundColor DarkGray
    }
    $code = 0
} catch {
    Write-Host "`nBUILD FAILED: $_" -ForegroundColor Red
    $code = 1
}
if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
exit $code
