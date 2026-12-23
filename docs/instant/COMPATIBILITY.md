# Compatibilidade do Instant Response

## Limites do Android

| Comando | O que acontece | Motivo |
|---|---|---|
| Ligar ou desligar Wi-Fi e Bluetooth | Abre a tela oficial | Desde o Android 10 e o 13, aplicativos comuns não mudam essas chaves |
| Abrir aplicativo ou tela | Só com o assistente na tela | Desde o Android 10, a abertura em segundo plano é barrada em silêncio |
| Volume com Não perturbe ativo | Informa que está protegido | Exige acesso especial, que o pilar não pede |
| Próxima música sem reprodutor ativo | Informa que nada está tocando | Não há sessão para receber o comando |
| Alarme e temporizador | Pede ao aplicativo de relógio | O relógio pode mostrar a própria tela |

O HyperOS pode acrescentar restrições de abertura em segundo plano e de autoinício. O pilar as informa e não tenta contorná-las.

## Previsto por família

<!-- previsto:inicio -->
Previsão pela ficha do catálogo, não medição. Os limites de cada aparelho vêm das capacidades medidas pelo POCO Engine, não da letra da família. Nenhum aparelho POCO foi testado fisicamente.

| Família | Aparelhos | Android de fábrica (API) | RAM (GB) | Linguagem e utilidades | Aplicativos e telas | Lanterna | Volume | Mídia | Homologação física |
|---|---|---|---|---|---|---|---|---|---|
| C | 19 | 29 a 36 | 2 a 8 | prevista | prevista, com o assistente na tela | conferida no aparelho | prevista | depende do reprodutor | pendente |
| F | 18 | 27 a 36 | 6 a 16 | prevista | prevista, com o assistente na tela | conferida no aparelho | prevista | depende do reprodutor | pendente |
| M | 26 | 29 a 36 | 4 a 12 | prevista | prevista, com o assistente na tela | conferida no aparelho | prevista | depende do reprodutor | pendente |
| PAD | 4 | 34 a 36 | 4 a 8 | prevista | prevista, com o assistente na tela | conferida no aparelho | prevista | depende do reprodutor | pendente |
| X | 20 | 29 a 36 | 6 a 12 | prevista | prevista, com o assistente na tela | conferida no aparelho | prevista | depende do reprodutor | pendente |
<!-- previsto:fim -->

## Comprovado

Só em emulador x86_64 sem aceleração de hardware, no código `38c3d81`. **Nada foi comprovado em aparelho POCO.** Evidência em `reports/instant/instrumented/`.

| Ambiente | Testes instrumentados | Ensaio com o pacote minificado | O que não pôde ser comprovado |
|---|---|---|---|
| Android 8.1 (API 27) | 9 de 9 | 22 de 26 | lanterna (sem flash) e mídia (sem reprodutor): recusadas com motivo |
| Android 11 (API 30) | 9 de 9 | 24 de 26 | mídia (sem reprodutor): recusada com motivo |
| Android 16 (API 36), página de 4 KB | 9 de 9 | não repetido neste código | ensaio com o pacote minificado; abrir as Configurações (a imagem não tem a tela, e o teste conferiu a resposta `NO_HANDLER`) |

O Android 16 emulado só ficou de pé com `ro.hw_timeout_multiplier=20`, que alonga prazos do próprio Android.

WhatsApp, Free Fire e os outros aplicativos não estão instalados nos emuladores: ali só foi comprovada a resposta correta de "não instalado". A abertura real depende de aparelho.
