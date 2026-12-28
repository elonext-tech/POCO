# Build 0.17.0 (1700), candidata

APK de teste arm64, 29.051.831 bytes, SHA-256 `e52b364970601de3b2a4a1e84cd2d8208f6184e86a9146eed56c2795a6f485e1`. Mesmo pacote, chave de teste e permissões da 0.16.0. Certificado de teste: SHA-256 `05bd7cec452185f894a6ea91c7c89c3d6493083f0c911cb7ffc578ac1b999eef`, SHA-1 `0d89cfeea4e74d0e4a256d14a3f1d60d8f4b9d6f`.

Release sem assinatura, SHA-256 `10ee9dede33b715d97b1c379554396dcd6e52750566d05eaa349395dc7008221`. Evidências e pendências: [HOMOLOGACAO-0.17.0.md](HOMOLOGACAO-0.17.0.md). Ainda não rodou em celular.

---

# Build 0.16.0 (1600), candidata para a segunda rodada no POCO

APK de teste arm64, 26.405.581 bytes, SHA-256 `5439941ddc3b5790da3279d6d4ff7b16911be1eec2d7a96df405b031841b2d21`, com o mesmo pacote, a mesma chave de teste e as mesmas permissões da 0.15.0. Release sem assinatura, SHA-256 `4f96ed42fa604f33b44f78be74319d6a6306ea8c8232813f7edc84a1d39d230d`.

BAT, SHA-256 `9a1be25decff473a518db063684dc2d5e82efbed679950d38de9401d9ee1b54c`. ZIP do kit, SHA-256 `ce353c1c02c613be57f46b0c4470a0539f6664debe4c2f38aef9333a37035630`.

Testes, voz, assinatura, migração e roteiro físico: [HOMOLOGACAO-0.16.0.md](HOMOLOGACAO-0.16.0.md). Ainda não rodou no POCO.

---

# Build 0.15.0 (1500), candidata para a segunda rodada no POCO

APK de teste arm64, 26.379.877 bytes, SHA-256 `594824bffcc1b3db4578be6d99d7ddc7d07a8a92aaaf3bb0ab9094d96012c268`, com o mesmo pacote, a mesma chave de teste e as mesmas permissões da 0.14.0, e não depurável. São 16,5 KB a mais.

BAT, SHA-256 `5f06a6c5d6ec91a778c1f071d1c64317140ca46239e1dd8137939bd62aabf9a4`. ZIP com os dois, SHA-256 `cb6d17850a9e2f5f8b26813344a0525891fe95e30a172f297dca7ffe83c78bbb`.

Testes, voz antes e depois, segurança e pendências: [HOMOLOGACAO-0.15.0.md](HOMOLOGACAO-0.15.0.md). Ainda não rodou no POCO.

---

# Build 0.14.0 (1400)

APK de teste arm64, 26.363.361 bytes, SHA-256 `c629ef76558d2894e166cfd75b37db77f645b7a06c90dd8becffdaabf7f3c522`, assinado com a mesma chave de teste da 0.13.2, com as mesmas permissões da 0.13.3 e não depurável. São 898 KB a mais que a 0.13.3; o modelo 3D é idêntico byte a byte ao do pacote.

Testes, matriz por módulo e notas: [HOMOLOGACAO-0.14.0.md](HOMOLOGACAO-0.14.0.md). Ainda não rodou no POCO.

---

# Build 0.13.3 (1303), entregue para a segunda rodada no POCO

APK de teste arm64, SHA-256 `585bdd604ebd11577cfed94225f058cdacd49f0494e87e91db3efc84e4db2d82`, assinado com a mesma chave de teste da 0.13.2. BAT, SHA-256 `12869f5458703bbf30f2e0ed1a9964a762fb8963592becfaad95c8212e625a93`.

Núcleo: 1.030 testes, 0 falhas, 19 pulados. Aplicativo: 31 testes, 0 falhas. Lint e 28 regras de `tests/policy` passaram. Roteiro ensaiado por partes no emulador com `input` recusado e tela apagada, como no HyperOS. Esta versão ainda não rodou no POCO.

As frases do roteiro: 11 falham na 0.13.2 (G1, F1, F3, F4, F6, L3, J1, J2, P3, M3 e R2) e nenhuma na 0.13.3.

# Build 0.13.2 (1302), candidata

| | Homologação |
|---|---|
| Pacote | `tech.elonext.ai.homologacao`, arm64-v8a, SDK alvo 35, não depurável |
| Assinatura | mesma chave de depuração da 0.13.0 e da 0.13.1 |
| APK, SHA-256 | `098e87a99ebb84eb3e527bb5708673a471d8a1078da3f9c11ba273488461f5a0` |
| Kit (25.353.652 bytes), SHA-256 | `3a359ce3cdf1ddc5428eb811593479d64c5076ce2820bb56f37ffa0606cfe8d8` |

Verificado: 28 testes do aplicativo e lint, sem falhas; nenhum acesso bloqueado no manifesto nem no código; atualização da 0.13.0 no emulador sem desinstalar, com o histórico mantido e sem queda. O emulador não desenhou a tela de nenhum aplicativo, então as respostas foram conferidas pelo texto. O núcleo não mudou desde a 0.13.1 e não foi repetido.

**Instalação no POCO: pendente.** Causa e correção: [PLAY_PROTECT.md](../../docs/app/PLAY_PROTECT.md).

---

# Build 0.13.1 (1301)

Só a versão de homologação foi gerada. Ela sai dentro do kit de testes; o release sem assinatura continua sendo o da 0.13.0, abaixo.

| | Homologação |
|---|---|
| Pacote | `tech.elonext.ai.homologacao`, arm64-v8a, SDK alvo 35 |
| Assinatura | mesma chave de depuração da 0.13.0: atualiza sem perder dados |
| APK | 28.762.365 bytes, SHA-256 `faf11e225e837c99fb7e50eddf966fd11e15634a05001f25d1f05c3a77f0f142` |
| Kit (ZIP) | 28.604.735 bytes, SHA-256 `78e0d27cf7cd2a0c3d224a05ea1e0df199ad0232f8da78765b0b5a822d917e36` |

Testes de 2026-12-28 no computador: aplicativo 28, núcleo 1.022, 0 falhas, 19 pulados. Lint, regras do repositório, orquestração (43) e registro passaram.

O kit foi exercitado no PowerShell 7 com um ADB falso, e a medição no emulador. Não foi executado no Windows nem no POCO.

Os testes pulados foram rodados com os modelos reais em computador x86-64: [resultados](../../docs/app/TESTES_COM_MODELOS.md).

---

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
