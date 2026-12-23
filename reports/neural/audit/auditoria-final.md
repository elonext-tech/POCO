# Conferência final do pilar 02

Auditoria independente (frente C) sobre `f249923`, em 2026-12-23. Complementa `auditoria.md`, que continua sem alteração.

## Veredito

**APPROVED para tudo o que não é físico.** Não há achado crítico nem alto. Um achado médio (F1) e um baixo (F5) são afirmações em documentos, não defeitos do engine: NG-008 só deve ser verificado depois de corrigidos.

Nada aqui comprova desempenho, GPU, NPU, consumo ou temperatura em um POCO. Os 10 critérios físicos continuam bloqueados (NE-004.3, 005.5, 006.4, 007.4, 008.3, 009.4, 016.4, 022.4, NG-009 e NG-010), e a aprovação do pilar depende também do pilar 01.

## Como foi conferido

- `git diff face1e5 f249923` é vazio em `neural-core/src/main`, `neural/src/main`, `models`, `engine`, `core` e nas dependências. O código auditado é o mesmo.
- Leitura dos logs brutos, e não só dos resumos. Nenhum emulador foi iniciado e nenhum teste foi repetido nesta conferência.
- `neural_benchmark.py`, `neural_tests.py` e `matrix.py` com `--check`: os três sem diferença.

## Execução instrumentada

| | Android 8.1 | Android 11 | Android 16 |
|---|---|---|---|
| Página lida pelo teste | 4096 | 4096 | 16384 |
| Resultado | 10 de 10 | 10 de 10 | 10 de 10 |
| Modelos com prova do XNNPACK na 1ª abertura | 6 de 6 | 6 de 6 | 6 de 6 |
| Prova ao reabrir o mesmo modelo | 10 de 10 | 10 de 10 | 10 de 10 |
| Pacote minificado | 6 modelos, `16a2227` | 6 modelos, `face1e5` | 6 modelos, `16a2227` |

- A delegação é igual nas três versões: 9/9, 21/21, 8/9, 6/9, 4/4 e 3/4 nós. A concordância é 1,000, e o maior erro com XNNPACK é 1,85e-06. A referência é o arquivo gerado fora do aparelho, não uma segunda execução nele.
- **Sem XNNPACK, a prova é mais forte do que o limite informado.** O teste só afirma a ausência no cnn-fp32. Porém, no log bruto das três versões, nenhuma linha `Replacing` aparece durante a execução dos seis modelos sem delegado, entre dois grupos de linhas que mostram o canal funcionando. Esses grupos vêm do `Interpreter` auxiliar de `models()`, que lê a quantização com as opções padrão; não são do backend. A ausência nos outros cinco modelos foi lida no log e não é exigida pelo teste.

## Pacote

O APK em disco tem o SHA-256 de `package.txt` (`90e8c85c...88eb`) e o mesmo conteúdo: uma `libLiteRt.so`, uma `liblitert_jni.so` e uma `libpoco_engine.so` por ABI, nenhuma biblioteca de GPU ou NPU e seis modelos que somam cerca de 376 KB. É o mesmo APK das homologações do Android 8.1 e do 16. Ele inclui x86_64 só para o emulador.

## Critérios

| Critério | Confirmado | Limitação |
|---|---|---|
| NE-003.1 | sim | Computador (JVM) e emulador x86. Em ARM a CPU de referência pode usar a rotina nativa do pilar 01; o caminho sem ela não foi medido em aparelho |
| NE-005.1 | sim | Só x86_64 emulado. A prova é uma linha de log, que o Android pode descartar; int8, int4 e mlp-int8 têm delegação parcial |
| NE-005.2 | sim | Seis modelos pequenos, 24 casos cada; as rotinas ARM do XNNPACK não foram executadas |
| NE-005.3 | sim | Emulador sem aceleração de hardware, uma execução, ordem fixa dos motores. Não comprova ganho: 2 de 6 modelos ficaram mais lentos, e a razão do cnn-int8 varia de 2,8x (Android 8.1) a 15,6x (Android 16) |
| NE-005.4 | sim | Vale para o APK de `16a2227`; o XNNPACK fica dentro de `libLiteRt.so` |
| NE-006.2 | sim | No emulador a GPU recusou os seis modelos e a CPU atendeu. A queda anterior do driver foi testada com marcador, não com queda real |
| NE-007.2 | sim | Só o caso de ausência; nenhum hardware Qualcomm |
| NE-008.2 | sim | Só o caso de ausência; nenhum hardware MediaTek |
| NE-009.1 | sim | Emulador x86_64, não um aparelho antigo de 32 bits |
| NE-009.3 | sim | Análise do código e do pacote. O nome `libneuralnetworks` aparece em `libLiteRt.so` e em `libpoco_engine.so`, mas nenhuma biblioteca é ligada a ele |
| NG-001 | sim | Vale para a variante `cpu`; quem declarar GPU ou NPU acrescenta as bibliotecas |
| NG-003 | sim | 4 KB no Android 8.1 e no 11, 16 KB no 16. O Android 16 com 4 KB não foi executado |
| NG-004 | sim | Android 16, x86_64, APK de `16a2227` |
| NG-005 | sim | Previsto e comprovado estão separados; o comprovado é só emulador, sem nenhum POCO |

