# Arquitetura do Voice Engine

O pilar ouve um pedido, entende em português, entrega ao Instant Response e responde em voz. Tudo roda no aparelho. `voice-core` decide, em Kotlin puro; `voice-onnx` executa os modelos; `voice` lê o microfone e fala no Android.

```mermaid
flowchart TB
  subgraph android["voice (Android)"]
    MIC["Captura e microfones<br/>VE-02 a 04"]
    TTS["Voz do Android<br/>VE-21"]
    VAULT["Cofre local<br/>VE-16"]
  end
  subgraph onnx["voice-onnx (ONNX Runtime)"]
    VAD["Silero VAD<br/>VE-07"]
    FAST["Kroko, em tempo real<br/>VE-09, 10"]
    CAREFUL["Parakeet, segunda etapa<br/>VE-11"]
    SPK["CAM++, locutor<br/>VE-16"]
  end
  subgraph core["voice-core (sem Android)"]
    AUDIO["audio<br/>ganho, porta, fim de fala, eco, calibração<br/>VE-05 a 08, 17, 22"]
    ENGINE["VoiceEngine<br/>um turno por vez<br/>VE-01, 22"]
    LANG["language<br/>grafias, gírias, vocabulário, pronúncia<br/>VE-12 a 15"]
    ROUTER["VoiceCommandRouter e resultados<br/>VE-18, 19"]
    GOV["VoiceResourceGovernor e VoiceModels<br/>VE-23"]
    STORE["catálogo e modelos fora do APK<br/>VE-10"]
    TEXT["texto falado<br/>VE-20"]
    DIAG["métricas e diagnóstico<br/>VE-24"]
    AUDIO --> ENGINE
    ENGINE --> ROUTER
    LANG --> ROUTER
    GOV --> ENGINE
    STORE --> GOV
    ENGINE --> TEXT
    ENGINE --> DIAG
  end
  MIC --> AUDIO
  VAD --> AUDIO
  FAST --> ENGINE
  CAREFUL --> ENGINE
  LANG -- "frases prováveis" --> FAST
  TEXT --> TTS
  VAULT --- SPK
  P["Pilares 01, 04, 05 e 06<br/>BatteryHost"] --> GOV
  ROUTER --> IR["Pilar 03<br/>Instant Response"]
```

## Um turno

```mermaid
stateDiagram-v2
  [*] --> IDLE
  IDLE --> LISTENING: listen()
  LISTENING --> RECOGNIZING: fim de fala
  LISTENING --> IDLE: silêncio, cancelamento ou microfone perdido
  RECOGNIZING --> ACTING: texto final
  RECOGNIZING --> IDLE: falha, com motivo
  ACTING --> SPEAKING: há resposta e voz local
  ACTING --> IDLE
  SPEAKING --> LISTENING: a pessoa interrompe
  SPEAKING --> IDLE
  IDLE --> CLOSED
  LISTENING --> CLOSED
  RECOGNIZING --> CLOSED
  ACTING --> CLOSED
  SPEAKING --> CLOSED
```

## Decisões

- **Só ouve quando pedem.** `listen()` abre o microfone e o turno o fecha. Não há escuta permanente; a palavra de ativação é só um contrato para o pilar 08.
- **Captura e reconhecimento em corrotinas separadas.** Modelo lento não perde áudio nem atrasa o fim de fala. Se o aparelho não acompanha, o texto parcial é pulado; o áudio, nunca.
- **Sem fala, nenhum modelo grande.** O reconhecedor só carrega no primeiro trecho com voz.
- **Frase cortada pela perda do microfone não vira comando.** A pessoa repete.
- **Tentativas têm número fixo:** 3 de captura e 2 de reconhecimento por turno. Nada recomeça sozinho.
- **O começo da fala é guardado**, inclusive quando a pessoa interrompe a resposta.
- **Interromper falando exige cancelador de eco ligado de fato.** Sem ele, o microfone fecha antes da resposta e a interrupção é por toque.
- **A certeza do modelo tem três faixas:** age, pergunta ou recusa. A mesma dúvida não é perguntada duas vezes seguidas.
- **Quem autoriza é o Instant Response.** A voz corrige a grafia e traduz o resultado; risco, permissão e confirmação são do pilar 03.
- **A correção de grafia só age no começo de um pedido** e só com complemento conhecido: "abra o EF" vira FF; "tenho fé" fica como está.
- **Um reconhecedor na memória por vez**, reservado uma única vez no Smart RAM.
- **Sob calor crítico**, o pedido em curso termina. O próximo depende de um modelo que caiba no orçamento reduzido; sem ele, a voz diz que está indisponível, e o comando digitado continua.
- **Nenhum pilar anterior mudou.**

## Por que ONNX Runtime direto

O Sherpa-ONNX pronto para Android traz o eSpeak NG (GPL-3.0) e não é publicado no Maven. Usar só o ONNX Runtime (MIT), com os mesmos modelos, evita as duas coisas. O Sherpa-ONNX em Python ficou como referência de paridade.
