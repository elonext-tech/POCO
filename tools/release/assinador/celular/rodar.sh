#!/usr/bin/env bash
# Assina e publica o que a central aprovou. Chamado pelo Android de hora em hora ou por: bash ~/.elonext-assinador/rodar.sh
set -euo pipefail
umask 077
pasta=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# Uma execução por vez: a trava some sozinha quando o processo termina.
exec 9> "$pasta/trava"
flock -n 9 || { echo "Já há uma verificação em andamento."; exit 0; }
. "$pasta/config"
command -v termux-wake-lock > /dev/null && { termux-wake-lock || true; trap 'termux-wake-unlock || true' EXIT; }
# Os segredos entram por stdin: argumento de programa aparece na lista de processos.
cat "$pasta/credencial" <(printf '%s\n%s\n' "$CHAVE" "$ALIAS") "$pasta/senha" | java ${ELX_OPCOES:-} -Xmx512m -cp "$pasta/apksigner.jar:$pasta/assinador.jar" Assinador rodar "$SERVIDOR" "$pasta/versoes" 9>&-
