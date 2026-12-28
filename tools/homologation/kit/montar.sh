#!/usr/bin/env bash
# Monta o ZIP de homologação: montar.sh <apk debug> <pasta de saída> [IP:PORTA inicial]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../../.." && pwd); v=$(cat "$root/app/VERSION")
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
cp "$1" "$tmp/ELONEXT-Teste-$v-debug-arm64.apk"
cp "$here/../app_physical.ps1" "$here"/{iniciar.ps1,INICIAR_TESTES.bat,DIAGNOSTICO_ADB.bat,LEIA-ME.txt} "$tmp/"
sed -i 's/\r$//; s/$/\r/' "$tmp"/*.{ps1,bat,txt}
(cd "$tmp" && sha256sum *.apk *.ps1 *.bat LEIA-ME.txt > SHA256SUMS.txt)
[ $# -lt 3 ] || printf '%s\r\n' "$3" > "$tmp/endereco.txt"
mkdir -p "$2"; out="$(cd "$2" && pwd)/ELONEXT-Homologacao-$v.zip"
(cd "$tmp" && python3 -c "import sys,zipfile,os
z=zipfile.ZipFile(sys.argv[1],'w',zipfile.ZIP_DEFLATED)
[z.write(f) for f in sorted(os.listdir('.'))]; z.close()" "$out")
echo "$out"
