# Especificação do pilar 07

Texto do proprietário, de 24/12/2026, sem alteração. Os 100 critérios em `requirements.json` foram derivados dele, quatro por componente, e travados antes da implementação.

---

OPERAÇÃO MASTER — PILAR 07: VOICE ENGINE

REPOSITÓRIO: https://github.com/elonext-tech/POCO

BRANCH: claude/pilar-07-voice-engine

BASE: último commit válido do Pilar 06, referência 5f251207368310c62e327cb885753b046eb0f3d9.

Atue como engenheiro sênior especializado em inteligência artificial de voz, reconhecimento de fala, processamento digital de áudio, Android, Kotlin, C++, JNI e inferência offline.

1. MISSÃO

Desenvolver um motor de voz profissional para o ELONEXT POCO Universal.

O proprietário autoriza antecipar o desenvolvimento do Pilar 07, mantendo registradas as pendências anteriores.

Prioridades:

- Português brasileiro natural.
- Português informal.
- Sotaques regionais.
- Gírias.
- Abreviações.
- Comandos falados naturalmente.
- Processamento local.
- Respostas faladas rápidas.
- Economia de memória e bateria.
- Compatibilidade com toda a família POCO.

Não modifique o JARVIS antigo.

2. PRAZO E EFICIÊNCIA

Meta operacional: 45 minutos.

Janela inicial máxima: 60 minutos.

- 0–5 minutos: arquitetura e matriz.
- 5–30 minutos: implementação paralela.
- 30–45 minutos: integração e testes.
- 45–60 minutos: auditoria e correções.

Faça commits intermediários a cada etapa relevante para impedir perda de trabalho caso termine o limite de tokens.

Não deixe tudo para publicar no final.

3. AGENTES

AGENTE MASTER — Voice Architect:
Arquitetura, contratos, integração, controle de qualidade e tempo.

SUBAGENTE 01 — Audio Engineer:
Microfone, tratamento acústico, VAD, captura e áudio Android.

SUBAGENTE 02 — Speech AI Engineer:
Modelos ASR, reconhecimento offline, normalização, sotaques e TTS.

SUBAGENTE 03 — Quality Engineer:
Testes independentes, corpus de avaliação, latência, memória e auditoria.

Máximo de três subagentes simultâneos.

4. SKILLS

Utilize as ferramentas disponíveis e relevantes:

- Serena.
- Context7.
- GitHub.
- Orquestrador Skills.
- Método Engenheiro.
- Depurador Causa Raiz.
- Economia Tokens.
- Desempenho Turbo.
- Entrega Rápida.
- Modo Turbo.
- Feature Dev.
- Refatorar Seguro.
- Code Simplifier.
- PR Review Toolkit.
- Segurança Auditor.
- Claude Security.
- APK Android Build.
- Git Fluxo.
- Documentação Changelog.
- Gráficos Dashboard.

Não instale plugins redundantes.

5. OS 25 COMPONENTES OBRIGATÓRIOS

VE-01 — Voice Engine Core

Crie o núcleo central responsável por captura, reconhecimento, normalização, encaminhamento, resposta e gerenciamento do ciclo de vida.

Utilize contratos independentes do Android.

VE-02 — Audio Hardware Detection

Detecte capacidades reais do microfone, formatos suportados, canais, taxas de amostragem e dispositivos de áudio disponíveis.

Trate microfone interno, Bluetooth e acessórios compatíveis.

VE-03 — Native Microphone Engine

Implemente captura eficiente com AudioRecord.

Gerencie permissões, inicialização, interrupções, cancelamentos e liberação.

Evite gravações simultâneas conflitantes.

VE-04 — Adaptive Audio Gain

Adapte o ganho dentro dos mecanismos suportados.

Melhore a captação de fala baixa ou distante, evitando saturação e amplificação excessiva de ruído.

Não declare alcance físico sem medições.

VE-05 — Noise Suppression

Avalie supressores de ruído disponíveis.

Compare áudio original e tratado utilizando reconhecimento real.

Se o supressor piorar a transcrição, desative-o automaticamente ou mantenha-o opcional.

VE-06 — Acoustic Echo Cancellation

Implemente cancelamento de eco quando suportado.

Impeça que o ELONEXT interprete sua própria resposta como um novo comando.

Utilize fallback seguro quando o hardware não suportar cancelamento.

VE-07 — Voice Activity Detection

Integre Silero VAD ou alternativa comprovadamente mais eficiente.

Diferencie fala, silêncio e ruído.

Não execute reconhecimento pesado durante silêncio desnecessariamente.

VE-08 — Intelligent End-of-Speech

Detecte corretamente quando o usuário terminou de falar.

Não interrompa frases por pequenas pausas.

Teste hesitações, respirações e frases interrompidas temporariamente.

