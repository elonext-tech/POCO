#!/usr/bin/env bash
# Cria (uma vez) e liga um Android emulado para o roteiro.py. Uso: ligar.sh API [opções do emulador]
# Usa $ANDROID_HOME e $ANDROID_AVD_HOME; o registro do emulador vai para $EMULADOR_LOG.
set -euo pipefail
api="$1"; shift
avd="elonext-$api"
casa="${ANDROID_AVD_HOME:?defina ANDROID_AVD_HOME}"
log="${EMULADOR_LOG:?defina EMULADOR_LOG}"
adb="$ANDROID_HOME/platform-tools/adb"
if [ ! -f "$casa/$avd.avd/config.ini" ]; then
  mkdir -p "$casa"
  echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd --force --name "$avd" --package "system-images;android-$api;google_apis;x86_64" --path "$casa/$avd.avd"
  cat >> "$casa/$avd.avd/config.ini" <<FIM
hw.lcd.width=720
hw.lcd.height=1560
hw.lcd.density=320
hw.ramSize=4096
hw.cpu.ncore=4
hw.keyboard=yes
hw.mainKeys=no
hw.audioInput=yes
hw.audioOutput=yes
disk.dataPartition.size=4G
FIM
fi
nohup "$ANDROID_HOME/emulator/emulator" -avd "$avd" -port 5554 -no-window -no-boot-anim -no-snapshot -no-metrics \
  -gpu swiftshader_indirect -camera-back none -camera-front none -change-locale pt-BR "$@" > "$log" 2>&1 &
emulador=$!
for _ in $(seq 180); do
  if ! kill -0 "$emulador" 2>/dev/null; then tail -n 30 "$log"; echo "o emulador fechou"; exit 1; fi
  if [ "$(timeout 10 "$adb" -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then echo "Android $api ligado"; exit 0; fi
  sleep 3
done
tail -n 30 "$log"; echo "o Android $api não terminou de iniciar em 9 minutos"; exit 1
