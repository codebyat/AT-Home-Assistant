# Install the new AT on the Echo once she is idle (a real conversation is not cut), and start her again
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
for ($i = 0; $i -lt 30; $i++) {
    $last = adb @a logcat -d -s AT | Where-Object { $_ -match 'mic peak' } | Select-Object -Last 1
    if ($last -match 'mode WAIT' -or -not $last) { break }
    Start-Sleep 3
}
adb @a install -r app\build\outputs\apk\debug\app-debug.apk 2>&1 | Select-Object -Last 1
adb @a shell "am force-stop dev.at.robot; am start -n dev.at.robot/.MainActivity" 2>$null | Out-Null
Start-Sleep 8
adb @a logcat -d -s AT | Where-Object { $_ -match 'place|bright|keeper|crash|ears|sound:' } | Select-Object -Last 6
