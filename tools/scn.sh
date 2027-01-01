# scn.sh <mute|cut|volume|volume-mid> [порт]: полный сценарий на отдельном эмуляторе, результат в out/
#   mute         заглушение, громкость 15 из 15
#   cut          вырезание, громкость 15
#   volume       запасное заглушение громкостью, громкость 15
#   volume-mid   то же при громкости 8
#   voice        голос вступает поверх музыки, «Не трогать звук»: за сколько возвращается звук
#   voice-loud   то же, но музыка громче голоса, как часто бывает в фильмах
#   voice-film   музыка громче голоса на 5-10 дБ
#   voice-band   как voice, «Оставить полосу голоса»
#   voice-volume то же, «Не трогать звук», запасное заглушение громкостью
# LAG=мс: анализатор слышит звук с опозданием, как на телевизоре с долгим звуковым трактом.
# LEVEL=0..4: «Громкость музыки», номер по порядку (0: без музыки, 2: 15%).
# APK=путь: проверить другую отладочную сборку, OUT=имя: другое имя результата
# Несколько сценариев сразу: разные порты (5554, 5556, 5558, 5560) и запуск с паузой около 10 с.
# Эмулятор запускается с -read-only: всё, что ставится, после остановки забывается.
N=$1; P=${2:-5554}
case "$N" in
  mute) VOL=15; PREP='true';;
  cut) VOL=15; PREP='cat /data/local/tmp/cut.xml > shared_prefs/settings.xml';;
  volume) VOL=15; PREP='touch files/force_volume';;
  volume-mid) VOL=8; PREP='touch files/force_volume';;
  voice) VOL=15; TRACK=live; PREP='cat /data/local/tmp/voice.xml > shared_prefs/settings.xml';;
  voice-loud) VOL=15; TRACK=loud; PREP='cat /data/local/tmp/voice.xml > shared_prefs/settings.xml';;
  voice-film) VOL=15; TRACK=film; PREP='cat /data/local/tmp/voice.xml > shared_prefs/settings.xml';;
  voice-volume) VOL=15; TRACK=live; PREP='touch files/force_volume; cat /data/local/tmp/voice.xml > shared_prefs/settings.xml';;
  voice-band) VOL=15; TRACK=live; PREP='true';;
  *) echo "scn.sh <mute|cut|volume|volume-mid|voice|voice-loud|voice-film|voice-band|voice-volume> [порт]"; exit 2;;
esac
case "$N" in cut) XML=cut;; voice|voice-loud|voice-film|voice-volume) XML=voice;; *) XML=;; esac
MODE=$N; N=${OUT:-$N}; TRACK=${TRACK:-test}
T="$(cygpath -m "$(cd "$(dirname "$0")" && pwd)")"; SP="$T/out"; W="$SP/emu-$N.wav"; mkdir -p "$SP"
[ -f "$T/audio/test.wav" ] || node "$T/mk.js" >/dev/null || exit 1
[ -f "$T/audio/live.wav" ] || node "$T/mktrans.js" 9 live >/dev/null || exit 1
[ -f "$T/audio/film.wav" ] || OVER=-5,-8,-10 node "$T/mktrans.js" 9 film >/dev/null || exit 1
[ -f "$T/audio/loud.wav" ] || OVER=-1,-4,-7 node "$T/mktrans.js" 9 loud >/dev/null || exit 1
if [ -n "$LEVEL" ]; then
  { if [ -n "$XML" ]; then cat "$T/$XML.xml"; else echo '<map></map>'; fi; } | sed "s#</map>#<int name=\"musicLevel\" value=\"$LEVEL\" /></map>#" > "$SP/$N.xml"
  PREP="$PREP; cat /data/local/tmp/level.xml > shared_prefs/settings.xml"
fi
LEN=$(( ($(stat -c %s "$T/audio/$TRACK.wav") - 44) / 192000 + 1 ))
. /n/android-tools/env.sh; export MSYS_NO_PATHCONV=1; S="-s emulator-$P"; B="$(cygpath -m "$NOMUSIC_BUILD_DIR")"
A1="${APK:-$B/app/outputs/apk/debug/app-debug.apk}"; A2="$B/testplayer/outputs/apk/debug/testplayer-debug.apk"
[ -f "$A1" ] && [ -f "$A2" ] || { echo "нет отладочных APK, сначала: gradle :app:assembleDebug :testplayer:assembleDebug"; exit 1; }
( export QEMU_AUDIO_DRV=wav QEMU_WAV_PATH="$(cygpath -w "$W")" QEMU_WAV_FREQUENCY=48000
  emulator.exe -avd tv34 -read-only -port $P -no-window -audio wav -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 2560 -cores 4 -no-metrics > "$SP/$N.emu.txt" 2>&1 ) &
