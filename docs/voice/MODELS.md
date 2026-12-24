# Modelos e motores de voz

Medidas feitas em computador x86 de 4 núcleos, 2 threads, com outras tarefas rodando ao mesmo tempo. **Não são desempenho de POCO.** Voz humana: FLEURS pt_br, divisão de desenvolvimento (CC-BY-4.0). O conjunto de teste não foi usado aqui. Memória e tempos desta página saíram do ONNX Runtime 1.32.0, antes da troca para a 1.28.0; os textos reconhecidos foram conferidos de novo na versão nova.

## Escolhidos

| Papel | Modelo e versão | Licença | Disco | Memória própria em uso | Resultado medido |
|---|---|---|---|---|---|
| Detector de voz | Silero VAD 6.2.1 | MIT | 2,3 MB | 11 MB | igual ao onnxruntime de referência (diferença até 0,000005) |
| Reconhecedor rápido | Kroko PT Community 64-L Streaming 001 | CC-BY-SA, veja a ressalva | 156 MB | 238 MB | WER 4,57% com feixe 4 e 4,73% guloso, 30 frases |
| Segunda etapa (desligada) | Parakeet TDT 0.6B v3 int8 | CC-BY-4.0 | 672 MB | 985 MB | WER 3,31%, 30 frases |
| Voz da pessoa | CAM++ zh-en common advanced | Apache-2.0, veja a ressalva | 28 MB | 99 MB | vetor igual ao do sherpa-onnx (cosseno 1,000000) |
| Voz neural | Supertonic 3 int8 | OpenRAIL-M (pesos), MIT (código) | 145 MB | 257 MB | WER da volta 0,00% em texto comum (56 palavras) e 1,22% em números, datas e valores (82 palavras) |

Tamanho, SHA-256 e endereço com versão fixa de cada arquivo estão em `VoiceModelCatalog`. Nenhum modelo vai no repositório nem no APK.

## Ressalvas de licença e procedência

- **Kroko.** Os quatro arquivos usados são trechos idênticos, byte a byte, do pacote oficial `Banafo/Kroko-ASR` (revisão `d45212a`, SHA-256 do pacote `36c4a92f25c9243cbd8f007cfc624b09986debf2919a1e397891e62e063d0e61`). O README oficial declara os modelos comunitários como CC-BY-SA, sem número de versão; o arquivo `LICENSE` do mesmo repositório está **vazio** e o cartão diz `license: other`. Antes de uso comercial, peça confirmação por escrito à Banafo. CC-BY-SA exige crédito e a mesma licença para versões modificadas do modelo.
- **Supertonic 3.** A OpenRAIL-M permite uso comercial, com restrições de uso que precisam ser repassadas a quem recebe o modelo (Anexo A da licença). O aplicativo tem de incluí-las nos termos. A cópia int8 vem do projeto sherpa-onnx e traz só a licença MIT do código; vale a licença dos pesos originais.
- **CAM++.** O código do 3D-Speaker é Apache-2.0. A página do modelo no ModelScope não pôde ser aberta neste ambiente, então a licença dos pesos **não foi conferida na fonte**.
- **Parakeet v3.** CC-BY-4.0 na página da NVIDIA; a conversão int8 é do projeto k2-fsa e declara a mesma licença.

## Motores de inferência

| Motor | Licença | Decisão |
|---|---|---|
| ONNX Runtime 1.28.0 | MIT | usado direto. As versões Android 1.30.0, 1.31.1 e 1.32.0 acrescentam permissão de internet e um provedor que inicia o envio de estatísticas à Microsoft, e por isso foram recusadas. O manifesto da 1.28.0 foi conferido e não traz nenhum dos dois; `MergedManifestTest` impede a volta. O código ainda chama `setTelemetry(false)`. |
| sherpa-onnx | Apache-2.0 | referência de paridade nos testes. O pacote pronto para Android traz espeak-ng, GPL-3.0 |

## Vozes avaliadas

