# Test recordings for the voiceprint unit test (app/src/test): "Hey AT" from Windows' voices at several speeds, and
# other phrases that must not match. Into app/src/test/resources/voice/.
Add-Type -AssemblyName System.Speech
$out = '$(Split-Path $PSScriptRoot -Parent)\app\src\test\resources\voice'
New-Item -ItemType Directory -Force $out | Out-Null
Get-ChildItem $out -Filter *.wav | Remove-Item
$s = New-Object System.Speech.Synthesis.SpeechSynthesizer
$fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
$voices = $s.GetInstalledVoices() | ForEach-Object { $_.VoiceInfo.Name }
Write-Output ("voices: " + ($voices -join ', '))
$v = $voices[0]
$s.SelectVoice($v)
$i = 0
foreach ($rate in -2, -1, 0, 0, 1, 2, 3, -1, 1, 0) {
    $s.Rate = $rate
    $s.SetOutputToWaveFile("$out\pos_$i.wav", $fmt); $s.Speak('Hey A T'); $i++
}
$i = 0
foreach ($p in 'Hey there', 'eighty', 'What time is it', 'Hey Siri', 'A cup of tea', 'Hey Alexa', 'It is eighty degrees', 'Today is a nice day') {
    $s.Rate = 0
    $s.SetOutputToWaveFile("$out\neg_$i.wav", $fmt); $s.Speak($p); $i++
}
$s.SetOutputToNull()
$s.Dispose()
Get-ChildItem $out | Measure-Object | ForEach-Object { "files: " + $_.Count }
