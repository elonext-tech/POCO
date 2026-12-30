# Aparelhos Android compatíveis

O nome do repositório é histórico: o ELONEXT AI UNIVERSAL é para qualquer Android que cumpra os requisitos abaixo. Nada é escolhido pela marca. O aplicativo mede o aparelho e se ajusta; a marca só muda o texto do guia de bateria.

## Requisitos

| Item | Valor | Motivo |
|---|---|---|
| Android | 8.1 (API 27) ou mais novo | menor versão das bibliotecas de voz e IA já testadas |
| Processador | ARM de 64 bits (`arm64-v8a`) | as bibliotecas nativas só existem compiladas e testadas para ele |
| ARM de 32 bits | **não suportado** | nenhuma biblioteca de voz ou IA foi compilada nem testada; o Android recusa a instalação em vez de abrir com defeito |
| Páginas de memória de 16 KB | suportadas | conferido em cada APK; ver `reports/app/BUILD.md` |
| Serviços Google | opcionais | só o login Google dentro do app usa; sem eles, o login é pelo navegador |
| Câmera, telefonia, NFC, digital | opcionais | sem a peça, o recurso avisa e o resto continua |

## Perfil escolhido sozinho

Em Ajustes › Dispositivos e atualizações › Desempenho › Perfil do aparelho. É automático, pode ser mudado e volta ao automático com um toque.

| Perfil | Quando | Reconhecimento de voz | Conversa local |
|---|---|---|---|
| Leve | menos de 3.000 MB livres para apps no total, 4 núcleos ou menos, Android Go ou pouca memória por app | menor primeiro | pacote leve, opcional |
| Equilibrado | até 7.500 MB | completo | até o pacote padrão |
| Avançado | acima disso | completo | até o maior pacote que couber |
| Recuperação segura | depois de falhas seguidas ao abrir | menor primeiro | desligada |

O perfil só dá o ponto de partida. Durante o uso valem a memória livre, a temperatura e a bateria medidas na hora: um celular avançado e quente trabalha como um leve.

## Matriz de homologação

**Emulador não é aparelho.** Ele prova que a tela abre e o fluxo funciona; não prova voz, velocidade, bateria nem temperatura.

| Classe | Exemplo | Situação |
|---|---|---|
| Entrada, 2 a 4 GB | Android Go, telas pequenas | emulador; **nenhum aparelho físico** |
| Intermediário, 6 a 8 GB | Samsung A, Moto G, Redmi | **nenhum aparelho físico** |
| Topo, 12 GB ou mais | POCO X8 Pro | versão 0.13.2 instalada e testada em parte pelo proprietário; versões seguintes ainda não |
| Tablet e dobrável | qualquer | só tamanho de tela, no emulador |
| Sem serviços Google | Huawei recentes | emulador sem os serviços; **nenhum aparelho físico** |

Samsung, Motorola, Xiaomi, Redmi, Realme, Oppo, OnePlus, vivo, Honor, Huawei, ASUS, Tecno, Infinix e itel têm guia próprio de bateria. Sony, Google e as demais recebem o guia genérico do Android. **Ter guia não é ter sido homologado.**

## Como homologar mais um aparelho

1. Instalar o APK e abrir Ajustes › Ajuda › Diagnóstico: anotar perfil, versão do Android e processador.
2. Fazer o teste de voz do app (Ajustes › Voz e personalidade › Voz e fala) em silêncio, com ruído e a distância.
3. Exportar o relatório de texto. Ele não leva identificadores nem gravações.
4. Registrar a classe na tabela acima, só com o que foi medido.