| Voz | Licença do motor | Licença do modelo | Resultado |
|---|---|---|---|
| Supertonic 3 pelo ONNX Runtime | MIT | OpenRAIL-M | escolhida; não depende de espeak-ng |
| Sherpa-ONNX TTS | Apache-2.0, com espeak-ng GPL-3.0 no pacote Android | conforme a voz | recusado o pacote pronto; mesma rede Supertonic roda sem ele |
| Piper, voz `pt_BR-faber-medium` | GPL-3.0 (espeak-ng) | CC0 (dados da voz) | recusado pela licença do motor. Qualidade **não medida**: sem espeak-ng ele não transforma texto em fonemas |
| VITS (família do Piper) | conforme a implementação | conforme a voz | em português, a voz disponível é a do Piper e depende de espeak-ng |
| Android TextToSpeech | motor instalado no aparelho | do fabricante do motor | usado quando há voz pt-BR instalada que funciona sem rede; qualidade depende do aparelho e só pode ser medida nele |

## Fora por licença

`nvidia/stt_pt_fastconformer_hybrid_large_pc` é CC-BY-NC-4.0 e proíbe uso comercial.

## Segunda etapa: por que fica desligada

Medida em 60 frases, com o Parakeet relendo só o que o Kroko entendeu com certeza baixa.

| Som | Corte de certeza | Relidas | WER nas relidas, antes e depois |
|---|---|---|---|
| Limpo | 0,85 | 0 de 60 | sem caso |
| Limpo | 0,90 | 1 de 60 | 23,53% e 23,53% |
| Limpo | 0,95 | 6 de 60 | 21,38% e 21,38% |
| Limpo | todas | 60 de 60 | 7,33% e 5,48% |
| Outra voz ao fundo, 8 dB | 0,95 | 12 de 60 | 38,68% e 75,96% |
| Outra voz ao fundo, 8 dB | todas | 60 de 60 | 17,63% e 30,96% |

Reler por certeza baixa não rendeu nada no som limpo e piorou com outra voz ao fundo, ao custo de cerca de 1 GB de memória e 1,5 a 2,2 s por frase. `TwoPassPolicy.enabled` é falso por padrão.

## Kroko em aparelhos de 3 a 4 GB

O codificador distribuído **já é int8** (344 multiplicações inteiras); quantizar de novo não reduz nada: o arquivo ficou com 155 MB. O que reduz memória própria é separar os pesos do arquivo e não os reorganizar na carga:

| Forma | Memória própria | Mapeada do disco |
|---|---|---|
| Arquivo original | 238 MB | 10 MB |
| Arquivo original, `compact` | 225 MB | 10 MB |
| Pesos separados, `compact` | **78 MB** | 158 MB |

A memória mapeada é limpa: o Android pode recolhê-la e relê-la do disco, com perda de velocidade se isso acontecer. Em medida isolada, cada bloco de 1,28 s levou cerca de 70 ms, contra 54 ms do original. Para gerar: `voice-onnx/tools/kroko_mapeado.py`. Resultado: `encoder.onnx` com 2.378.078 bytes (SHA-256 `866ada43587530aa2b08be55b24045306204d85a7596df0f8cf36d58b62277a5`) e `encoder.weights` com 152.554.624 bytes (SHA-256 `627e4cacd3e2d731e54b51efa8d3cafcbbc85b2a538a30f7e8def17a82a259d1`). É obra derivada e segue a CC-BY-SA. Não está no catálogo porque ainda não há onde baixá-la.

## Limites conhecidos

- O Kroko trabalha em blocos de 1,28 s: o texto parcial muda nesse passo.
- Preferência por frases: de 1,5 a 3 por pedaço ajuda; o código limita a 4, porque com 5 o modelo já trocou palavras e com 8 passou a inventar as frases preferidas.
- "FF" falado por voz sintética saiu ora "FF", ora "EFF", "IFF", "EF" ou "Fiff". A preferência corrigiu parte dos casos; o vocabulário de comandos precisa aceitar essas grafias como apelido.
- O ONNX Runtime retém memória nas primeiras cargas e depois estabiliza. No Android isso não foi medido.
