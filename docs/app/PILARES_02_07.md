# Os motores do app substituem os pilares 02 e 07?

**Não por completo.** O app cobre o que o usuário sente (conversar, ouvir, falar, funcionar sem internet). Faltam serviços internos do pilar 02 e quatro pontos do 07. Comparação feita lendo o código da 0.13.0 e rodando os motores reais no computador; não é auditoria nem aprovação de pilar.

- **Tem:** o app faz o que o componente pede. **Parcial:** faz uma parte. **Falta:** não faz.

## Pilar 02, Neural Engine

O app executa GGUF (llama.cpp) e ONNX (ONNX Runtime). Não usa nenhum modelo TFLite, o formato do pilar 02.

| Componente | App | O que muda |
|---|---|---|
| NE-001 interface única | parcial | três motores, cada um com sua interface |
| NE-002 hardware, NE-009 aparelhos antigos, NE-023 orçamento | tem | recursos da CPU, memória, calor e bateria reais; Android 8.1 ou mais novo |
| NE-003 CPU | tem | motor em processo separado; não há versão sem biblioteca nativa |
| NE-004 ARM | tem | motor i8mm quando todos os núcleos aceitam, senão o básico; ganho nunca medido em POCO |
| NE-005 XNNPACK | falta | o ONNX Runtime usa as rotinas dele |
| NE-006 GPU | parcial | Vulkan opcional, desligado; nunca medido em aparelho |
| NE-007 Qualcomm, NE-008 MediaTek | parcial | só NNAPI opcional, desligado |
| NE-010 registro de motores, NE-011 tensores, NE-021 validação de precisão | falta | cada motor cuida do seu |
| NE-012 carga sob demanda, NE-017 sessões | tem | carrega no uso e descarrega parado ou sob pressão de memória |
| NE-013 validação do modelo | parcial | tamanho e SHA-256; não analisa a estrutura |
| NE-014 quantização | parcial | usa Q4 e int8 prontos; sem comparação com o original |
| NE-015 escolha do modelo, NE-020 volta para o caminho seguro | tem | regras, modelo rápido e principal; GPU, NPU e i8mm voltam para a CPU comum |
| NE-016 prova do hardware usado, NE-018 fila, NE-022 medição | parcial | informa motor e velocidade; uma fila simples, sem prioridades |
| NE-019 tempo limite e cancelamento, NE-024 modelos seguros, NE-025 diagnóstico | tem | |

## Pilar 07, Voice Engine

| Componente | App | O que muda |
|---|---|---|
| VE-01, 03, 04, 07, 08, 10, 13, 15 a 24 | tem | captura, ganho próprio, detector de fala, fim de frase, reconhecimento local, gírias, locutor, voz local, interrupção e diagnóstico |
| VE-02 tipos de microfone | parcial | usa o microfone que o Android escolher; não oferece o do fone Bluetooth |
| VE-05 ruído | parcial | liga o supressor do aparelho sempre que existe, sem comparar; o GTCRN foi avaliado e está desligado |
| VE-06 eco | tem desde esta rodada | antes, em aparelho sem cancelamento de eco, a própria voz podia interromper a resposta |
| VE-09 parciais | tem | |
| VE-11 segunda leitura | falta | o pilar 07 mediu e não achou ganho; não vale trazer |
| VE-12 português | tem | números em [BUILD.md](../../reports/app/BUILD.md) |
| VE-14 vocabulário dos aplicativos | parcial | corrige pelo som depois de reconhecer; não orienta o reconhecedor |
| VE-25 validação independente | falta | depende de outra pessoa ou equipe |

## O que trazer, se a homologação pedir

1. Microfone do fone Bluetooth (VE-02).
2. Comparar som com e sem supressor no próprio aparelho (VE-05).
3. Nada do pilar 02: colocar um terceiro motor aumenta o APK e a memória sem função nova.