VE-09 — Streaming ASR

Implemente reconhecimento de voz incremental.

Produza resultados parciais e finais.

Evite aguardar gravações longas para começar a interpretar.

VE-10 — Offline Speech Recognition

Selecione o melhor modelo disponível após comparação real para português brasileiro.

Avalie Sherpa-ONNX, Whisper.cpp e outras alternativas compatíveis.

O reconhecimento principal não poderá depender de internet.

VE-11 — Two-Pass Recognition

Implemente duas etapas quando houver benefício comprovado.

Primeira etapa: reconhecimento rápido.

Segunda etapa: correção de frases difíceis.

Não execute dois modelos grandes em todos os comandos.

VE-12 — Portuguese Intelligence

Otimize:

- Português brasileiro.
- Sotaques.
- Pronúncias informais.
- Variações regionais.
- Fala rápida.
- Fala lenta.
- Erros comuns de transcrição.

Meça a qualidade com gravações independentes.

VE-13 — Slang & Abbreviation Engine

Reconheça expressões como:

- Zap.
- Whats.
- WhatsApp.
- FF.
- Efe efe.
- Free Fire.
- Insta.
- Tiktok.
- Cê.
- Tá.
- Tô.
- Pra.
- Bora.

Não dependa exclusivamente do vocabulário original do modelo.

A normalização deverá preservar o sentido e identificar ambiguidades.

VE-14 — Contextual Vocabulary

Crie um vocabulário contextual para:

- Aplicativos instalados.
- Jogos.
- Comandos locais.
- Nomes autorizados.
- Abreviações.
- Preferências do proprietário.

Não acesse contatos ou informações sensíveis sem autorização.

VE-15 — Custom Pronunciation Dictionary

Permita variações fonéticas e aliases.

Inclua suporte configurável para ELONEXT, IT e outros nomes escolhidos pelo proprietário.

Prepare a interface de palavra de ativação para o Pilar 08, sem implementar escuta permanente agora.

VE-16 — Speaker Recognition

Implemente identificação opcional de locutor com consentimento.

Permita cadastro, comparação, atualização e exclusão do perfil vocal.

Armazene representações biométricas localmente e protegidas.

Não utilize reconhecimento vocal como única autenticação para operações sensíveis.

VE-17 — Voice Calibration

Prepare calibração individual para:

- Timbre.
- Volume.
- Ritmo.
- Pronúncia.
- Sensibilidade.
- Nível de ruído.

Não confunda calibração com treinamento garantido de um modelo.

VE-18 — Instant Command Router

Integre diretamente o Instant Response.

Exemplos obrigatórios:

- Abre o Zap.
- Abre o FF.
- Abre o WhatsApp.
- Abre o Free Fire.
- Abaixa o volume.
- Aumenta o volume.
- Que horas são?
- Liga a lanterna.
- Desliga a lanterna.

Execute somente ações suportadas, autorizadas e seguras.

Não carregue um modelo grande quando um comando local puder ser resolvido diretamente.

VE-19 — Confidence & Ambiguity Management

Diferencie:

- Comando entendido.
- Comando ambíguo.
- Comando não reconhecido.
- Recurso indisponível.

Não descarte erros silenciosamente.

Evite pedir confirmação repetidamente para comandos simples e inofensivos.

VE-20 — Offline Text-to-Speech

Implemente respostas faladas locais.

Avalie Sherpa-ONNX TTS, Piper, VITS e Android TextToSpeech com voz instalada que não exija rede.

Verifique as licenças do motor e de cada modelo.

VE-21 — Natural Speech Output

Melhore a pronúncia de:

- Nomes.
- Siglas.
- Números.
- Horários.
- Datas.
- Valores.
- Expressões brasileiras.

Implemente controle de velocidade, volume e entonação quando suportado.

VE-22 — Conversation Interruption

Permita que o usuário interrompa uma resposta falada.

Gerencie cancelamento do TTS, transição para reconhecimento e prevenção de eco.

Teste conversação em turnos e prepare duplex apenas onde houver suporte.

VE-23 — Voice Resource Governor

Integre:

- POCO Engine.
- Neural Engine.
- Thermal Control.
- Smart RAM.
- Battery Intelligence.

Controle modelos, buffers, threads, duração e concorrência.

Não mantenha todos os modelos de reconhecimento e síntese carregados simultaneamente.

VE-24 — Voice Benchmark & Diagnostics

Meça:

- WER.
- CER.
- Precisão dos comandos.
- Falsas aceitações.
- Falsas rejeições.
- Latência parcial e final.
- Tempo até início da resposta.
- RAM.
- Processamento.
- Taxa de falhas.
- Impacto do ruído.

Utilize gravações reais e autorizadas de avaliação.

