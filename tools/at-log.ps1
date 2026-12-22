# AT's own log lines from the Echo (no mic levels, no stack frames): at-log.ps1 [count]
param([int]$Count = 30)
$lines = adb logcat -d -v time -s AT:I
$lines | Where-Object { $_ -notmatch 'mic peak' -and $_ -notmatch '^\S+ \S+ W/AT\s+\(\d+\):\s+at ' -and $_ -notmatch '\tat ' } |
    Select-Object -Last $Count | ForEach-Object { $_.Substring(0, [Math]::Min(220, $_.Length)) }
