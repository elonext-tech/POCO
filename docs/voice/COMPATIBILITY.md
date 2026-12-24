# Compatibilidade

Nenhum aparelho POCO físico foi testado neste pilar. A coluna "Uso" descreve o código; a comprovação em aparelho está pendente. O nome comercial do aparelho nunca decide nada: valem as capacidades lidas.

| Recurso do Android | Desde | Uso | Sem ele |
|---|---|---|---|
| `AudioRecord`, 16 kHz mono | todas | captura | sem captura, com o motivo |
| 48 ou 44,1 kHz com conversão própria | todas | aparelho que não abre em 16 kHz | tenta a próxima taxa |
| `AcousticEchoCanceler` | todas, se o fabricante oferecer | interromper falando | conversa em turnos |
| `NoiseSuppressor` | todas, se o fabricante oferecer | desligado até haver ganho medido | áudio original |
| Aviso de microfone silenciado | Android 10 | chamada, privacidade ou outro aplicativo | inferido por 2 s de zeros exatos |
| Voz local do `TextToSpeech` | todas, se instalada | resposta falada | resposta em texto, com o motivo |
| Bluetooth | todas | aparece na lista | abrir a rota é do aplicativo |

| Memória do aparelho | Orçamento de IA (pilar 01) | Voz |
|---|---|---|
| 2 GB | até 64 MB | nenhum reconhecedor avaliado cabe; comandos digitados |
| 3 a 4 GB | até 150 a 192 MB | depende do modelo compacto; ver `MODELS.md` |
| 6 GB ou mais | até 512 MB no perfil equilibrado | primeira etapa |
| perfis altos, a partir de 1 GB de orçamento | até 3 GB | primeira e segunda etapas |

O orçamento real muda com a memória livre, a temperatura e a bateria. Os números são limites do código, não medições em aparelho.
