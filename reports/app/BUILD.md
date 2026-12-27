# Build 0.13.0 (1300)

| | Homologação | Release |
|---|---|---|
| Pacote | `tech.elonext.ai.homologacao` | `tech.elonext.ai` |
| Assinatura | chave de depuração da máquina de build | **sem assinatura**; a chave atual está só com o proprietário |
| ABI, SDK alvo | arm64-v8a, 35 | arm64-v8a, 35 |
| Tamanho | 29.185.447 bytes | 25.458.995 bytes |
| Alinhamento de 16 KB | conferido | conferido |
| SHA-256 | `b96d1715b8aead0b712be38953992283d0e807e918382f72e81a9a41dd79a8b0` | `ec4e6486637c48323b0e627248cfd658be534bd92864e65680c347a21f7f0ca9` |

Os modelos não vão no APK. Como assinar com a chave existente: [app/README.md](../../app/README.md).

## Testes de 2026-12-27, no computador

| Conjunto | Testes | Falhas | Pulados |
|---|---|---|---|
| Aplicativo | 28 | 0 | 0 |
| Núcleo do assistente | 1.020 | 0 | 19 |
| Voz do assistente e ponte ONNX | 32 | 0 | 32 |
| Contrato neural do assistente | 22 | 0 | 0 |
| **Total da 0.13.0** | **1.102** | **0** | **51** |

Os 1.672 testes dos pilares 01 a 06 passaram na 0.12.0 e não foram repetidos: o código deles não mudou.

Pulado não é aprovado: os 51 precisam de modelos ou de bibliotecas nativas que não estão neste computador. Lint do aplicativo, regras do repositório (25), orquestração (43) e registro passaram. Inventário de licenças em [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md): nenhuma vulnerabilidade conhecida nos 16 componentes Maven que vão no APK. As bibliotecas nativas trazidas prontas (sherpa-onnx, ONNX Runtime, llama.cpp) não entram nessa verificação.

O que foi visto no emulador e o que falta no aparelho: [docs/app/HOMOLOGACAO.md](../../docs/app/HOMOLOGACAO.md).
