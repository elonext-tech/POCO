# Segurança e privacidade

- Nenhuma permissão, componente, serviço, wake lock ou dependência nova. O teste `BatteryPolicyTest` confere isso no código.
- O pilar só lê o que o Android entrega a qualquer aplicativo. Não pede para sair da otimização de bateria, não liga nem desliga a economia, não lê consumo de outros aplicativos e não usa ajuste próprio do HyperOS.
- Nada é gravado em disco nem enviado. Diagnóstico, fila e medições ficam na memória do processo, com tamanho fixo.
- O diagnóstico não traz texto de pedido, identificador do aparelho nem nome de trabalho: só contagens, níveis e motivos.
- O nome de uma carga medida segue um formato fixo; texto de pedido é recusado.
- Falhas de um trabalho guardam o identificador e o tipo do erro, nunca a mensagem.

| Risco | Tratamento |
|---|---|
| Leitura ausente, antiga ou contraditória tratada como bateria boa | nível desconhecido, com limites conservadores; sem prova, o nível não melhora |
| Consulta de economia ou sono que falha | vale a última resposta, e a limitação aparece no diagnóstico |
| Trabalho pesado com bateria crítica | recusado antes de começar; em andamento, recebe o pedido de parada e aparece em `stuck()` até parar |
| Bloco que ignora o cancelamento | continua listado; o pilar não encerra processo à força |
| Contador grosseiro indicar motor "mais econômico" | a diferença precisa superar o erro do contador, no mesmo nível, com três medições de cada lado |
| Carregador fraco que não sustenta o uso | tratado como descarga; trabalho que exige recarga espera |

## Homologação física

O roteiro `tools/homologation/battery_physical.py` instala e remove um pacote de teste e limpa o log do sistema. Não grava o número de série, não muda ajuste nenhum e não simula bateria em aparelho físico.
