# Integração

```kotlin
// Pilares anteriores, já iniciados. Vale sempre o limite mais restritivo.
val host = battery.guard(thermal.guard(ram.guard(engine)))
val instant = InstantEngine(InstantPlatform(host, apps, executor, Build.VERSION.SDK_INT))

val voice = VoiceEngineFactory.create(context, host, ram, battery, instant, catalog)

// O aplicativo pede RECORD_AUDIO antes. Sem ela, o resultado diz o motivo.
button.setOnClickListener {
    scope.launch {
        val turn = voice.engine.listen { mostrar(it) }
        when (val o = turn.outcome) {
            is VoiceOutcome.Understood -> Unit                       // feito, ou o motivo de não fazer
            is VoiceOutcome.Ambiguous -> perguntar(o.response, o.confirmation)
            is VoiceOutcome.NotRecognized -> avisar(o.response)
            is VoiceOutcome.Unavailable -> avisar(o.response)
        }
    }
}

voice.engine.confirm(token, accepted = true)   // resposta por toque
voice.engine.stopSpeaking()                    // cala a resposta
voice.engine.cancel()                          // desiste do pedido
voice.close()
```

`engine.state` e `engine.partial` alimentam a tela: ouvindo, reconhecendo, texto parcial. Cada `listen()` atende um pedido por vez; um segundo pedido simultâneo volta como recusado.

## Modelos

Nenhum modelo vai no APK e o pilar não baixa nada. O aplicativo escolhe quando buscar o arquivo e o entrega:

```kotlin
voice.store.install(model) { file -> abrir(file.source) }   // confere tamanho e SHA-256 antes de valer
voice.store.state(model)                                    // pronto, ou o que falta
voice.store.clean(catalog)                                  // remove versões antigas
```

Sem o detector Silero, um detector por energia assume e a espera por fim de fala aumenta. Sem reconhecedor, `listen()` responde que falta o modelo. Lista, tamanhos e licenças: `MODELS.md`.

## Ajustes da pessoa

- `voice.dictionary`: apelidos e jeito de falar nomes. Palavra comum, palavra de comando e nome de aplicativo são recusados.
- `voice.vocabulary`: aplicativos instalados e preferências. Nomes de pessoas só depois de `allowPeople(true)`.
- `VoiceCalibration` mede a voz e devolve um perfil; `voice.calibration = perfil` guarda no aparelho. `CalibrationProfile.DEFAULT` desfaz.
- `voice.style`: velocidade, volume e tom da resposta.
- `VoiceOptions(secondPass = TwoPassPolicy(enabled = true))` liga a segunda etapa. O padrão é desligado.

## Próximos pilares

| Pilar | Encaixe pronto | O que não existe |
|---|---|---|
| 08, palavra de ativação | `WakeWordDetector` e o nome ELONEXT no dicionário | detector, escuta contínua ou serviço |
| 17, orquestração de agentes | `VoiceOutcome` com motivo e identificador do turno | orquestrador |

## Interpretação dos diagnósticos

O relatório local informa P50, P95 e P99. Para a meta de dois segundos use `speechToActionMs` e `speechToVoiceMs`, contados desde o último quadro de voz. `finalMs` começa depois da decisão de fim de fala e exclui a espera. Informe a velocidade de reprodução e o ambiente com cada medição.

- `processCpuMs` mede a diferença do tempo de CPU do processo Android entre o planejamento e o fim do turno. Inclui outras tarefas do aplicativo. Sem relógio de CPU a medida fica ausente.
- `reservedModelBytes` soma as reservas de modelos no fim do turno. Picos de memória, RSS e consumo energético precisam de medições próprias.
- `failedAttempts` soma as repetições de captura e reconhecimento e acrescenta uma falha terminal de microfone, processamento ou síntese, quando presente.
