# Compatibilidade de aparelhos POCO

> Gerado por `tools/catalog/build_catalog.py`. Não edite à mão.

Catálogo 2026.12.23.1: 87 aparelhos, 109 códigos de modelo e 58 SoCs. **Nenhum aparelho foi testado fisicamente.** O POCO X8 Pro será o primeiro.

## Como ler

- Sem marca: fonte oficial (fabricante, Google Play ou kernel oficial). `*`: fonte comunitária. `sem fonte`: valor nulo no catálogo.
- **Suporte previsto** é expectativa pela ficha: `sim` exige API de lançamento ≥ 27 e ABI conhecida; `a confirmar` indica que falta um dos dois.
- **Validação automática** cobre só o registro no catálogo (esquema, fontes e identificação), não o aparelho.
- A maior parte dos fatos oficiais foi lida em resumos de busca que apontam para a página do fabricante, sem abrir a página. Cada fonte em `enrichment.json` informa isso em `accessedVia`.
- RAM lista só variantes físicas, nunca a expansão virtual.
- ABI é a principal confirmada. A ausência de `armeabi-v7a` não afirma que o aparelho recuse apps de 32 bits.

## Matriz

| Aparelho | Codename | SoC | RAM (GB) | API inicial | ABI | Suporte previsto | Validação automática | Homologação física |
|---|---|---|---|---|---|---|---|---|
| POCO F1 | `beryllium` | Snapdragon 845 | 6/8* | 27 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F2 Pro | `lmi` | Snapdragon 865 | 6/8 | 29* | arm64-v8a* | sim | registro validado | não realizada |
| POCO F3 | `alioth` | Snapdragon 870 | 6/8 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F3 GT | `aresin` | Dimensity 1200* | 6/8* | 30* | sem fonte | a confirmar | registro validado | não realizada |
| POCO F4 | `munch` | Snapdragon 870 | 6/8 | 31* | arm64-v8a* | sim | registro validado | não realizada |
| POCO F4 GT | `ingres` | Snapdragon 8 Gen 1 | 8/12 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F5 | `marble` | Snapdragon 7+ Gen 2 | 8/12 | 33 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F5 | `marblein` | Snapdragon 7+ Gen 2 | 8/12 | 33 | sem fonte | a confirmar | registro validado | não realizada |
| POCO F5 Pro † | `mondrian` | Snapdragon 8+ Gen 1 | 8/12 | 33 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F6 | `peridot` | Snapdragon 8s Gen 3 | 8/12 | 34 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F6 Pro | `vermeer` | Snapdragon 8 Gen 2 | 12/16 | 34 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F7 | `onyx` | Snapdragon 8s Gen 4 | 12 | 35* | arm64-v8a* | sim | registro validado | não realizada |
| POCO F7 Pro | `zorn` | Snapdragon 8 Gen 3 | 12 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F7 Ultra | `miro` | Snapdragon 8 Elite | 12/16 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F8 Pro | `annibale` | Snapdragon 8 Elite | 12 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F8 Ultra | `myron` | Snapdragon 8 Elite Gen 5 | 12/16 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F9 Pro | `athens` | Snapdragon 8 Elite Gen 5 V Series | 12 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO F9 Ultra | `songyuan` | Snapdragon 8 Elite Gen 5 | 12/16 | 36 | sem fonte | a confirmar | registro validado | não realizada |
| POCO X2 | `phoenixin` | Snapdragon 730G* | 6/8* | 29* | arm64-v8a* | sim | registro validado | não realizada |
| POCO X3 | `karna` | Snapdragon 732G | 6/8 | 29* | arm64-v8a* | sim | registro validado | não realizada |
| POCO X3 NFC | `surya` | Snapdragon 732G | 6 | 29 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X3 Pro | `bhima` | Snapdragon 860 | 6/8 | 30* | sem fonte | a confirmar | registro validado | não realizada |
| POCO X3 Pro | `vayu` | Snapdragon 860 | 6/8 | 30* | arm64-v8a* | sim | registro validado | não realizada |
| POCO X4 GT | `xaga` | Dimensity 8100 | 8 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X4 Pro 5G | `peux` | Snapdragon 695 | 6/8 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X4 Pro 5G | `veux` | Snapdragon 695 | 6/8 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X5 5G † | `moonstone` | Snapdragon 695 | 6/8 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X5 Pro 5G | `redwood` | Snapdragon 778G | sem fonte | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X5 Pro 5G | `redwoodin` | Snapdragon 778G | sem fonte | 31 | sem fonte | a confirmar | registro validado | não realizada |
| POCO X6 5G | `garnet` | Snapdragon 7s Gen 2 | 8/12 | 33 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X6 Pro 5G | `duchamp` | Dimensity 8300-Ultra | 8/12 | 34 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X7 | `malachite` | Dimensity 7300-Ultra | 8/12 | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO X7 Pro | `rodin` | Dimensity 8400-Ultra | 8/12 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X8 | `iolite` | Snapdragon 6s Gen 4 | 6/8/12 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X8 Power | `brussels` | Snapdragon 6 Gen 5* | 8* | 36* | arm64-v8a* | sim | registro validado | não realizada |
| POCO X8 Pro | `klee` | Dimensity 8500-Ultra | 8/12 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X8 Pro Max | `dash` | Dimensity 9500s | 12 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO X8s † | `darwin` | Snapdragon 7 Gen 4 | 8/12 | 36 | sem fonte | a confirmar | registro validado | não realizada |
| POCO M2 | `shiva` | Helio G80* | 6* | 29* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M2 Pro | `gram` | Snapdragon 720G | 4/6 | 29* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M3 | `citrus` | Snapdragon 662 | 4/6 | 29 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M3 Pro 5G | `camellia` | Dimensity 700 | 4/6 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M3 Pro 5G | `camellian` | Dimensity 700 | 4/6 | 30 | sem fonte | a confirmar | registro validado | não realizada |
| POCO M4 5G | `light` | Dimensity 700 | 4/6 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M4 5G | `thunder` | Dimensity 700 | 4/6 | 31 | sem fonte | a confirmar | registro validado | não realizada |
| POCO M4 Pro | `fleur` | Helio G96 | 6/8 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M4 Pro | `miel` | Helio G96 | 6/8 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M4 Pro 5G | `evergreen` | Dimensity 810 | 4/6 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M5 | `rock` | Helio G99 | 4/6 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M5 | `stone` | Helio G99 | 4/6 | 31 | sem fonte | a confirmar | registro validado | não realizada |
| POCO M5s | `rosemary` | Helio G95 | 4/6 | 31 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M6 | `moon` | Helio G91-Ultra | 6/8 | 34 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M6 Plus 5G | `breeze` | Snapdragon 4 Gen 2* | 6/8* | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M6 Pro | `emerald` | Helio G99-Ultra | 8/12 | 33* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M6 Pro 5G | `sky` | Snapdragon 4 Gen 2* | 4/6/8* | 33* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M7 | `creek` | Snapdragon 685 | 6/8 | 35* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M7 5G | `flame` | Snapdragon 4 Gen 2* | 6/8* | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M7 Plus 5G | `spring` | Snapdragon 6s Gen 3 | 4/6/8* | 35* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M7 Pro 5G | `beryl` | Dimensity 7025-Ultra | 6/8/12 | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M7 Pro 5G | `citrine` | Dimensity 7025-Ultra | 6/8/12 | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M8 5G | `kunzite` | Snapdragon 6 Gen 3 | 8 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M8 Power 5G | `mist` | Snapdragon 4 Gen 4* | 6/8* | 36* | arm64-v8a* | sim | registro validado | não realizada |
| POCO M8 Pro 5G | `flourite` | Snapdragon 7s Gen 4 | 8/12 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO M8x 5G | `steppe` | Snapdragon 4 Gen 5* | 4/6* | 36* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C3 | `angelicain` | Helio G35* | 3/4* | 29* | sem fonte | a confirmar | registro validado | não realizada |
| POCO C31 | `angelicain` | Helio G35* | 3/4* | sem fonte | sem fonte | a confirmar | registro validado | não realizada |
| POCO C40 † | `frost` | JLQ JR510 | 3/4 | 30 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C50 | `snow` | Helio A22* | 2/3* | 31* | armeabi-v7a* | sim | registro validado | não realizada |
| POCO C51 | `water` | Helio G36 | 2/3/4 | 33* | armeabi-v7a* | sim | registro validado | não realizada |
| POCO C55 | `earth` | Helio G85* | 4/6* | 31* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C61 | `blue` | Helio G36 | 3/4 | 34 | sem fonte | a confirmar | registro validado | não realizada |
| POCO C65 | `gale` | Helio G85 | 6/8 | 33 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C65 | `gust` | Helio G85 | 6/8 | 33 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C71 | `serenity` | UNISOC T7250 | 3/4 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C75 | `lake` | Helio G81-Ultra | 6/8 | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C75 5G | `warm` | Snapdragon 4s Gen 2* | 4* | 34* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C81 | `arctic` | UNISOC T7250* | 4* | 36* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C81 Pro | `arctic` | UNISOC T7250 | 4 | 36 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C81x | `serenity` | UNISOC T7250* | 3* | 35* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C85 | `dew` | Helio G81-Ultra | 6/8 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO C85 5G | `tornado` | Dimensity 6300* | 4/6/8* | 35* | arm64-v8a* | sim | registro validado | não realizada |
| POCO C85x 5G | `somalia` | UNISOC T8300* | 4* | 36* | sem fonte | a confirmar | registro validado | não realizada |
| POCO C95 Pro | `leedsa` | Helio G91-Ultra | 6/8 | 36 | sem fonte | a confirmar | registro validado | não realizada |
| POCO Pad | `dizi` | Snapdragon 7s Gen 2 | 8 | 34 | arm64-v8a* | sim | registro validado | não realizada |
| POCO Pad C1 | `guitar` | Snapdragon 6s 4G Gen 2 | 4/6 | 36 | sem fonte | a confirmar | registro validado | não realizada |
| POCO Pad M1 | `flute` | Snapdragon 7s Gen 4 | 8 | 35 | arm64-v8a* | sim | registro validado | não realizada |
| POCO Pad 5G † | `ruan` | Snapdragon 7s Gen 2* | 8* | 34* | arm64-v8a* | sim | registro validado | não realizada |

