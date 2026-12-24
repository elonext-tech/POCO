# Tecnologias

| Tecnologia | Licença | Uso | Situação |
|---|---|---|---|
| ONNX Runtime 1.28.0 | MIT | executa todos os modelos | incluída, versão fixa, só CPU |
| Silero VAD v6 | MIT | detectar fala | modelo fora do APK |
| Kroko português (Zipformer em tempo real) | CC-BY-SA | primeira etapa | modelo fora do APK |
| Parakeet TDT 0.6B v3 | CC-BY-4.0 | segunda etapa | modelo fora do APK; desligada por padrão |
| CAM++ | Apache-2.0 | locutor opcional | modelo fora do APK |
| `AudioRecord`, `AudioManager`, `TextToSpeech` | Android | captura, microfones e voz | APIs públicas |
| Sherpa-ONNX | Apache-2.0 | referência de paridade no computador | não incluído: o pacote Android traz o eSpeak NG (GPL-3.0) e não está no Maven |
| Whisper, whisper.cpp, Omnilingual CTC, Parakeet PT-BR | várias | comparação | medidos e não escolhidos; ver `MODELS.md` |
| FastConformer PT (NVIDIA) | CC-BY-NC | comparação | recusado: licença não comercial |
| Piper e VITS | dependem do eSpeak NG | voz neural | não incluídos: GPL-3.0 é decisão do proprietário |
| RNNoise, NS do Android | — | supressão de ruído | só o efeito do Android, desligado até haver ganho medido |

Corpora: Common Voice 22 (CC0), FLEURS (CC-BY-4.0) e DEMAND (CC-BY-4.0), só para medir. Nada deles está no repositório nem no aplicativo.
