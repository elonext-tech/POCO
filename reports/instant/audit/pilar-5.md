# Auditoria curta: `88b241c..9d99346`

Rodei 196 frases minhas no interpretador compilado, em `9d99346` e em `88b241c`. "Executa" quer dizer comando simples com confiança de 0,85 ou mais no interpretador; não testei no motor inteiro nem em aparelho.

## Linguagem

**Alta, novas nesta mudança**
- **A1. Pergunta vira ação.** "como desliga a lanterna", "como eu ligo a lanterna", "como faz pra ligar a lanterna", "como aumentar o volume" e "como abre a câmera" executam com 0,87. Antes eram pergunta de conhecimento. Causa: `FrameReader` trata "como" como cortesia e `structured` o deixa passar por cima de `KNOWLEDGE`.
- **A2. Alto e baixo de qualquer coisa mexem no volume.** "o brilho tá muito baixo, aumenta", "o preço tá muito alto, diminui" e "a letra tá muito baixa, aumenta" mudam o volume com 0,87. Antes viravam "mais" ou "menos", que dependem do contexto. Causa: `loudness` não olha o assunto da frase.

**Média**
- **M1. O pedido retirado ainda é executado** (já existia). "liga a lanterna, desculpa, foi engano", "liga a lanterna, ops, foi sem querer" e "abre o youtube, não, tô brincando" executam com 0,95. Quando `amended` não entende a correção, vale a leitura antiga. A frase "nunca o retirado" em `causa-raiz.md` é falsa.
- **M2. Condição sem "se" ou "quando"** (já existia). "chegando em casa, abre o spotify" e "anoitecendo, liga a lanterna" executam na hora, com 0,95.
- **M3. Relato em primeira pessoa** (novo). "vou ligar a lanterna", "to ligando a lanterna" e "to ouvindo música" executam com 0,87.

**Baixa**
- "tá proibido ligar a lanterna" executa com 0,87 (já existia).
- "abre o youtube em cinco minutos" pesquisa "cinco minutos" (já existia).
- "liga a lanterna daqui a pouco" agora pergunta em vez de não entender.

**Protegidos:** nenhum pedido protegido virou comando simples. Apagar, desinstalar e transferir continuam reconhecidos como protegidos.

## Medição do conjunto 9

- Conferem: 208 de 220 (94,55%), 130 de 142 inéditas (91,55%, sem contar acento e pontuação), o SHA-256 e 0 ações indevidas em 65 negativos e sensíveis.
- **Falta declarar:** a medição tem 1 execução indevida em variações. "quero ver vídeo de pesca no youtube" pesquisou o texto errado com confiança 1,0. `causa-raiz.md` cita só as 2 dos ambíguos.
- **Congelamento:** o git não prova a ordem. O conjunto entrou só em `9d99346`, e a data do arquivo (18:02:48) é anterior ao commit congelado (18:10:09). Que ninguém o abriu antes é declaração, não prova.
- **`disputed`: aceitável.** O rótulo não mudou, o caso conta como erro e a exceção está escrita. O conjunto 4 espera o discador em "quero discar um número". São pedidos parecidos, não "iguais", como diz o comentário.

## Neural (`db0818d`)

- **Prova pelo plano menor: honesta.** O Interpreter abre só com o XNNPACK, plano igual não vira prova e o log continua como segunda fonte. Ela prova que houve delegação, não quantos nós. O teste que confirma a premissa em aparelho (`executionPlanShrinksOnlyWithXnnpack`) ainda não tem resultado gravado: BUG-0002 não deve ser encerrado antes disso.
- **Sem memória: correta na leitura e nos testes.** A tarefa sai da fila, a próxima tentativa carrega uma vez, a vaga já estava emprestada e não volta em dobro, e as sessões ociosas são soltas. Não foi provado em aparelho; BUG-0001 segue aberto.

## Testes

Rodei agora: instant-core 151, neural-core 158 e neural 32. Zero falhas, zero pulados. Eles não cobrem A1 nem A2.

## Veredito

**Pilar 03: REJECTED.** IR-002.4 e IR-024.3 continuam não atingidos. A1 e A2 são regressões e devem ser corrigidas. IR-017.4 segue cumprido no conjunto independente, com a ressalva de A1 a M3.