† Fora da lista do Google Play consultada; identidade confirmada pelo kernel oficial (MiCode) ou pela wiki do LineageOS.

## API mínima

A menor API de lançamento conhecida é **27**: POCO F1 (lançado com Android 8.1, fonte [micode](https://raw.githubusercontent.com/MiCode/Xiaomi_Kernel_OpenSource/README/README.md)). Isso sustenta `minSdk = 27`. Nenhum outro valor conhecido no catálogo é menor.

| API inicial | Aparelhos |
|---|---|
| 27 | 1 |
| 29 | 8 |
| 30 | 12 |
| 31 | 13 |
| 33 | 9 |
| 34 | 14 |
| 35 | 13 |
| 36 | 16 |
| sem fonte | 1 |

## ABI

- `arm64-v8a`: 70 aparelhos, por árvores comunitárias fixadas por commit.
- Só 32 bits: POCO C50 (`snow`), POCO C51 (`water`). Um APK apenas com `arm64-v8a` não instala neles.
- Sem evidência suficiente (15): POCO C3 (`angelicain`), POCO C31 (`angelicain`), POCO F3 GT (`aresin`), POCO X3 Pro (`bhima`), POCO C61 (`blue`), POCO M3 Pro 5G (`camellian`), POCO X8s (`darwin`), POCO Pad C1 (`guitar`), POCO C95 Pro (`leedsa`), POCO F5 (`marblein`), POCO X5 Pro 5G (`redwoodin`), POCO C85x 5G (`somalia`), POCO F9 Ultra (`songyuan`), POCO M5 (`stone`), POCO M4 5G (`thunder`).

## Região dos códigos de modelo

A última letra do código define a região: G global, I Índia, C China, E Europa, L América Latina. A regra só vale para códigos de 8 a 13 letras e números com ao menos quatro algarismos. Ela foi conferida com rótulos da wiki do LineageOS e do MobileModels. H, X, Y e modelos que repetem o nome comercial ficam como `UNKNOWN`.

## Códigos de SoC

O mesmo código pode servir a chips comerciais diferentes (`AMBIGUOUS_SOC_CODE`). Nesses casos o código lido no aparelho não basta: vale o SoC da ficha quando o código lido consta da lista dele. Nome de plataforma só entra em `codes` quando aponta para um único chip do catálogo. NPU e ISA descrevem o chip base, também nas variantes Ultra.

## Divergências

| Tipo | Item | Detalhe | Decisão |
|---|---|---|---|
| ABI_CONFLICT | angelicain | Uma árvore gerada do recovery de fábrica usa arm; três árvores de recovery usam arm64. | ABI fica nula. |
| ABI_CONFLICT | blue | Duas árvores usam arm, uma delas gerada do recovery de fábrica; uma usa arm64. | ABI fica nula. |
| AMBIGUOUS_PLATFORM | bengal | Plataforma usada por Snapdragon 662, Snapdragon 685, Snapdragon 6s 4G Gen 2. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | canoe | Plataforma usada por Snapdragon 8 Elite Gen 5, Snapdragon 8 Elite Gen 5 V Series. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | kona | Plataforma usada por Snapdragon 865, Snapdragon 870. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | mt6765 | Plataforma usada por Helio G35, Helio G36. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | mt6768 | Plataforma usada por Helio G80, Helio G81-Ultra, Helio G85, Helio G91-Ultra. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | mt6789 | Plataforma usada por Helio G99, Helio G99-Ultra. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | mt6833 | Plataforma usada por Dimensity 700, Dimensity 810. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | mt6899 | Plataforma usada por Dimensity 8400-Ultra, Dimensity 8500-Ultra. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | parrot | Plataforma usada por Snapdragon 4 Gen 2, Snapdragon 4 Gen 4, Snapdragon 6 Gen 3, Snapdragon 6s Gen 4, Snapdragon 7s Gen 2. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | pineapple | Plataforma usada por Snapdragon 8 Gen 3, Snapdragon 8s Gen 3. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | sm6150 | Plataforma usada por Snapdragon 730G, Snapdragon 732G. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | sun | Plataforma usada por Snapdragon 8 Elite, Snapdragon 8s Gen 4. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_PLATFORM | taro | Plataforma usada por Snapdragon 7+ Gen 2, Snapdragon 8 Gen 1, Snapdragon 8+ Gen 1. | Não identifica o chip sozinha; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT6765 | Código usado por Helio G35, Helio G36. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT6768 | Código usado por Helio G80, Helio G81-Ultra, Helio G85, Helio G91-Ultra. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT6789 | Código usado por Helio G99, Helio G99-Ultra. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT6833 | Código usado por Dimensity 700, Dimensity 810. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT6899 | Código usado por Dimensity 8400-Ultra, Dimensity 8500-Ultra. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | MT8781V/NA | Código usado por Helio G99, Helio G99-Ultra. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM4450 | Código usado por Snapdragon 4 Gen 2, Snapdragon 4 Gen 4. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM6225 | Código usado por Snapdragon 685, Snapdragon 6s 4G Gen 2. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM6375 | Código usado por Snapdragon 695, Snapdragon 6s Gen 3. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM7150 | Código usado por Snapdragon 730G, Snapdragon 732G. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM8250 | Código usado por Snapdragon 865, Snapdragon 870. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| AMBIGUOUS_SOC_CODE | SM8850 | Código usado por Snapdragon 8 Elite Gen 5, Snapdragon 8 Elite Gen 5 V Series. | Não identifica o chip sozinho; decide o SoC da ficha do aparelho. |
| DUPLICATE_MODEL_BRAND | 2207117BPG | POCO M5s (rosemary) aparece no Google Play com as marcas POCO e Xiaomi. | Um único registro, com a marca POCO. |
| IDENTITY_CONFLICT | angelicain, camellian | MobileModels usa codenames diferentes para POCO C3 e POCO M3 Pro 5G. | Vale o Google Play. |
| IDENTITY_CONFLICT | snow, frost, mist, moon | Buscas por codename também acham árvores de aparelhos de outra plataforma. | Só entram árvores cuja plataforma coincide com o SoC da ficha. |
| IDENTITY_CONFLICT | stone | Google Play associa stone ao POCO M5 (Helio G99); no GitHub, xiaomi_stone é outro aparelho, com SM6375. | Vale o Google Play. Nenhum fato técnico veio dessas árvores, e a ABI fica nula. |
| LAUNCH_CONFLICT | angelicain (POCO C31) | GSMArena: Android 10; Beebom: Android 11. | launchApi e launchOs ficam nulos. |
| LAUNCH_CONFLICT | creek | GSMArena: Android 15; árvores comunitárias declaram API 33. | Mantida API 35, confiança MEDIUM. |
| LAUNCH_CONFLICT | lake | GSMArena: Android 14; árvores divididas entre API 32 e 34. | Mantida API 34, confiança MEDIUM. |
| LAUNCH_CONFLICT | munch | Notebookcheck: Android 12; árvores divididas entre API 30 e 31. | Mantida API 31, confiança MEDIUM. |
| LAUNCH_CONFLICT | rosemary | Página oficial: Android 12; árvores comunitárias declaram API 30, herdada do Redmi Note 10S. | Vale a oficial. |
| RAM_CONFLICT | blue | Página oficial: 3/4 GB; GSMArena: 3/4/6 GB; Gizmochina: 4/6 GB. | Vale a oficial. |
| RAM_CONFLICT | brussels | 91mobiles: 8 GB; outra listagem cita até 12 GB. | Mantido 8 GB, confiança MEDIUM. |
| RAM_CONFLICT | dizi | Página oficial: 8 GB; FAQ oficial cita 6/8 GB. | Vale a página de especificações. |
| RAM_CONFLICT | earth | GSMArena: 4/6 GB; wiki do LineageOS: 3/4/6 GB. | Mantido 4/6 GB, confiança MEDIUM. |
| RAM_CONFLICT | flute | Página oficial: 8 GB; FAQ oficial cita 6/8/12 GB. | Vale a página de especificações. |
| RAM_CONFLICT | frost | Página oficial: 3/4 GB; GSMArena cita também 2 GB. | Vale a oficial. |
| RAM_CONFLICT | gale, gust | FAQ oficial: 6/8 GB; wiki do LineageOS: 4/6/8 GB. | Vale a oficial. Não consta fonte oficial específica da Índia. |
| RAM_CONFLICT | kunzite | Página oficial: 8 GB; FAQ oficial cita 6/8/16 GB. | Vale a página de especificações. |
| RAM_CONFLICT | lmi | Página oficial: 6/8 GB; wiki do LineageOS: 6/8/12 GB. | Vale a oficial. |
| RAM_CONFLICT | moonstone | Página oficial: 6/8 GB; FAQ oficial cita 4/6/8 GB. | Vale a página de especificações. |
| RAM_CONFLICT | munch | Página oficial: 6/8 GB; GSMArena e wiki do LineageOS citam 12 GB. | Vale a oficial. |
| RAM_CONFLICT | redwood, redwoodin | FAQs oficiais discordam entre idiomas: 4/6/8 GB em inglês, 6/8/12 GB em alemão, francês, italiano e espanhol. | RAM fica nula. |
| RAM_CONFLICT | rosemary | Página oficial: 4/6 GB; wiki do LineageOS: 4/6/8 GB. | Vale a oficial. |
| RAM_CONFLICT | shiva | Fonte principal: 6 GB; outra listagem cita 4 GB. | Mantido 6 GB, confiança MEDIUM. |
| RAM_CONFLICT | surya | Página oficial: 6 GB; wiki do LineageOS: 6/8 GB. | Vale a oficial. |
| RAM_CONFLICT | water | FAQ oficial: 2/3/4 GB; GSMArena: 4/6 GB. | Vale a oficial. |
| SHARED_MODEL_CODE | 23049PCD8I | O mesmo código aparece como POCO F5 (marble, marca POCO); POCO F5 (marblein, marca Redmi). | Todos os registros são mantidos; marca e codename desempatam. |
| SHARED_MODEL_CODE | 2511FPC34I | O mesmo código aparece como POCO X8 Pro (klee, marca POCO); REDMI Turbo 5 (klee, marca Redmi). | Todos os registros são mantidos; marca e codename desempatam. |
| SOC_CONFLICT | frost | Página oficial: Mali-G52; GSMArena: Mali-G57. | Vale a oficial. |
| SOC_CONFLICT | klee | O POCO X8 Pro usa Dimensity 8500-Ultra, não 8400-Ultra; o código MT6899 serve aos dois. | Vale a página oficial do aparelho. |
| SOC_CONFLICT | serenity, arctic | Páginas usam o nome T7250; uma FAQ regional informa UMS9230E. | Os dois códigos apontam para o mesmo SoC. |
| SOC_CONFLICT | somalia | 91mobiles: UNISOC T8300; um título da GSMArena cita Dimensity 6300. | Mantido T8300, confiança MEDIUM. |
| SOC_CONFLICT | warm | Fontes citam Adreno 611 e Adreno 613 para o Snapdragon 4s Gen 2. | GPU fica nula. |

## Lacunas

- **abis** sem fonte (15): angelicain-c3, angelicain-c31, aresin, bhima, blue, camellian, darwin, guitar, leedsa, marblein, redwoodin, somalia, songyuan, stone, thunder.
- **launchApi** sem fonte (1): angelicain-c31.
- **launchOs** sem fonte (3): angelicain-c31, blue, karna.
- **ramGb** sem fonte (2): redwood, redwoodin.
- SoCs sem GPU confirmada: dimensity-6300, snapdragon-4-gen-5, snapdragon-4s-gen-2, snapdragon-6-gen-3, snapdragon-6-gen-5, snapdragon-685, snapdragon-6s-gen-3, snapdragon-6s-gen-4, snapdragon-7-gen-4, snapdragon-8-elite-gen-5-v, snapdragon-8-gen-1, snapdragon-8-gen-3, unisoc-t8300.
- SoCs sem ISA confirmada: 52 de 58.
- POCO X3 GT (chopin): Fora da lista do Google Play; sem código de modelo confirmado.
- POCO M4 Pro 5G Índia (evergo): Fora da lista do Google Play.
- POCO M6 5G (air): Fora da lista do Google Play.
- POCO X6 Neo (gold): Fora da lista do Google Play.
- POCO M8s 5G (spring): Fora da lista do Google Play.
- POCO C75 Índia (pond): Fora da lista do Google Play.
- POCO Pad X1 (uke): Fora da lista do Google Play.
- Códigos alternativos: M1805E10A (F1), M2004J11G (F2 Pro), M2003J6CI (M2 Pro), M1912G7BI (X2): Só constam do MobileModels, cuja licença é CC BY-NC-SA 4.0; usado apenas para conferência.
- 220333QPI (POCO C40): Só consta do MobileModels; sem segunda fonte.

## Atualizar

```bash
python3 tools/catalog/build_catalog.py --fetch   # compara com a lista atual do Google Play, sem gravar
python3 tools/catalog/build_catalog.py           # regenera tudo a partir de catalog/poco/sources
python3 tools/catalog/build_catalog.py --check   # falha se algo não for reproduzível
```
