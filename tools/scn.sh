# scn.sh <mute|cut|volume> [порт]: полный сценарий на отдельном эмуляторе, результат в out/
#   mute   заглушение, cut   вырезание, volume   запасное заглушение громкостью
# Эмулятор запускается с -read-only: всё, что ставится, после остановки забывается.
N=$1; P=${2:-5554}
case "$N" in
  mute) VOL=12; PREP='true';;
  cut) VOL=12; PREP='cat /data/local/tmp/cut.xml > shared_prefs/settings.xml';;
  volume) VOL=5; PREP='touch files/force_volume';;
  *) echo "scn.sh <mute|cut|volume> [порт]"; exit 2;;
esac
T="$(cygpath -m "$(cd "$(dirname "$0")" && pwd)")"; SP="$T/out"; W="$SP/emu-$N.wav"; mkdir -p "$SP"
[ -f "$T/audio/test.wav" ] || node "$T/mk.js" >/dev/null || exit 1
. /n/android-tools/env.sh; export MSYS_NO_PATHCONV=1; S="-s emulator-$P"; B="$(cygpath -m "$NOMUSIC_BUILD_DIR")"
A1="$B/app/outputs/apk/debug/app-debug.apk"; A2="$B/testplayer/outputs/apk/debug/testplayer-debug.apk"
[ -f "$A1" ] && [ -f "$A2" ] || { echo "нет отладочных APK, сначала: gradle :app:assembleDebug :testplayer:assembleDebug"; exit 1; }
( export QEMU_AUDIO_DRV=wav QEMU_WAV_PATH="$(cygpath -w "$W")" QEMU_WAV_FREQUENCY=48000
  emulator.exe -avd tv34 -read-only -port $P -no-window -audio wav -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 2560 -cores 4 -no-metrics > "$SP/$N.emu.txt" 2>&1 ) &
sleep 10; for i in $(seq 1 90); do [ "$(timeout 5 adb.exe $S shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 1; done
[ "$i" = 90 ] && { echo "=== $N: эмулятор не загрузился"; adb.exe $S emu kill; exit 1; }
sleep 4
adb.exe $S push "$T/cut.xml" /data/local/tmp/cut.xml >/dev/null; adb.exe $S push "$T/audio/test.wav" /data/local/tmp/test.wav >/dev/null
for p in tv.nomusic tv.nomusic.testplayer; do adb.exe $S uninstall $p >/dev/null 2>&1; done
adb.exe $S install -r -g "$A1" | grep -v -e Success -e Performing; adb.exe $S install -r "$A2" | grep -v -e Success -e Performing
adb.exe $S shell 'run-as tv.nomusic.testplayer sh -c "mkdir -p files; cat > files/test.wav" < /data/local/tmp/test.wav; pm grant tv.nomusic android.permission.DUMP; appops set tv.nomusic PROJECT_MEDIA allow; appops set tv.nomusic SYSTEM_ALERT_WINDOW allow'
adb.exe $S shell "am force-stop tv.nomusic; run-as tv.nomusic sh -c 'mkdir -p files shared_prefs; $PREP'; for k in 1 2 3 4 5 6 7 8 9 10 11 12; do [ \$k -le $VOL ] && input keyevent KEYCODE_VOLUME_UP; done; am start -n tv.nomusic/.MainActivity >/dev/null 2>&1; sleep 4; input keyevent KEYCODE_DPAD_CENTER; sleep 4; dumpsys audio | grep -A6 STREAM_MUSIC: | grep streamVolume" > "$SP/$N.vol"
adb.exe $S logcat -c; A=$(stat -c %s "$W")
adb.exe $S shell am start -n tv.nomusic.testplayer/.PlayActivity --es file test.wav >/dev/null 2>&1
sleep 21; adb.exe $S exec-out screencap -p > "$SP/$N.png"; adb.exe $S shell "top -b -n 1 -d 1 | grep -E 'nomusic|audioserver'" > "$SP/$N.top" 2>&1; sleep 20
B=$(stat -c %s "$W"); adb.exe $S logcat -d -v epoch -s NoMusic NoMusicDet TestPlayer AndroidRuntime > "$SP/$N.log"
adb.exe $S emu kill >/dev/null 2>&1; wait
node -e "
const fs=require('fs');const [a,b]=process.argv.slice(1,3).map(Number);const f=fs.openSync(process.argv[3],'r');const o=44+Math.max(0,Math.floor((a-44)/4))*4;const n=Math.max(0,Math.min(fs.fstatSync(f).size,b+400000)-o);const x=Buffer.alloc(n);fs.readSync(f,x,0,n,o);fs.writeFileSync(process.argv[4],x)" $A $B "$W" "$SP/$N.raw"
echo "=== $N (bytes $A..$B)"; node "$T/analyze.js" $N; echo "top:"; cat "$SP/$N.top" "$SP/$N.vol"
[ "$N" = volume ] || node "$T/sep.js" $N
