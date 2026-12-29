#!/usr/bin/env bash
# Monta o kit do notebook. Uso: tools/release/assinador/montar.sh PASTA_DE_SAIDA
set -euo pipefail
aqui=$(cd "$(dirname "$0")" && pwd); saida=$1; jar="${ANDROID_HOME:-/opt/android-sdk}/build-tools/37.0.0/lib/apksigner.jar"; mkdir -p "$saida"; classes=$(mktemp -d); trap 'rm -rf "$classes"' EXIT
javac --release 11 -Xlint:all -Werror -cp "$jar" -d "$classes" "$aqui/Assinador.java"
jar --create --file "$saida/assinador.jar" --date 1981-01-01T01:01:02Z -C "$classes" .
cp "$jar" "$aqui/configurar.ps1" "$aqui/rodar.ps1" "$aqui/CONFIGURAR.cmd" "$saida/"
(cd "$saida" && sha256sum assinador.jar apksigner.jar configurar.ps1 rodar.ps1 CONFIGURAR.cmd > SHA256SUMS)