NG-007 pode citar este arquivo. NG-008 depende de F1 e F5.

## Achados

**F1 (médio, documento). Afirmação sem evidência sobre o Android 11.** `docs/neural/INTEGRATION.md` diz que as medições saem por `dumpsys activity` "também no Android 11", e o cabeçalho de `scripts/neural_sample.sh` diz que funciona nele. A extração só foi comprovada no Android 16. No Android 11 rodou o APK anterior, sem esse recurso; no 8.1 a extração falhou (`o aplicativo não entregou`, saída 1), e a correção do script (`3c06895`) veio depois, sem nova execução ali. Corrigir o texto para "comprovado no Android 16; não executado no 11 nem repetido no 8.1", ou executar nas duas versões. Convém resolver antes da homologação física, que usa esse caminho.

**F2 (baixo). Calibração incompleta no log do Android 8.1.** Aparecem 4 das 12 linhas `CALIBRADO`; nas outras versões aparecem as 12. As 18 medições e os 6 modelos verificados estão lá. Pode ser perda de linhas do log ou calibração inconclusiva, que o engine omite de propósito; a evidência não permite decidir, porque o diagnóstico não foi extraído. O resumo não menciona isso. Consequência: no Android 8.1 a precisão da CPU de referência só está registrada para o mlp-int8.

**F3 (baixo). `neural_sample.sh` aceita qualquer `APROVADO`.** Ele não confere o número de modelos: `APROVADO 0 modelos` passaria. Comparar com o total esperado.

**F4 (baixo). `pillar.json` e `AGENTS.md` divergem.** O primeiro lista como skills do pilar automated-testing, software-architecture, token-optimization e checkpoint-recovery; o segundo diz que não foram carregadas.

**F5 (baixo, documento). `BENCHMARK.md` promete mais do que o aplicativo mede.** A seção "O que falta" cita temperatura e NPU e diz que o `neural-sample` "faz essas medições". Ele só tem variantes `cpu` e `gpu`, e o benchmark não tem campo de temperatura; também não há comparação da rotina ARM com a básica. Restringir a frase ao que ele mede.

**F6 (baixo, registro). NE-003.1 aponta para um teste que não o prova.** A matriz cita `neural-instrumented-api27`, mas `NeuralDeviceTest` não executa a CPU de referência. As provas são `ReferenceCpuBackendTest`, no computador, e as linhas `referencia-kotlin` de `a36/homologation.txt`, com os seis modelos dentro da tolerância e rotina `basic`, que dispensa o JNI.

## Quem pode ler as medições

`NeuralActivity.dump` só entrega as medições com o argumento próprio. O serviço `dumpsys activity` e o atalho de homologação exigem a permissão `DUMP`, que um aplicativo comum não obtém ao ser instalado; só o shell, o sistema ou um aplicativo que a receba por ADB. O conteúdo não inclui entradas nem saídas de modelos. Sem achado.

## Carga do XNNPACK

**Aceitável como limitação declarada.** No Android 16 a carga vai de 669 a 1326 ms, contra 12 a 35 ms sem XNNPACK. A separação que faltava pode ser estimada pelo log bruto: entre as marcas `open` e `opened`, que cercam a abertura real, as seis últimas aberturas levaram de 19 a 44 ms. Quase todo o resto fica fora desse intervalo, onde está a leitura do logcat. No Android 8.1 a abertura levou de 5 a 15 ms, em cargas de 136 a 254 ms.

Portanto o custo é da comprovação, e não do XNNPACK. Condições:

1. Não apresentar esses números como carga do XNNPACK nem afirmar ganho de carga. `BENCHMARK.md` já avisa que a leitura está incluída.
2. Medir o custo na homologação física e, de preferência, gravar a leitura do log em campo separado.
3. Lembrar que ele se repete a cada abertura quando a prova é encontrada. O limite de oito tentativas só vale para aparelhos em que a linha nunca aparece.

## Documentos (NG-008)

Os 14 existem e foram lidos: README, spec e planning do pilar; ARCHITECTURE, TECHNOLOGY, COMPATIBILITY, BENCHMARK, MATRIX, INTEGRATION, SECURITY, AGENTS e TESTS em `docs/neural`; CHANGELOG e HANDOFF. BENCHMARK, MATRIX e HANDOFF são gerados e foram lidos em parte; os dois primeiros conferem com o `--check`. As afirmações maiores que a evidência são as de F1 e F5. Corrigidas as duas, NG-008 pode ser verificado.
