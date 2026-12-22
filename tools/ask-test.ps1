# A spoken test question to AT on the Echo (a WAV already in her files folder), then her log since and a screenshot:
#   ask-test.ps1 img.wav [seconds] [shot.png]
# Waits (up to a minute) until she is idle, so a real conversation is not cut. The log is not cleared.
param([string]$Wav, [int]$Wait = 14, [string]$Shot = "")
$a = (if ($env:ADB_SERIAL) { '-s', $env:ADB_SERIAL } else { @() })
for ($i = 0; $i -lt 20; $i++) {
    $last = adb @a logcat -d -s AT | Where-Object { $_ -match 'mic peak' } | Select-Object -Last 1
    if ($last -match 'mode WAIT') { break }
    Start-Sleep 3
}
$since = (adb @a shell "date +'%m-%d %H:%M:%S.000'").Trim()
adb @a shell "am start -n dev.at.robot/.MainActivity --es live_wav /sdcard/Android/data/dev.at.robot/files/$Wav" *> $null
Start-Sleep $Wait
if ($Shot) { adb @a shell "screencap -p /sdcard/s.png"; adb @a pull /sdcard/s.png $Shot *> $null }
$enc = [Console]::OutputEncoding; [Console]::OutputEncoding = [Text.Encoding]::UTF8
adb @a logcat -d -s AT -T "$since" | Where-Object { $_ -notmatch 'mic peak|beginning of' } | ForEach-Object { $_.Substring(0, [Math]::Min(240, $_.Length)) }
[Console]::OutputEncoding = $enc
