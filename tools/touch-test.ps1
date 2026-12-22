# Touch on the Echo: two quick taps on her body (she falls over), then a grab and lift (carried, dropped)
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
function shot($n) { adb @a shell "screencap -p /sdcard/t.png"; adb @a pull /sdcard/t.png "$(Split-Path $PSScriptRoot -Parent)\tests\touch-$n.png" 2>$null | Out-Null }
adb @a shell "input tap 480 300; sleep 0.15; input tap 480 300"
Start-Sleep -Milliseconds 700; shot "fall1"
Start-Sleep -Milliseconds 900; shot "fall2"
Start-Sleep 4
# carried: a swipe from her body up and to the left, held at the end (the swipe's last point), then let go
adb @a shell "input swipe 480 320 300 150 900" ; shot "drop1"
Start-Sleep -Milliseconds 600; shot "drop2"
