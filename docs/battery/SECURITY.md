# Segurança e privacidade

- Nenhuma permissão, componente, serviço, wake lock ou dependência nova. O teste `BatteryPolicyTest` recusa no código as chamadas proibidas; o manifesto do pacote gerado está em `reports/battery/tests/lint-aar.txt` e as dependências, no SBOM em `reports/battery/sbom.cdx.json`.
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

## Auditoria

Dois agentes que não escreveram o código revisaram o código em quatro rodadas e depois as provas registradas, o que revelou mais um achado baixo, já corrigido (BI-04.1); o resumo está em `reports/battery/audit/resumo.md`. Todos os achados graves e médios foram corrigidos, cada um com teste ou conferência. Ficam registrados, todos baixos:

| Achado | Situação |
|---|---|
| Capacidade estimada pelo contador, quando não é informada | parar e iniciar com pouca carga usa uma estimativa menos precisa, que pode trocar o perfil. Exemplo: 4.450 mAh reais lidos como 4.630 com 22%; a atenção começa em 30% em vez de 35% |
| Estimativa errada feita em 100%, em quem só recarrega até 80% | leva 21 recargas para ser refeita com o controlador sempre ativo. Se errou para cima, os limites ficam menos cautelosos. `stop()` e `start()` ou um processo novo a refazem |
| Poucas leituras do contador | com menos de 16 quedas vistas, três recalibrações pequenas podem esconder o passo real; conferir em aparelho (BI-15.4) |
| Garantia do temporizador da fila | conferida só por leitura, sem teste que a isole |
| Cabo solto entre a escolha e a leitura do aparelho, no roteiro físico | o adb pode mostrar o número de série no terminal; não vai para o relatório |
| 7 avisos de vulnerabilidade em ferramentas de desenvolvimento | nenhuma vai para o aplicativo |

Informar `EnergyHardware(capacityMah = …)` evita as duas primeiras.

## Homologação física

O roteiro `tools/homologation/battery_physical.py` instala e remove um pacote de teste e limpa o log do sistema. Não grava o número de série, não muda ajuste nenhum e não simula bateria em aparelho físico.
