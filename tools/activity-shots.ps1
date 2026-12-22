# Start one of her activities on the Echo and take screenshots of it: activity-shots.ps1 football 3 4
#   (3 screenshots, 4 s apart, into tests\<name>-1.png ...)
param([string]$Name, [int]$Count = 3, [int]$Every = 4, [int]$First = 3)
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
adb @a shell "am start -n dev.at.robot/.MainActivity --es activity $Name" 2>$null | Out-Null
Start-Sleep $First
for ($i = 1; $i -le $Count; $i++) {
    adb @a shell "screencap -p /sdcard/s.png"
    adb @a pull /sdcard/s.png "$(Split-Path $PSScriptRoot -Parent)\tests\$Name-$i.png" 2>$null | Out-Null
    if ($i -lt $Count) { Start-Sleep $Every }
}
adb @a logcat -d -s AndroidRuntime:E | Select-Object -Last 5
