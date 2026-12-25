# Installs Ightanam + the on-TV music filter on an Android TV. Run through install.bat.
#   -StartOnly : the app is already there; only start the filter again (needed after the TV restarts).
param([switch]$StartOnly, [string]$TV)
Set-Location $PSScriptRoot
$adb = '.\adb\adb.exe'
$local = '/data/local/tmp/naqi-local'
$app = 'com.aboumarai.ightanam'
$files = "/sdcard/Android/data/$app/files"

function Stop-Install($why) { Write-Host "`nSTOPPED: $why" -ForegroundColor Red; exit 1 }
function Invoke-TV { & $adb -s $script:TV @args 2>&1 | Out-String }

if (-not (Test-Path $adb)) {                                   # Google's own tool, fetched once from Google
    Write-Host 'Downloading Android platform-tools (adb) from Google ...'
    [Net.ServicePointManager]::SecurityProtocol = 'Tls12'
    $ProgressPreference = 'SilentlyContinue'
    Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile pt.zip -UseBasicParsing
    Expand-Archive pt.zip -DestinationPath pt -Force
    New-Item -ItemType Directory -Force adb | Out-Null
    Copy-Item pt\platform-tools\adb.exe, pt\platform-tools\AdbWinApi.dll, pt\platform-tools\AdbWinUsbApi.dll adb
    Remove-Item pt, pt.zip -Recurse -Force
    if (-not (Test-Path $adb)) { Stop-Install 'could not download adb. Check the internet connection.' }
}

$saved = '.\tv-address.txt'
if (-not $TV -and (Test-Path $saved)) { $TV = (Get-Content $saved -TotalCount 1).Trim() }
if (-not $TV) { $TV = (Read-Host 'TV IP address (Settings > Network)').Trim() }
if ($TV -notmatch ':') { $TV = "${TV}:5555" }

Write-Host "Connecting to $TV ..."
& $adb connect $TV | Out-Null
Start-Sleep 2
if ((Invoke-TV get-state) -notmatch '^device') {
    Write-Host 'On the TV: choose "Always allow" and press OK.' -ForegroundColor Yellow
    Read-Host 'Then press Enter here'
    & $adb connect $TV | Out-Null
    Start-Sleep 2
}
if ((Invoke-TV get-state) -notmatch '^device') {
    Write-Host "`nNewer TVs need pairing: Developer options > Wireless debugging > Pair device with pairing code."
    $pair = (Read-Host 'Pairing address shown on the TV (IP:port), or Enter to stop').Trim()
    if (-not $pair) { Stop-Install 'no connection. Check USB debugging is on and the computer is on the same Wi-Fi.' }
    & $adb pair $pair
    $TV = (Read-Host 'Now the address on the Wireless debugging screen (IP:port)').Trim()
    & $adb connect $TV | Out-Null
    Start-Sleep 2
    if ((Invoke-TV get-state) -notmatch '^device') { Stop-Install 'still not connected.' }
}

$abi32 = (Invoke-TV shell getprop ro.product.cpu.abilist32).Trim()
$abi = (Invoke-TV shell getprop ro.product.cpu.abilist).Trim()
if ("$abi32,$abi" -notmatch 'armeabi') { Stop-Install "this TV's processor ($abi) is not supported by the filter." }
$release = (Invoke-TV shell getprop ro.build.version.release).Trim()
if ([int]($release -split '\.')[0] -lt 11) { Write-Host "Android $release : the filter was only tried on Android 11." -ForegroundColor Yellow }

if (-not $StartOnly) {
    Write-Host 'Installing the app ...'
    $out = Invoke-TV install -r ightanam-tv.apk
    if ($out -notmatch 'Success') { Stop-Install "app install failed: $out" }
    Invoke-TV shell appops set $app SYSTEM_ALERT_WINDOW allow | Out-Null      # the adhan card
    Invoke-TV shell am start -n "$app/.MainActivity" | Out-Null                 # first run: city and muezzin
    if ((Read-Host 'Use the prayer clock as the TV screensaver? (y/n)') -eq 'y') {
        Invoke-TV shell settings put secure screensaver_components "$app/.IghtanamDream" | Out-Null
        Invoke-TV shell settings put secure screensaver_enabled 1 | Out-Null
    }
}

Write-Host 'Copying the filter to the TV ...'
Invoke-TV shell "mkdir -p $local" | Out-Null
foreach ($f in 'helper.jar', 'naqi-tv.onnx', 'libonnxruntime.so', 'libonnxruntime4j_jni.so') {
    $out = Invoke-TV push "filter/$f" "$local/$f"
    if ($out -notmatch 'pushed') { Stop-Install "copy failed: $out" }
}

# 32-bit libraries need the 32-bit app_process on TVs that also have a 64-bit one
Invoke-TV shell "pkill -f '/ Helper [0]'" | Out-Null
Invoke-TV shell "p=app_process; [ -x /system/bin/app_process32 ] && p=app_process32; CLASSPATH=$local/helper.jar nohup `$p -Djava.library.path=$local / Helper 0 $local/naqi-tv.onnx > $local/local.log 2>&1 &" | Out-Null
Start-Sleep 5
if ((Invoke-TV shell "ps -A -o ARGS | grep '[/] Helper '") -notmatch 'Helper') {
    Stop-Install "the filter did not stay running:`n$(Invoke-TV shell cat $local/local.log)"
}

Set-Content $saved $TV
Write-Host "`nDone. In the TV's apps, open the music-removal icon (Arabic title): each opening turns the filter on or off." -ForegroundColor Green
Write-Host 'After the TV restarts, run start-after-restart.bat.'
