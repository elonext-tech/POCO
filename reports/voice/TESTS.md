# Validação local do Voice Engine

Branch `claude/pilar-07-voice-engine`, base de continuidade `5a7f5ac`. Linux x86_64, JDK 21, Gradle 9.9.4, Android SDK 37.0. A [matriz](MATRIX.md) distingue a cobertura local da homologação.

| Execução | Passaram | Falharam | Pulados |
|---|---:|---:|---:|
| Núcleo de voz | 145 | 0 | 2 |
| ONNX e roteamento de texto | 8 | 0 | 0 |
| Silero VAD 6.2.1, modelo real | 1 | 0 | 0 |
| Android de voz no host | 66 | 0 | 0 |
| Python de voz | 40 | 1 | 0 |
| Políticas do projeto | 18 | 0 | 0 |
| JVM e Android dos pilares 01 a 06 no host | 1.728 | 0 | 0 |

Os 14 testes de corpus estão incluídos na linha Python. Os comandos completos e as classes JUnit estão no registro. O AAR foi gerado. Lint de release terminou com 12 avisos e nenhum erro. Os módulos JVM tratados como bibliotecas externas ficaram fora da análise Android.

## Reconhecimento e roteamento

Os números de áudio anteriores continuam em [benchmark](benchmark/). Para os comandos de ajuste foram 32/33 e para as variantes 210/231. A execução anterior usou reprodução acelerada. Não comprova o limite de dois segundos.

O teste `VoiceEvaluationTest.replayTuningTranscripts` reaplicou o roteador às transcrições principais e à confiança já registradas. Acertou 33/33, com zero acionamentos em 131 não comandos, e 214/231 variantes, com 17 recusas. Não reproduz áudio, hipóteses alternativas ou latência. Nenhuma regra foi ajustada pelo conjunto final.

Silero processou silêncio e reiniciou o estado. Faltam os áudios para os dois testes de HumanVoiceAudioTest. O teste Python `test_tuning_and_final_lists_were_both_measured` falhou pela ausência de resultados de comandos-final e final. As listas e hashes foram preservados. A validação independente com áudio, sotaques, eco e pausas continua aberta.

## Limites de regressão e segurança

Os testes locais exercitaram políticas adaptativas, interrupção e descarte de modelos. Não mediram inferência neural em POCO C, M, X ou F, bateria ou desempenho físico. Não houve instrumentação em emulador ou aparelho. Os três bloqueios externos estão no HANDOFF.

Separadamente, na preparação do ambiente sobre a main, o teste nativo teve 16 aprovações e 7 falhas. Cinco execuções ARM de 32 bits pararam em uma chamada de sistema não permitida, o perfil Neoverse V1 divergiu na máscara de recursos e o Vulkan não encontrou driver. Não há comprovação de regressão nativa nesta branch. Esses resultados ficam fora do total da tabela.

A auditoria de dependências não conseguiu acessar o espelho Maven e a base OSV. Os relatórios de dependências existentes não foram renovados. Consulte [segurança](../../docs/voice/SECURITY.md) antes de distribuir modelos.
