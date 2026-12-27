# Build 0.12.0 (1200)

| | Homologação | Release |
|---|---|---|
| Pacote | `tech.elonext.ai.homologacao` | `tech.elonext.ai` |
| Assinatura | chave de depuração da máquina de build | **sem assinatura**; a chave atual está só com o proprietário |
| ABI, SDK alvo | arm64-v8a, 35 | arm64-v8a, 35 |
| Tamanho | 28.720.539 bytes | 25.425.155 bytes |
| Alinhamento de 16 KB | conferido | conferido |

Os modelos não vão no APK. Como assinar com a chave existente: [app/README.md](../../app/README.md).

## Testes de 2026-12-27, no computador

| Conjunto | Testes | Falhas | Pulados |
|---|---|---|---|
| Aplicativo | 16 | 0 | 0 |
| Núcleo do assistente | 1.001 | 0 | 19 |
| Voz do assistente e ponte ONNX | 32 | 0 | 32 |
| Contrato neural do assistente | 22 | 0 | 0 |
| Pilares 01, 03 (núcleo), 02 (núcleo), 04, 05 e 06 | 1.672 | 0 | 0 |
| **Total** | **2.743** | **0** | **51** |

Pulado não é aprovado: os 51 precisam de modelos ou de bibliotecas nativas que não estão neste computador. Lint do aplicativo, regras de segurança (6), orquestração (43) e registro passaram. Inventário de licenças em [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md): nenhuma vulnerabilidade conhecida nos 16 componentes Maven que vão no APK. As bibliotecas nativas trazidas prontas (sherpa-onnx, ONNX Runtime, llama.cpp) não entram nessa verificação.

O que foi visto no emulador e o que falta no aparelho: [docs/app/HOMOLOGACAO.md](../../docs/app/HOMOLOGACAO.md).
