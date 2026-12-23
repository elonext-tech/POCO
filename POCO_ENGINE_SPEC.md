# Especificação do POCO Engine

Comportamento garantido. Requisitos e evidências ficam em `pillars/01-poco-engine/requirements.json`.

## Fluxos

- **`initialize(forceRefresh)`**: carrega o catálogo, lê o sistema, monta o perfil, publica capacidades e política. Offline, sem permissão sensível, sem driver. Reusa o perfil salvo quando engine, catálogo, modelo, build e ABIs são os mesmos; memória, espaço, permissões e estado são sempre relidos.
- **`diagnose(userAuthorized)`**: recusa sem autorização. Compara as rotinas de CPU com a referência, cria e libera contextos GLES e Vulkan, enumera e testa aceleradores.
- **`onSystemState(state)`**: recalcula perfil e política sem repetir a detecção.
- **`validate()`**: confere o resultado por regras independentes dos detectores.
- **`installCatalog(update, verifier)`**: aceita somente catálogo assinado (ECDSA P-256), válido e mais novo.

## Identificação

| Resultado | Quando | Homologação |
|---|---|---|
| EXACT | Código de modelo no catálogo | a do catálogo, se não houver contradição |
| CODENAME_ONLY | Codename conhecido com nome único | não homologado |
| AMBIGUOUS | Codename com mais de um nome; lista candidatos | não homologado |
| UNREGISTERED_POCO | Declara-se POCO e não está no catálogo | não homologado |
| SIBLING_OF_POCO | Redmi/Xiaomi com a mesma plataforma | não homologado |
| NOT_POCO | Outro aparelho | não homologado |

Lista vazia de sinais de ROM significa "nenhum sinal encontrado", nunca "autêntica".

## Perfis

Ultra Lite, Lite, Balanced, Performance, Pro e Ultra. Tetos por entrada: `core/.../policy/AdaptiveConfiguration.kt`. Exemplos: 32 bits → Lite; sem Dot Product → Balanced; SoC desconhecido → Balanced; GPU não comprovada → Performance; sem NPU comprovada → Pro; temperatura crítica → Ultra Lite. Redução imediata; elevação após 60 s estáveis, um nível por vez.

## Limites absolutos

Memória ≤ 4096 MB, 8 operações simultâneas, 60 s por operação. Orçamento real: no máximo metade da memória livre acima do limite do Android. Sem dados suficientes: política conservadora (32 MB, 1 operação, nenhuma custosa).

## NPU

Três fatos separados: anunciada (catálogo), acessível (NNAPI ou biblioteca pública do fabricante) e comprovada (operação `add-f32` com resultado conferido naquele dispositivo). A implementação de referência em CPU da NNAPI não conta como NPU. NNAPI foi descontinuada no Android 15; por isso a falta dela resulta em UNKNOWN, não em UNAVAILABLE.

## Plataforma

minSdk 27, compileSdk 37, targetSdk 36 (aplicativo de teste). ABIs distribuídas: `arm64-v8a` e `armeabi-v7a`; `x86_64` só com `-Ppoco.emulator=true`. O levantamento que sustenta o minSdk está em `docs/DEVICE_COMPATIBILITY.md`.

## Fora do escopo

Modelos de IA, SDKs QNN e NeuroPilot, controle térmico, Smart RAM, bateria, transporte de atualizações e interface do ELONEXT.
