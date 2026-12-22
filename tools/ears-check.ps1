# Music ears on the Echo: play a song, see the capture start and the delay found, CPU while it cleans, then stop
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
$since = (adb @a shell "date +'%m-%d %H:%M:%S.000'").Trim()
adb @a shell "media volume --stream 3 --set 9" 2>$null | Out-Null
adb @a shell "am start -n dev.at.robot/.MainActivity --es play 'Kesariya'" 2>$null | Out-Null
Start-Sleep 20
adb @a shell "top -b -n 1 | grep -E 'dev.at.robot|CPU' | head -4"
Start-Sleep 5
adb @a shell "input keyevent 127"
Start-Sleep 3
adb @a logcat -d -s AT -T "$since" | Where-Object { $_ -match 'music ears|capture|music: playing|heard:|woke' } | ForEach-Object { $_.Substring(0, [Math]::Min(200, $_.Length)) }
