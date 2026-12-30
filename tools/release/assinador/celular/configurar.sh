#!/usr/bin/env bash
# Uma vez só, no Termux: publica o ELONEXT oficial que veio no kit, guarda a senha na área privada do Termux e liga a assinatura automática das próximas versões.
# Uso: bash configurar.sh [CHAVE.jks]     Desfazer: bash configurar.sh --retirar
# A chave continua onde está: não é copiada nem enviada.
set -euo pipefail
umask 077
aqui=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
pasta="$HOME/.elonext-assinador"; baixados="$HOME/storage/downloads"
SERVIDOR=${ELX_SERVIDOR:-https://elonext-nexus.junhodorval649.workers.dev}; ALIAS=${ELX_ALIAS:-elonext}; TAREFA=2003
para() { echo "PAROU: $*" >&2; exit 1; }

if [ "${1:-}" = --retirar ]; then
  command -v termux-job-scheduler > /dev/null && timeout 15 termux-job-scheduler --cancel --job-id "$TAREFA" || true
  rm -f "$pasta/rodar.sh" "$pasta/senha" "$pasta/credencial" "$pasta/config"
  echo "Assinatura automática desligada. Retire também o Celular no painel, em Versões."; exit 0
fi

command -v java > /dev/null || { command -v pkg > /dev/null || para "falta o Java."; echo "Instalando o Java do Termux."; pkg install -y openjdk-21 || pkg install -y openjdk-17; }
command -v java > /dev/null || para "o Java não foi instalado."
(cd "$aqui" && sha256sum --quiet -c SHA256SUMS) || para "o kit chegou incompleto. Baixe de novo."

chave=${1:-}
if [ -z "$chave" ]; then
  mapfile -t achei < <(find "$HOME" "$baixados/" -maxdepth 4 -type f -name 'elonext*.jks' 2> /dev/null | sort -u)
  [ "${#achei[@]}" -eq 1 ] || para "encontrei ${#achei[@]} arquivos elonext*.jks. Rode de novo com o caminho: bash configurar.sh /caminho/da/chave.jks"
  chave=${achei[0]}
fi
[ -f "$chave" ] || para "não achei a chave em $chave."
CHAVE=$(realpath "$chave")

mkdir -p "$pasta/versoes"
cp "$aqui/assinador.jar" "$aqui/apksigner.jar" "$aqui/rodar.sh" "$pasta/"
# O Android chama o arquivo direto: precisa ser executável e apontar para o bash do Termux.
sed -i "1s|.*|#!$(command -v bash)|" "$pasta/rodar.sh"; chmod 700 "$pasta/rodar.sh"
# A chave do ELONEXT TESTE é procurada ao lado da pasta das versões.
[ ! -f "$aqui/teste.keystore" ] || cp "$aqui/teste.keystore" "$pasta/"
assinador() { java ${ELX_OPCOES:-} -Xmx512m -cp "$pasta/apksigner.jar:$pasta/assinador.jar" Assinador "$@"; }

# O APK é guardado na área privada antes de tudo: o que for assinado é esta cópia, conferida de novo com a soma.
kit="$pasta/versoes/oficial.tmp"; soma=""; trap 'rm -f "$kit"' EXIT
if [ -f "$aqui/ELONEXT-sem-assinatura.apk" ]; then
  soma=$(awk '$2 == "ELONEXT-sem-assinatura.apk" { print $1 }' "$aqui/SHA256SUMS"); [ -n "$soma" ] || para "o APK do kit está sem a soma."
  cp "$aqui/ELONEXT-sem-assinatura.apk" "$kit"
  echo "Este kit publica o ELONEXT oficial. Compare a soma com a da mensagem que trouxe o kit; se for outra, pare com Ctrl+C:"; echo "  $soma"
else echo "Este kit não traz o APK oficial: ele só liga a assinatura das próximas versões."; fi

echo "1 de 3. Digite a senha da chave. Ela não aparece na tela."
IFS= read -rs senha; echo
printf '%s\n' "$CHAVE" "$ALIAS" "$senha" | assinador conferir
printf '%s\n' "$senha" > "$pasta/senha"; unset senha

echo "2 de 3. No navegador, abra $SERVIDOR/admin, entre com o Google, vá em Versões e digite este código:"
assinador parear "$SERVIDOR" "Celular" > "$pasta/credencial"
assinador esperar "$SERVIDOR" < "$pasta/credencial"
printf 'CHAVE=%q\nALIAS=%q\nSERVIDOR=%q\n' "$CHAVE" "$ALIAS" "$SERVIDOR" > "$pasta/config"

# Rodar de novo não publica a mesma versão outra vez, e uma recusa aqui não impede as próximas.
saiu=0
if [ -n "$soma" ] && [ "$(cat "$pasta/entregue" 2> /dev/null || true)" = "$soma" ]; then echo "O ELONEXT oficial deste kit já foi publicado."
elif [ -n "$soma" ]; then
  echo "Assinando e publicando o ELONEXT oficial. Pode levar alguns minutos."
  exec 9> "$pasta/trava"; flock 9   # a verificação de hora em hora usa a mesma pasta
  if cat "$pasta/credencial" <(printf '%s\n%s\n' "$CHAVE" "$ALIAS") "$pasta/senha" | assinador entregar "$SERVIDOR" "$pasta/versoes" "$kit" "$soma" "$(cat "$aqui/NOVIDADES.txt" 2> /dev/null || true)"; then echo "$soma" > "$pasta/entregue"
  else saiu=1; echo "O ELONEXT oficial NÃO foi publicado. O motivo está acima."; fi
  exec 9>&-
fi

echo "3 de 3. Ligando a verificação de hora em hora."
# Ele sai com sucesso mesmo quando não agenda: só "response 1" é agendamento feito.
if command -v termux-job-scheduler > /dev/null && timeout 15 termux-job-scheduler --job-id "$TAREFA" --script "$pasta/rodar.sh" --period-ms 3600000 --network any --persisted true 2>&1 | grep -q "response 1"; then
  echo "Ligada."
else
  echo "AVISO: a verificação automática NÃO foi ligada. Instale o aplicativo Termux:API, da mesma loja do Termux, rode: pkg install termux-api"
  echo "e depois rode este configurador de novo. Até lá, cada versão nova sai com: bash $pasta/rodar.sh"
fi
echo "Conferindo se há outra versão aprovada."
bash "$pasta/rodar.sh"
exit "$saiu"
