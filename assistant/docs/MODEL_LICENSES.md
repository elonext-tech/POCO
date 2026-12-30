# Licenças

| Componente | Licença | Observação |
|---|---|---|
| Qwen3.5 (0.8B/2B/4B/9B) | Apache-2.0 | pesos baixados pelo proprietário; não redistribuídos no APK |
| EmbeddingGemma-300M | Gemma Terms of Use | uso sujeito aos termos e à política de uso proibido do Gemma; não redistribuído |
| llama.cpp / ggml (b4db4ebf) | MIT | compilado estaticamente no elxengine |
| elxengine.cpp | derivado de elonext-tech/Javis- `native/itllm.cpp` (mesma organização) | |
| Neural Core | repositório da organização elonext-tech | cópia em `third_party/neural-core` com revisão e SHA-256 |
| SQLite (Android) | domínio público | do sistema |
| sqlite-jdbc (somente testes) | Apache-2.0 | não entra no APK |
| JUnit 5 (somente testes) | EPL-2.0 | não entra no APK |

## Voz (0.2.0)

| Componente | Licença | Onde fica | Observação |
|---|---|---|---|
| sherpa-onnx v1.13.8: API Java (`voice-sherpa/.../com/k2fsa`) e `libsherpa-onnx-jni.so` | Apache-2.0 | código e APK | `voice-sherpa/LICENSE-sherpa-onnx.txt` |
| ONNX Runtime (`libonnxruntime.so`) | MIT | APK | build do sherpa-onnx v1.13.8 |
| espeak-ng: código ligado à `libsherpa-onnx-jni.so` e dados `espeak-ng-data-pt` | **GPL-3.0-or-later** | APK (código) e download (dados) | ver o alerta abaixo |
| Silero VAD | MIT | download | |
| Parakeet TDT 0.6B v3 | CC-BY-4.0 (NVIDIA) | download | exige atribuição: exibida na tela Modelos (campo licença) |
| Whisper base | MIT (OpenAI) | download | |
| Kokoro 82M v1.0 | Apache-2.0 | download | |
| Piper pt_BR faber medium | ver MODEL_CARD do modelo | download | dados CC0, com ajuste fino a partir da voz lessac |
| Piper pt_BR cadu medium | ver MODEL_CARD do modelo | download | dados CC0, com ajuste fino a partir da voz lessac; é a voz leve dos pacotes desde a T64 |
| CAM++ (3D-Speaker) | Apache-2.0 | download | |
| Google speech_embedding/1 (`assets/wake/embed.onnx`) | Apache-2.0 | APK | conversão androiddrew/google-speech-embedding-onnx@e38c9f38, sem o cálculo do espectro, que é feito em Java; não usa os modelos do openWakeWord (CC BY-NC-SA) |
| Nomes prontos e nome gravado (`assets/wake/names.bin`) | do projeto | APK | treino em `tools/voice/wake`; vozes sintéticas Kokoro, Supertonic 3 e Piper LibriTTS-R, fala do Common Voice (CC0) e ruído DEMAND (CC-BY-4.0). A voz do Piper foi ajustada a partir da voz lessac; só o som dela foi usado |
| CED tiny int8 (sons do ambiente) | Apache-2.0 | download | sherpa-onnx, 527 classes do AudioSet |
| GTCRN (`gtcrn_simple.onnx`, supressor de ruído na fala, T64) | MIT (Xiaobin-Rong/gtcrn, © 2024 Rong Xiaobin) | ainda fora do catálogo | medido no host com o arquivo do release `speech-enhancement-models` do k2-fsa/sherpa-onnx (SHA-256 `e77603ac…b534`, 535 638 bytes); o catálogo exige URL fixada em commit (ManifestTest) e esse release não tem commit: entrada pendente de fonte oficial fixada |

**Alerta de licença**:
- A biblioteca JNI do sherpa-onnx contém o espeak-ng (há 48 referências na `.so`), que é GPL-3.0.
- Para uso pessoal e privado do proprietário, a GPL não impõe obrigações.
- Se o APK for distribuído a terceiros, é preciso cumprir a GPL-3.0 (oferecer o código-fonte correspondente) ou trocar o fonemizador.
- Isso é uma decisão do proprietário antes de qualquer distribuição. Nenhum modelo ou voz de terceiros foi clonado.

## Reconhecimento do dono pelo rosto (T64)

