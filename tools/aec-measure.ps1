# Step 1 of the music fix: how much of the music does the Echo's own echo canceller remove?
# Plays a song through AT, records the mic three ways (AecTest), prints the levels, stops the music.
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
$since = (adb @a shell "date +'%m-%d %H:%M:%S.000'").Trim()
adb @a shell "media volume --stream 3 --set 9" 2>$null | Out-Null          # about 60% of 15
adb @a shell "am start -n dev.at.robot/.MainActivity --es play 'Kesariya'" 2>$null | Out-Null
Start-Sleep 12
adb @a shell "am start -n dev.at.robot/.MainActivity --ez aec_test true" 2>$null | Out-Null
Start-Sleep 30
adb @a shell "input keyevent 127"
adb @a logcat -d -s AT -T "$since" | Where-Object { $_ -match 'aec|music: playing|ears' } | ForEach-Object { $_.Substring(0, [Math]::Min(220, $_.Length)) }
foreach ($n in 'A', 'B', 'C') { adb @a pull /sdcard/Android/data/dev.at.robot/files/aec-$n.wav "$(Split-Path $PSScriptRoot -Parent)\tests\aec-$n.wav" 2>$null | Out-Null }
