# For each microphone input: AT says "Hey A T, what time is it?" out of her own speaker while her microphone
# records 10 s; the recording comes back to the PC and the wake word model (tools/wake-test.sh) reads it.
param([string[]]$Sources = @('recognition', 'mic', 'unprocessed', 'camcorder'), [float]$Gain = 8)
$s = $env:ADB_SERIAL
$dir = '$(Split-Path $PSScriptRoot -Parent)\shots'
foreach ($src in $Sources) {
    adb -s $s shell am start -n dev.at.robot/.MainActivity --es mic_source $src --ef mic_gain $Gain | Out-Null
    Start-Sleep 22                                             # her ears start again (the wake model loads)
    adb -s $s shell am start -n dev.at.robot/.MainActivity --ez mic_test true | Out-Null
    Start-Sleep 1
    adb -s $s shell am start -n dev.at.robot/.MainActivity --es say "'Hey A T, what time is it?'" | Out-Null
    Start-Sleep 11
    adb -s $s pull /sdcard/Android/data/dev.at.robot/files/mic.wav "$dir\mic-$src.wav" 2>&1 | Out-Null
    $peak = (adb -s $s logcat -d -s AT | Select-String 'mic peak' | Select-Object -Last 4 | ForEach-Object { [int]($_.Line -replace '.*mic peak (\d+).*', '$1') } | Measure-Object -Maximum).Maximum
    Write-Output ("{0,-12} loudest 100 ms: {1}" -f $src, $peak)
    adb -s $s logcat -c
}
