# Testes que ficam pulados sem os modelos

São testes que precisam de modelos ou conjuntos grandes, fora do repositório. Foram executados em 28/12/2026 num computador x86-64. **Tempo e memória daqui não valem para o POCO.** A 0.13.2 não mudou o núcleo testado.

| Área | Resultado |
|---|---|
| Fala, pausas, sons, locutor, entonação | passou |
| Reconhecimento de fala, vozes humanas (FLEURS) | erro de palavras 4,2 % de perto e 8,0 % em distância simulada |
| Fala com ruído | 4,0 % limpo; 7,8 % com ruído de 5 dB; 71,6 % com outra pessoa falando no mesmo volume. O filtro GTCRN piorou em quase tudo e continua desligado |
| Comandos informais | digitados 40 de 40; falados por voz sintética 115 de 120 |
| Texto em imagem, objetos, gestos, postura, perguntas sobre imagem | passou |
| Descrição de cenas | 12 fotos: 18 dos 24 objetos citados estão nas marcações; achou 15 dos 17 principais |
| Rosto do dono | reconheceu 200 de 200; **aceitou outra pessoa em 176 de 4.225 (4,2 %)**. Amostra reduzida, 14 pessoas |
| Conversa, memória, instruções | passou |
| Idiomas (modelo de 2B) | certas: inglês 9/10, espanhol 9/10, francês 6/10, crioulo haitiano 3/10 |
| Raciocínio | 30 de 30 com programa, 26 de 30 livre; abstenção correta 4 de 6 |
| Escolha de ferramenta | 24 de 24; resultado certo 9 de 11 |
| Resposta inventada (verificador) | detectou 6 de 10 na metade de verificação, sem falso alarme |
| Busca na biblioteca | 51 de 75 no primeiro resultado, abstenção correta 18 de 20 (validação cruzada) |
| Classificação de imagem | **2 falhas**: as fotos originais não estão no repositório e a amostra refeita dá outro limiar. O limite não foi alterado |

## Não executados

- `IndependentEvalTest` (2): os conjuntos são escritos pelo proprietário.
- `ScreenQaIT` (1): o conjunto de telas não está disponível.
- `IaProBankTest`: banco opcional.

## O que isso significa

- O rosto não serve como trava de segurança. O aplicativo já avisa isso na tela e não desbloqueia nada com ele.
- Com alguém falando junto, o reconhecimento falha.
- O crioulo haitiano não está pronto no modelo de 2B.
- O verificador reduz respostas inventadas, mas não elimina.
