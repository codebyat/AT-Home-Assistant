# The island over YouTube Music: with the song's title, then long-pressed (the controls)
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
function shot($n) { adb @a shell "screencap -p /sdcard/i.png"; adb @a pull /sdcard/i.png "$(Split-Path $PSScriptRoot -Parent)\tests\island-$n.png" 2>$null | Out-Null }
adb @a shell "am start -n dev.at.robot/.MainActivity --es play 'Kesariya'" 2>$null | Out-Null
Start-Sleep 12
adb @a shell "monkey -p com.google.android.apps.youtube.music -c android.intent.category.LAUNCHER 1" 2>$null | Out-Null
Start-Sleep 5; shot "music"
adb @a shell "input swipe 480 45 480 45 900"
Start-Sleep 1; shot "open"
adb @a shell "input keyevent 127"
