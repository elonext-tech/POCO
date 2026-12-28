# Planejamento

| Frente | Agente | Componentes |
|---|---|---|
| Arquitetura, contratos, núcleo, linguagem, roteador, governador e integração | poco-master (Voice Architect) | VE-01, VE-12 a VE-15, VE-18, VE-19, VE-23 |
| Microfone, tratamento acústico, VAD, fim de fala, eco e interrupção | mobile-engineer (Audio Engineer) | VE-02 a VE-08, VE-17, VE-22 |
| Modelos, reconhecimento, segunda etapa, locutor e síntese | software-engineer (Speech AI Engineer) | VE-09 a VE-11, VE-16, VE-20, VE-21 |
| Corpus, medições, regressões do JARVIS e auditoria | quality-auditor (Quality Engineer) | VE-24, VE-25, portões |

No máximo três subagentes. Ordem: critérios travados; contratos; frentes em paralelo; integração; medição com modelo real; auditoria; correções; registro.

## Decisões registradas

- **Motor de inferência:** ONNX Runtime do Maven Central (MIT), chamado de Kotlin, em vez do pacote pronto do Sherpa-ONNX. O pacote pronto inclui o espeak-ng, sob GPL-3.0, e não é publicado no Maven. O Sherpa-ONNX e o Whisper.cpp entram na comparação e servem de referência para conferir o motor daqui.
- **FastConformer pt da NVIDIA:** fora da escolha, porque a licença CC-BY-NC proíbe uso comercial.
- **Piper e VITS:** a pronúncia depende do espeak-ng (GPL-3.0). Só entram com decisão do proprietário.
- **Modelos:** nenhum vai no APK. O catálogo instala arquivos entregues pelo aplicativo, e o módulo não declara permissão de internet.
