# run.sh <имя> [секунда снимка]: проигрывает test.wav на уже запущенном эмуляторе, сохраняет журнал и снимок экрана.
# Эмулятор должен писать звук в out/emu-out.wav (QEMU_WAV_PATH); файл читается только после остановки эмулятора.
SP="$(cygpath -m "$(cd "$(dirname "$0")" && pwd)")/out"; W="$SP/emu-out.wav"
. /n/android-tools/env.sh; export MSYS_NO_PATHCONV=1
adb.exe logcat -c; A=$(stat -c %s "$W")
adb.exe shell am start -n tv.nomusic.testplayer/.PlayActivity --es file test.wav >/dev/null 2>&1
S=${2:-20}; sleep $S; adb.exe exec-out screencap -p > "$SP/$1.png"; sleep $((44-S))
B=$(stat -c %s "$W"); echo "$A $B" > "$SP/$1.off"
adb.exe logcat -d -v epoch -s NoMusic NoMusicDet TestPlayer AndroidRuntime > "$SP/$1.log"; echo "$1: bytes $A..$B"
