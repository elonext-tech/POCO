#!/usr/bin/env bash
# Uma placa de som de mentira para a máquina de teste: alto-falante que ninguém ouve e microfone com chiado de sala comum.
# Microfone só de zeros é microfone mudo, e o aplicativo, com razão, não diz que está ouvindo.
set -euo pipefail
pulseaudio --check 2>/dev/null || pulseaudio --start --exit-idle-time=-1
pactl load-module module-null-sink sink_name=alto_falante > /dev/null
pactl load-module module-null-sink sink_name=sala > /dev/null
pactl set-default-sink alto_falante
pactl set-default-source sala.monitor
nohup python3 -c '
import random, sys
bloco = b"".join(random.randint(-300, 300).to_bytes(2, "little", signed=True) for _ in range(48000))
while True: sys.stdout.buffer.write(bloco)
' 2> /dev/null | nohup pacat --playback --device=sala --format=s16le --rate=48000 --channels=1 > /dev/null 2>&1 &
sleep 1
pactl list short sources
{ timeout 3 parec --device=sala.monitor --format=s16le --rate=16000 --channels=1 2> /dev/null || true; } | head -c 32000 | python3 -c '
import array, sys
v = array.array("h", sys.stdin.buffer.read()); pico = max(map(abs, v), default=0)
print("som da sala, no máximo:", pico); sys.exit(pico == 0)
'
