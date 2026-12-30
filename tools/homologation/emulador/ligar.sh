#!/usr/bin/env bash
# Cria (uma vez) e liga um Android emulado para o roteiro.py. Uso: ligar.sh API [opções do emulador]
# Usa $ANDROID_HOME e $ANDROID_AVD_HOME; o registro do emulador vai para $EMULADOR_LOG.
set -euo pipefail
api="$1"; shift
avd="elonext-$api"
casa="${ANDROID_AVD_HOME:?defina ANDROID_AVD_HOME}"
log="${EMULADOR_LOG:?defina EMULADOR_LOG}"
adb="$ANDROID_HOME/platform-tools/adb"
idioma=()
if [ ! -f "$casa/$avd.avd/config.ini" ]; then
  idioma=(-change-locale pt-BR)   # fica gravado no AVD; repetir em toda partida reinicia o Android logo depois de ligar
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
partir() {
nohup "$ANDROID_HOME/emulator/emulator" -avd "$avd" -port 5554 -no-window -no-boot-anim -no-snapshot -no-metrics \
  -gpu swiftshader_indirect -camera-back none -camera-front none "${idioma[@]}" "$@" >> "$log" 2>&1 &
emulador=$!
}
: > "$log"; partir "$@"
# Ligado é o sistema respondendo por 30 segundos seguidos: a troca de idioma derruba os serviços depois do primeiro aviso de pronto.
responde() {
  [ "$(timeout 10 "$adb" -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] &&
    timeout 10 "$adb" -s emulator-5554 shell pm path android 2>/dev/null | grep -q '^package:'
}
seguidas=0; de_novo=0; SECONDS=0
while [ "$SECONDS" -lt 540 ]; do
  # Um aparelho guardado que não volta: diz o que via e parte uma vez com ele em branco, em português.
  if [ "$SECONDS" -gt 240 ] && [ "$de_novo" = 0 ] && [ "$seguidas" = 0 ]; then
    de_novo=1; "$adb" devices -l
    echo "sem resposta em 4 minutos; boot_completed=[$(timeout 10 "$adb" -s emulator-5554 shell getprop sys.boot_completed 2>&1 | tr -d '\r')] pm=[$(timeout 10 "$adb" -s emulator-5554 shell pm path android 2>&1 | head -c 200)]"
    kill "$emulador" 2>/dev/null || true; for _ in $(seq 20); do kill -0 "$emulador" 2>/dev/null || break; sleep 1; done
    idioma=(-wipe-data -change-locale pt-BR); partir "$@"; sleep 5
  fi
  if ! kill -0 "$emulador" 2>/dev/null; then tail -n 30 "$log"; echo "o emulador fechou"; exit 1; fi
  if responde; then seguidas=$((seguidas + 1)); else seguidas=0; fi
  if [ "$seguidas" -ge 10 ]; then echo "Android $api ligado, em $("$adb" -s emulator-5554 shell getprop persist.sys.locale | tr -d '\r')"; exit 0; fi
  sleep 3
done
tail -n 30 "$log"; echo "o Android $api não terminou de iniciar em 9 minutos"; exit 1
