# on.sh: перезапускает приложение на уже запущенном эмуляторе и нажимает «Включить»
. /n/android-tools/env.sh; export MSYS_NO_PATHCONV=1
adb.exe shell 'setprop log.tag.NoMusicDet DEBUG; am force-stop tv.nomusic; am start -n tv.nomusic/.MainActivity >/dev/null 2>&1'; sleep 2; adb.exe shell input keyevent KEYCODE_DPAD_CENTER; sleep 3
