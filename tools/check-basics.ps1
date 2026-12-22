# After changes on the Echo: does music still play (YouTube Music via AT), does her voice still speak, memory free
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
$since = (adb @a shell "date +'%m-%d %H:%M:%S.000'").Trim()
adb @a shell "am start -n dev.at.robot/.MainActivity --es play 'Kesariya'" 2>$null | Out-Null
Start-Sleep 14
adb @a shell "dumpsys media_session | grep -E 'state=PlaybackState' | cut -c1-60"
adb @a shell "input keyevent 127"                       # pause it again
Start-Sleep 2
adb @a shell "am start -n dev.at.robot/.MainActivity --es say 'Everything still works.'" 2>$null | Out-Null
Start-Sleep 8
adb @a logcat -d -s AT -T "$since" | Where-Object { $_ -match 'music|beat|said|voice' } | ForEach-Object { $_.Substring(0, [Math]::Min(200, $_.Length)) }
adb @a shell "grep MemAvailable /proc/meminfo"
