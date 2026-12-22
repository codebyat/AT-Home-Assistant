# The echo canceller's material: the mic and what the Echo plays, recorded together while a song plays
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
adb @a shell "appops set dev.at.robot PROJECT_MEDIA allow"
$since = (adb @a shell "date +'%m-%d %H:%M:%S.000'").Trim()
adb @a shell "media volume --stream 3 --set 9" 2>$null | Out-Null
if ($args[0] -eq 'noise') { adb @a shell "am start -n dev.at.robot/.MainActivity --es noise white" 2>$null | Out-Null } else { adb @a shell "am start -n dev.at.robot/.MainActivity --es play 'Kesariya'" 2>$null | Out-Null }
Start-Sleep 12
adb @a shell "am start -n dev.at.robot/.MainActivity --ez cap_test true" 2>$null | Out-Null
Start-Sleep 18
adb @a shell "input keyevent 127"; adb @a shell "am start -n dev.at.robot/.MainActivity --es noise stop" 2>$null | Out-Null
adb @a logcat -d -s AT -T "$since" | Where-Object { $_ -match 'aec|capture|music: playing|ears' } | ForEach-Object { $_.Substring(0, [Math]::Min(220, $_.Length)) }
foreach ($n in 'mic', 'ref') { adb @a pull /sdcard/Android/data/dev.at.robot/files/cap-$n.wav "$(Split-Path $PSScriptRoot -Parent)\tests\cap-$n.wav" 2>$null | Out-Null }
Get-Item $(Split-Path $PSScriptRoot -Parent)\tests\cap-*.wav | Select-Object Name, Length