| Componente | Licença | Onde fica | Observação |
|---|---|---|---|
| YuNet `face_detection_yunet_2023mar.onnx` (OpenCV Zoo, `opencv/face_detection_yunet@3cc26e7f…`) | MIT (Copyright 2020 Shiqi Yu) | download (232 589 bytes) | LICENSE lido no próprio repositório |
| SFace `face_recognition_sface_2021dec_int8.onnx` (OpenCV Zoo, `opencv/face_recognition_sface@3d708243…`) | Apache-2.0 | download (9 896 933 bytes) | LICENSE lido no próprio repositório; os dados de treino do SFace (artigo arXiv 2205.12010) não foram auditados aqui |
| Synthetic Identity Faces (`willalexm/synthetic-identity-faces@ee3af7a4…`) | CC BY 4.0 | só nos testes do host, fora do repositório e do APK | pessoas sintéticas; usado pelo OwnerFaceIT |
| OpenCV 5.1 (`opencv-python-headless`, PyPI) | Apache-2.0 | só na conferência manual no host | referência do pré e pós-processamento; não entra no APK |

### Conferência das licenças da T64 (2026-12-22, coordenador)

Textos lidos por HTTPS nas revisões fixadas no catálogo:
- `opencv/face_detection_yunet@3cc26e7f1014a5ee5d74a42acee58bafc9d0a310/LICENSE`: "MIT License, Copyright (c) 2020 Shiqi Yu".
- `opencv/face_recognition_sface@3d7082438a6e4551e840c9b2bb60b71e8da4b524/LICENSE`: "Apache License, Version 2.0, January 2004".
- `datasets/wrpbr/legislacao-federal-brasileira@6ae02b5fce06b5105caf6db7f61922dffca80a4b`:
  - Cartão do conjunto: `license: odbl`.
  - Seção "Source and license": base em ODbL 1.0, com crédito a "OKF Index (https://okfindex.com/legislation)" e link. Os textos são atos oficiais, sem proteção autoral (Lei 9.610/1998, art. 8º, I e IV). Os do Normas.leg.br seguem a CC BY 4.0 dele. Os scripts de carga inicial vêm de `ctresb/leis`, sob MIT.
  - A base derivada só fica no aparelho do dono e não é publicada. Se um dia for publicada, terá de manter a ODbL.
  - A fonte não verifica a vigência das normas.

Para o SFace, os dados de treino continuam sem auditoria.

## Visão por câmera e dados de lugares (T64, segunda parte)

| Item | Licença | Onde | Observação |
|---|---|---|---|
| YOLOX tiny (`Megvii-BaseDetection/YOLOX` 0.1.1rc0) | Apache-2.0 | download | objetos do conjunto COCO |
| MediaPipe palma, mão, pessoa e postura (`opencv/opencv_zoo@48b10fa5`) | Apache-2.0 | download | gestos, presença e postura |
| Municípios brasileiros (`kelvins/municipios-brasileiros`) | MIT | no aplicativo | texto da licença em `knowledge/lugares/LICENCAS.txt` |
| Cidades do mundo (GeoNames) | CC BY 4.0 | no aplicativo | o crédito aparece como fonte em cada resposta sobre lugares |

## Objetos e "o que é isso?" (capacidades 57, 58 e 77)

| Componente | Licença | Onde fica | Observação |
|---|---|---|---|
| YOLOX tiny `yolox_tiny.onnx` (Megvii-BaseDetection/YOLOX, release `0.1.1rc0`, SHA-256 `427cc366d34e27ff7a03e2899b5e3671425c262ea2291f88bb942bc1cc70b0f7`, 20 219 662 bytes) | Apache-2.0 | download | LICENSE lido na tag `0.1.1rc0` do próprio repositório ("Apache License, Version 2.0, January 2004"); treinado no COCO train2017 |
| MobileNetV3 large `mobilenetv3_large_100_Opset17.onnx` (`onnxmodelzoo/mobilenetv3_large_100_Opset17@3324b67e0f03a32fefd3dfaf9617758670d5001c`, SHA-256 `b0b785f44a068dee4ff35bd88b114d4fd17a8bd635816f8f0ee46fa8b196c29f`, 21 919 274 bytes, conferidos com o `X-Linked-ETag` e o `X-Linked-Size` do Hugging Face) | Apache-2.0 | download opcional (pacotes pro e ultra, como o YOLOX) | licença lida no cartão do repositório (`license: apache-2.0`); exportação ONNX do ONNX Model Zoo dos pesos timm `mobilenetv3_large_100` (Apache-2.0), treinados no ImageNet-1k, cujos termos de uso das imagens valem para o conjunto, não para os pesos. Rótulos (`intelligence-core/.../vision/imagenet-classes.tsv`): lista pública das 1000 classes, com o mapa ImageNet → COCO feito à mão |
| COCO val2017, só as fotos CC BY 2.0, CC BY-SA 2.0 e "no known copyright restrictions" (anotações CC BY 4.0), via `datasets/pcuenq/coco-2017-mirror@a4cd8b69bd45a35e9a0a9c8692f3a7f4f23321fe` | por foto, conforme a coluna de licença do índice | só nos testes do host, fora do repositório e do APK | 758 fotos usadas pelo ImageClassifyIT; o índice guarda licença e endereço do Flickr de cada uma para a atribuição |