Separe resultados de computador, emulador e POCO físico.

VE-25 — Independent Voice Validation

Audite independentemente os 24 componentes anteriores.

Utilize pelo menos um modelo real nas verificações de reconhecimento.

Não aprove qualidade de voz exclusivamente com reconhecedores falsos ou mocks.

Mocks são permitidos apenas para testar contratos e lógica.

6. PREVENÇÃO DOS ERROS DO ANTIGO JARVIS

Não repita:

- FF sendo descartado porque o modelo desconhece a palavra efe.
- WhatsApp não abrindo por falha de interpretação.
- Microfone travando.
- Reconhecimento funcionando apenas perto do aparelho.
- Respostas faladas desativadas inesperadamente.
- Frases cortadas por pausas.
- Supressor de ruído piorando a transcrição.
- TTS sendo reconhecido como novo comando.
- Modelos consumindo RAM excessiva.
- Falhas ocultadas por testes simulados.
- Reinícios infinitos de reconhecimento.

Crie testes de regressão específicos para cada problema.

7. TESTES REAIS DE VOZ

Utilize corpus com licença compatível, gravações autorizadas e conjuntos independentes.

Inclua:

- Diferentes sotaques brasileiros.
- Fala masculina e feminina.
- Diversas velocidades.
- Fala baixa.
- Ruído ambiental.
- Gírias.
- Siglas.
- Silêncio.
- Pausas.
- Frases longas.
- Aplicativos e jogos.
- Comandos negativos e ambíguos.
- Interrupção de fala.

Separe o conjunto utilizado para ajustes do conjunto final de avaliação.

Não altere o conjunto final para melhorar artificialmente os resultados.

Gravações sintéticas, quando disponíveis e autorizadas, não substituem testes com vozes humanas reais.

8. METAS DE QUALIDADE

Metas pretendidas:

- Precisão de comandos simples: pelo menos 98% no conjunto independente definido.
- Meta de execução de comandos simples: até 2 segundos após o usuário terminar de falar, medida ponta a ponta.
- Nenhum vazamento conhecido de recursos.
- Nenhum crash conhecido introduzido.
- Reconhecimento offline com modelos locais disponíveis.
- Nenhuma gravação enviada para servidores sem autorização.
- Nenhuma regressão conhecida nos pilares anteriores.

Meça P50, P95 e P99.

Não apresente metas como resultados alcançados.

Não garanta funcionamento idêntico em todos os aparelhos sem homologação física.

9. MATRIZ DE ENGENHARIA

Crie e congele:

- 25 componentes.
- 100 critérios técnicos.
- 10 portões gerais.

Utilize quatro critérios verificáveis por componente.

Preserve a correspondência exata com os 25 componentes deste prompt. Não substitua funcionalidades ou nomes sem registrar a equivalência e solicitar autorização.

10. REFERÊNCIAS

https://github.com/k2-fsa/sherpa-onnx

https://github.com/ggml-org/whisper.cpp

https://github.com/snakers4/silero-vad

https://github.com/microsoft/onnxruntime

https://github.com/rhasspy/piper

https://webrtc.googlesource.com/src/

https://developer.android.com/reference/android/media/AudioRecord

https://developer.android.com/reference/android/speech/SpeechRecognizer

https://developer.android.com/develop/background-work/services/fgs/service-types

Verifique manutenção, licença, integridade, compatibilidade e desempenho antes de adotar dependências.

11. APK LEVE

Não coloque todos os modelos dentro do APK principal.

Crie catálogo modular de modelos com:

- Download opcional.
- Versão.
- Tamanho.
- SHA-256.
- Licença.
- Compatibilidade.
- Requisitos de memória.
- Instalação atômica.
- Remoção.
- Verificação de integridade.

Após instalação dos recursos locais, o reconhecimento offline deverá funcionar sem internet.

Quando um modelo não estiver instalado, informe a limitação claramente.

12. REGISTRADOR

Atualize pelo CLI de orquestração:

- Matriz de critérios.
- Dashboard.
- Registro de agentes.
- Arquitetura Mermaid.
- Relatório de testes.
- Relatório de modelos.
- Relatório de desempenho.
- Registro de segurança.
- Registro de bugs.
- HANDOFF.md.
- ROADMAP.md.
- CHANGELOG.md.

Faça commits intermediários e envie ao GitHub o progresso comprovado.

13. ENTREGA

Corrija todos os defeitos encontrados no escopo.

Execute todas as validações possíveis no ambiente atual.

Deixe a homologação física para posteriormente.

Não gere APK comercial.

Não assine APK.

Não faça merge automático.

Não inicie o Pilar 08 sem autorização.

Entregue somente com evidências verificáveis, registrando quaisquer bloqueios restantes.

Comece imediatamente.
