# Создаёт audio\v1..v6.wav: короткие реплики шестью голосами Windows для дорожки переходов (дальше: node mktrans.js)
Add-Type -AssemblyName System.Speech
$d = Join-Path $PSScriptRoot 'audio'; New-Item -ItemType Directory -Force $d | Out-Null
$fmt = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo 48000,([System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen),([System.Speech.AudioFormat.AudioChannel]::Mono)
$x = @(
 @('v1','Microsoft David Desktop','Where have you been all this time, we were waiting. Tell me what happened at the station last night. Nobody believes this story, and you know it.'),
 @('v2','Microsoft Zira Desktop','Listen to me, we have to leave before they come back. I have never seen this place in my life. Give me the keys and close the door behind you.'),
 @('v3','Microsoft Irina Desktop','Послушай, нам нужно уходить, пока они не вернулись. Я никогда в жизни не видела этого места. Дай мне ключи и закрой за собой дверь.'),
 @('v4','Microsoft Hazel Desktop','Good evening, could you show me the way to the harbour. My sister is waiting for me on the other side. Thank you, that is very kind of you.'),
 @('v5','Microsoft Hedda Desktop','Wo bist du die ganze Zeit gewesen, wir haben gewartet. Niemand glaubt diese Geschichte, und das weisst du. Gib mir die Schluessel.'),
 @('v6','Microsoft Hortense Desktop','Bonsoir, pouvez-vous me montrer le chemin du port. Ma soeur attend de l autre cote de la riviere. Donnez-moi les cles et fermez la porte.'))
foreach ($v in $x) { $s = New-Object System.Speech.Synthesis.SpeechSynthesizer; $s.SelectVoice($v[1]); $s.SetOutputToWaveFile("$d\$($v[0]).wav",$fmt); $s.Speak($v[2]); $s.Dispose() }
