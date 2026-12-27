# Relatório de limitações (2026-12-20, revisão fe8f228 em diante)

Este relatório diz o que **não** está provado. A fonte de cada item é `TASKS.md` e `CAPABILITY_MATRIX.md`. A matriz é recontada pelo `scripts/matrix-sync.py`: 84 validadas no host, 1 validada em emulação, 11 integradas, 14 implementadas, 27 parciais, 12 pendentes, 1 opcional, **0 homologadas fisicamente**.

## 1. Nada foi medido no POCO X8 Pro
Todos os números vêm de um host x86-64 ou do qemu-aarch64. Ainda não foram medidos no aparelho: RAM/PSS, tok/s, latência, temperatura, bateria, FPS no Free Fire, voz a 0,3 m / 1 m / 2 m, sessões de 30 min a 24 h, recuperação de falhas, o serviço Binder entre dois processos, o Keystore e o apagamento total. O roteiro está em `HOMOLOGACAO.md`.

## 2. Assinatura
- O APK release com a chave definitiva (`83d622d4…79a5`) só sai numa máquina que tenha o `keystore.properties` do proprietário.
- As sessões em nuvem compilam só o debug, com a chave de debug do contêiner, que não serve para instalar por cima da versão oficial.
- Não há GitHub Release: a API responde 403.

## 3. Inteligência e avaliação
- **Conjuntos cegos de terceiros ausentes:** memória, raciocínio, chamadas de ferramentas, RAG e aprendizado. O limiar de memória (0,50) foi escolhido no conjunto atual.
- **RAG:** a meta de precisão ≥ 95 % não foi atingida (0,935 na validação cruzada, com BGE-m3). A conferência da resposta contra a evidência está pendente.
- **Aprendizado:** `feedback_positive` acertou 0 de 2 no cego, e o canário recusa por engano frases de uma palavra ("salve"). O LLM **não** é treinado; o que muda são a memória, os exemplos e o classificador incremental.
- **Speculative decoding:** está desligado por padrão. Houve regressão em conversa (cerca de 4 %) e em reescrita (11 a 18 %) no host (ADR-032).

## 4. Voz
- O ASR é por turno, sem streaming de verdade em pt-BR (ADR-029).
- A supressão de ruído e o cancelamento de eco vêm da plataforma e não foram medidos.
- O full-duplex é parcial.
- A verificação de locutor tem FRR medido, mas não FAR, e nunca é autenticação.

## 5. Visão e documentos
- Não há medição com fotos reais rotuladas.
- O binário ARM64 com mtmd não foi executado em emulação nem no aparelho.
- Não há extração estruturada de tabelas.
- Não há conjunto rotulado de documentos reais.

## 6. Interface, plugins e ponte
- O núcleo visual (§17) e as telas novas compilam e passam no lint, mas não foram vistos em aparelho nem em emulador (não há KVM na nuvem).
- Não houve revisão com TalkBack, e não há modo claro.
- Plugins (§16): só declarativos, sem assinatura de autor (ADR-036).
- Neural Bridge revisão 2 (§18): a lógica foi testada no JVM; o Binder real não foi exercido.
- SharedMemory não é usado.

## 6b. Comandos do aparelho e roteamento (0.3.0)
- Os comandos são poucos e exatos (abrir app, pesquisa, alarme, timer, discador); contatos por nome não são resolvidos.
- "Pedi ao Android" significa que o sistema aceitou o pedido; o resultado final aparece no app do sistema. Pela voz com o ELONEXT em segundo plano, o Android 10+ e o HyperOS podem impedir a abertura (item 5.19).
- Os limites do roteamento leve × avançado são iniciais (ADR-040), sem medição no aparelho.

## 6c. 0.4.0
- A identidade e a taxonomia foram validadas no host com frases escritas por nós. Os 5 casos do aparelho foram reconstruídos, porque os textos exatos não chegaram.
- O ZIM de 6,6 GB não foi lido nem convertido aqui. O HTML real do mwoffliner pode ter estruturas que a conversão não trata. O tempo de construção e o tamanho final (≈ 3,5 GB, extrapolado do pacote 2023 de 3019 MB) são estimativas.
- O SHA-256 da Wikipédia 2026 é confiado aos arquivos de soma oficiais da Kiwix na primeira instalação, e depois fica fixado no aparelho.
- A reserva de RAM nova ainda precisa de medição no POCO.
- A proposta JARVIS é só documento.

## 6d. 0.5.0 (redesenho)
- Nenhuma tela do redesenho foi vista rodando: não há emulador nesta nuvem (sem /dev/kvm) nem aparelho. Cores, contraste, estados e o shader foram verificados no host; o layout real, o TalkBack e o tema claro precisam da sessão 8.
- O shader foi validado no SwiftShader (CPU). A Adreno do POCO pode diferir em precisão; se o OpenGL ES 3 falhar, o app cai para quadros em software e avisa no Diagnóstico.
- O pulso da voz própria segue o RMS do bloco escrito no `AudioTrack`, que fica até cerca de 200 ms à frente do som (tamanho do buffer). A voz do sistema não informa nível, então não há pulso.
- Executando só mostra progresso de downloads de modelos. Planos e ferramentas não informam fração e, por isso, não mostram porcentagem.
- Trocar o tema ou ligar e desligar o planeta recria a tela, e as mensagens da conversa visíveis somem da tela (o histórico salvo não muda).
- As imagens de referência mandadas por links do chatgpt.com não foram abertas: o domínio não está liberado na rede desta sessão.

## 6e. 0.6.0
- Nada da 0.6.0 foi visto rodando no aparelho; a sessão 9 está pendente.
- A conversa por voz continua half-duplex: o app não ouve enquanto fala. Não há full-duplex nem cancelamento de eco próprio.
- A memória contextual reconhece padrões fixos em português; frases fora deles não viram memória (preferimos perder um fato a guardar um errado).
- As seis perguntas de ciência foram testadas num ZIM pequeno escrito para o teste, não no ZIM real de 6,6 GB.
- Tarefas de agente mostram progresso por passos concluídos; um passo longo não informa fração.
- O impacto no Free Fire não foi medido.

## 7. Segurança
- O banco SQLite não é cifrado pelo app: depende da criptografia do Android (FBE). Adotar o SQLCipher depende de decisão do proprietário (ADR-035).
- O KDF da exportação é o PBKDF2 (600 mil iterações), porque Argon2id exigiria uma biblioteca nova.
- O teste de penetração da ponte no aparelho está pendente.

## 8. Recursos e segundo plano
- O Android e o HyperOS podem encerrar o app ou o serviço de escuta; o app não promete funcionamento permanente com a tela desligada.
- A meta de menos de 5 % de impacto no FPS do Free Fire depende de validação física.
- GPU e NPU não são usadas: não há benefício medido.

## 9. JARVIS
Nenhuma alteração foi feita no JARVIS (`Javis-`). A integração só começa depois da homologação, com flag desligada por padrão e o fluxo atual como fallback.
