# Создаёт audio\s1.wav и audio\s2.wav: речь голосами Windows для тестовой дорожки (дальше: node mk.js)
Add-Type -AssemblyName System.Speech
$d = Join-Path $PSScriptRoot 'audio'; New-Item -ItemType Directory -Force $d | Out-Null
$fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo 48000,([System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen),([System.Speech.AudioFormat.AudioChannel]::Mono)
$en1 = 'The river bends to the north just past the old mill. We walked there every summer, and my brother always carried the lamp. Nobody spoke until we reached the bridge, and then everyone started talking at once about the storm.'
$en2 = 'I told you yesterday that the train leaves at seven. If we miss it, we will have to wait until morning. Please take the blue suitcase, and do not forget the letters on the kitchen table, because they are very important.'
foreach ($x in @(@('s1','Microsoft David Desktop',$en1),@('s2','Microsoft Zira Desktop',$en2))) {
  $s = New-Object System.Speech.Synthesis.SpeechSynthesizer; $s.SelectVoice($x[1]); $s.SetOutputToWaveFile("$d\$($x[0]).wav",$fmt); $s.Speak($x[2]); $s.Dispose() }
