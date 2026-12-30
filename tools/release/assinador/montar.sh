#!/usr/bin/env bash
# Monta o kit de quem assina. Uso: tools/release/assinador/montar.sh PASTA_DE_SAIDA CHAVE_DO_TESTE [celular [APK_OFICIAL_SEM_ASSINATURA NOVIDADES.txt]]
# Com o APK, o celular assina e publica essa versão na mesma rodada; a soma dele fica em SHA256SUMS, e o APK é conferido aqui antes de entrar.
# A chave do ELONEXT TESTE vai no kit, que é entregue só ao dono. Nunca entra no repositório.
set -euo pipefail
aqui=$(cd "$(dirname "$0")" && pwd); saida=$1; jar="${ANDROID_HOME:-/opt/android-sdk}/build-tools/37.0.0/lib/apksigner.jar"; mkdir -p "$saida"; classes=$(mktemp -d); trap 'rm -rf "$classes"' EXIT
javac --release 11 -Xlint:all -Werror -cp "$jar" -d "$classes" "$aqui/Assinador.java"
jar --create --file "$saida/assinador.jar" --date 1981-01-01T01:01:02Z -C "$classes" .
if [ "${3:-}" = celular ]; then roteiros=(celular/configurar.sh celular/rodar.sh); else roteiros=(configurar.ps1 rodar.ps1 CONFIGURAR.cmd); fi
cp "$jar" "${roteiros[@]/#/$aqui/}" "$saida/"
extras=()
if [ -n "${4:-}" ]; then
  python3 "$aqui/../completar.py" --conferir "$4"; cp "$4" "$saida/ELONEXT-sem-assinatura.apk"; cp "$5" "$saida/NOVIDADES.txt"; extras=(ELONEXT-sem-assinatura.apk NOVIDADES.txt)
fi
install -m 600 "$2" "$saida/teste.keystore"
(cd "$saida" && sha256sum assinador.jar apksigner.jar "${roteiros[@]##*/}" teste.keystore "${extras[@]}" > SHA256SUMS)