sleep 10; for i in $(seq 1 90); do [ "$(timeout 5 adb.exe $S shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 1; done
[ "$i" = 90 ] && { echo "=== $N: эмулятор не загрузился"; adb.exe $S emu kill; exit 1; }
sleep 4
adb.exe $S push "$T/cut.xml" /data/local/tmp/cut.xml >/dev/null; adb.exe $S push "$T/voice.xml" /data/local/tmp/voice.xml >/dev/null; adb.exe $S push "$T/audio/$TRACK.wav" /data/local/tmp/test.wav >/dev/null
[ -n "$LEVEL" ] && adb.exe $S push "$SP/$N.xml" /data/local/tmp/level.xml >/dev/null
for p in tv.nomusic tv.nomusic.testplayer; do adb.exe $S uninstall $p >/dev/null 2>&1; done
adb.exe $S install -r -g "$A1" | grep -v -e Success -e Performing; adb.exe $S install -r "$A2" | grep -v -e Success -e Performing
adb.exe $S shell 'run-as tv.nomusic.testplayer sh -c "mkdir -p files; cat > files/test.wav" < /data/local/tmp/test.wav; pm grant tv.nomusic android.permission.DUMP; appops set tv.nomusic PROJECT_MEDIA allow; appops set tv.nomusic SYSTEM_ALERT_WINDOW allow'
adb.exe $S shell "setprop log.tag.NoMusicDet DEBUG; am force-stop tv.nomusic; run-as tv.nomusic sh -c 'mkdir -p files shared_prefs; $PREP'; vol() { dumpsys audio | grep -A6 STREAM_MUSIC: | grep -m1 streamVolume | tr -dc 0-9; }; for k in \$(seq 40); do v=\$(vol); [ \$v -eq $VOL ] && break; [ \$v -gt $VOL ] && input keyevent KEYCODE_VOLUME_DOWN || input keyevent KEYCODE_VOLUME_UP; done; am start -n tv.nomusic/.MainActivity >/dev/null 2>&1; sleep 4; input keyevent KEYCODE_DPAD_CENTER; sleep 4; dumpsys audio | grep -A6 STREAM_MUSIC: | grep streamVolume" > "$SP/$N.vol"
[ -n "$LAG" ] && adb.exe $S shell "am start -n tv.nomusic/.LagActivity --ei ms $LAG >/dev/null; sleep 2; logcat -d -s NoMusic | grep lag="
adb.exe $S logcat -c; A=$(stat -c %s "$W")
adb.exe $S shell am start -n tv.nomusic.testplayer/.PlayActivity --es file test.wav >/dev/null 2>&1
sleep 21; adb.exe $S exec-out screencap -p > "$SP/$N.png"; adb.exe $S shell "top -b -n 1 -d 1 | grep -E 'nomusic|audioserver'" > "$SP/$N.top" 2>&1; sleep $((LEN - 20))
B=$(stat -c %s "$W"); adb.exe $S logcat -d -v epoch -s NoMusic NoMusicDet TestPlayer AndroidRuntime > "$SP/$N.log"
adb.exe $S emu kill >/dev/null 2>&1; wait
node -e "
const fs=require('fs');const [a,b]=process.argv.slice(1,3).map(Number);const f=fs.openSync(process.argv[3],'r');const o=44+Math.max(0,Math.floor((a-44)/4))*4;const n=Math.max(0,Math.min(fs.fstatSync(f).size,b+400000)-o);const x=Buffer.alloc(n);fs.readSync(f,x,0,n,o);fs.writeFileSync(process.argv[4],x)" $A $B "$W" "$SP/$N.raw"
echo "=== $N (bytes $A..$B)"; if [ $TRACK != test ]; then node "$T/onset.js" $N $TRACK; exit; fi; node "$T/analyze.js" $N; echo "top:"; cat "$SP/$N.top" "$SP/$N.vol"
case "$MODE" in volume*) ;; *) node "$T/sep.js" $N;; esac
