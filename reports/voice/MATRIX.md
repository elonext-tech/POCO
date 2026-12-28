# Pilar 07 — matriz de testes locais

Cada coluna numerada corresponde ao sufixo do critério. T indica teste local aprovado, P requer aparelho, M requer medição ou licença externa e R aguarda evidência ou revisão. Nenhum estado equivale a aprovação independente.

| Componente | 1 | 2 | 3 | 4 | Evidência local |
|---|---|---|---|---|---|
| VE-01 Voice Engine Core | T | T | T | T | VoiceEngine JarvisRegression |
| VE-02 Audio Hardware Detection | T | T | T | P | AudioDevicesCapture |
| VE-03 Native Microphone Engine | T | T | T | P | AndroidMicrophoneCapture SelectedMicrophone |
| VE-04 Adaptive Audio Gain | T | T | M | P | GainAndResampler |
| VE-05 Noise Suppression | T | M | T | T | SuppressorAndCalibration AndroidMicrophoneCapture |
| VE-06 Acoustic Echo Cancellation | T | M | T | P | EchoAndInterruption VoiceEngine |
| VE-07 Voice Activity Detection | M | M | T | T | DetectionAndTurn VoiceEngine |
| VE-08 Intelligent End-of-Speech | T | T | M | T | DetectionAndTurn |
| VE-09 Streaming ASR | T | T | T | M | VoiceEngine Search |
| VE-10 Offline Speech Recognition | M | M | R | T | VoiceEngine VoiceModelStore |
| VE-11 Two-Pass Recognition | T | M | T | T | TwoPassRecognition VoicePlanner |
| VE-12 Portuguese Intelligence | T | M | M | T | SpokenLanguage VoiceCommandRouter |
| VE-13 Slang & Abbreviation Engine | T | T | T | T | SlangEngine VoiceCommandRouter |
| VE-14 Contextual Vocabulary | T | M | T | T | Dictionary |
| VE-15 Custom Pronunciation Dictionary | T | T | T | T | Dictionary voice-policy |
| VE-16 Speaker Recognition | T | M | T | T | SpeakerProfiles KeystoreVault |
| VE-17 Voice Calibration | T | T | T | T | SuppressorAndCalibration |
| VE-18 Instant Command Router | T | T | T | M | VoiceCommandRouter |
| VE-19 Confidence & Ambiguity Management | T | T | T | M | VoiceCommandRouter VoiceEngine |
| VE-20 Offline Text-to-Speech | T | M | M | T | AndroidLocalVoice VoiceEngine |
| VE-21 Natural Speech Output | T | T | R | M | SpokenText |
| VE-22 Conversation Interruption | T | T | T | P | EchoAndInterruption VoiceEngine |
| VE-23 Voice Resource Governor | T | T | T | P | VoicePlanner PillarIntegration |
| VE-24 Voice Benchmark & Diagnostics | T | T | T | P | VoiceMetrics VoiceDiagnostics |
| VE-25 Independent Voice Validation | R | T | R | M | voice-corpus |

## Portões gerais

- VG-001 — Faltam medições finais e testes de áudio humano.
- VG-002 — Testes instrumentados não executados.
- VG-003 — Licenças e auditoria de dependências pendentes.
- VG-004 — Faltam precisão final e latência em tempo real.
- VG-005 — Regressão parcial.
- VG-006 — Revisão de segurança completa pendente.
- VG-007 — Auditoria independente completa pendente.
- VG-008 — Documentos incompletos.
- VG-009 — Homologação física adiada.
- VG-010 — Depende da aprovação dos seis pilares.
