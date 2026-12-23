# Terceira conferência do Pilar 05 (HEAD 247c41a)

**Resultado:** B5 e N1 a N4 estão corrigidos. Não encontrei regressão GRAVE nem MÉDIA. Há 1 achado novo BAIXO, provado por teste.
- **SR-16.3: SUSTENTADO.**
- **Componentes SR-08 a SR-16: APROVADOS**, sem contar SR-11.4, que exige aparelho físico.
- **Segurança: APROVADA** (SG-003 e SG-006).

Rodei 62 testes direcionados de `:memory-core`: os quatro arquivos de auditoria já existentes, repositório mapeado, cache, KV e pool, mais 1 teste novo. Passaram 61; o novo falha e prova o achado abaixo. Não rodei a suíte completa; o 229/0/0 é informação sua. Não alterei produção nem fiz commit.

## Situação de cada um

| Achado | Situação | Observação |
|---|---|---|
| B5, cópia direta | **Corrigido** | Entregar o arquivo elimina o problema pela interface: não há mais como passar um buffer |
| N1, leituras em repouso | **Corrigido** | Pool, cache e KV soltam o que está parado. O meu teste passa: 0 leituras em 24 h |
| N2, consumidor travado | **Corrigido** | `safely` captura `Exception`, e `busy` é liberado quando há falha. O limite que falhou não é repetido; o consumidor recebe o próximo |
| N3, ultrapassagem na fila | **Corrigido** | Pedido de 0 byte não conta mais |
| N4, valor em uso descartado | **Corrigido** | O cenário provado passa. Resta o achado abaixo |

**Troca do teste do B5: legítima.** O caso antigo não pode mais ser escrito. O substituto cobre início diferente de zero, conteúdo alterado, tamanho errado e buffer mapeado somente leitura.

A janela do M4 que eu tinha apontado também foi fechada: o buffer sai da lista antes da sonda. E o teste do B3 agora exige `peak == 2`.

## Achado novo

**BAIXO: o mesmo valor pode ser descartado duas vezes.** `cache/CostAwareCache.kt`, `put` e `discard`
- **Cenário:** A regrava `v` e solta a trava. B guarda o mesmo `v`, e o teto cai a zero, o que descarta `v`. Em seguida A não consegue guardar, não acha `v` no cache e o descarta de novo.
- **Efeito:** `onDropped` roda duas vezes para o mesmo objeto. É inofensivo se o fechamento puder ser repetido e perigoso com liberação nativa. Exige o mesmo objeto, a mesma chave, concorrência e queda do teto.
- **Variante não provada:** `discard` confere sob a trava e descarta fora dela. Se outra thread guardar `v` nesse intervalo, ele é descartado já guardado.
- **Correção:** documentar que um mesmo objeto não deve ser regravado em paralelo, ou marcar sob a trava os valores em renovação.
- **Teste:** `mesmo valor regravado em paralelo e descartado uma vez so`, em `<cópia da auditoria>/aud6/memory-core/src/test/kotlin/com/elonext/poco/memory/audit/ThirdAuditTest.kt`

## O que procurei e não achei defeito
- **`expire()` nos três:** não solta o que está em uso. O KV é apagado ao sair, e cada reserva volta uma vez.
- **`store` e `seen` no pool:** uma recusa por suspensão devolve o buffer sem reiniciar a contagem de ociosidade.
- **Fechamento em `fromSource`:** o canal, e com ele o arquivo, é fechado em sucesso e em falha do mapa.
- **Receita do KDoc com `createInputStream()` e `startOffset`:** suspeitei de deslocamento dobrado, porque versões novas do Android usam um canal próprio. No bytecode do Android 16, a conferência de limites de `map` trata a posição como absoluta, o que combina com a receita. Não vi a chamada final nem executei em aparelho; vale um teste instrumentado com um asset real.

## Veredito por componente

| Componente | Veredito | Ressalva |
|---|---|---|
| SR-08 | APROVADO | O pico medido fica ausente até alguém chamar `recordPeak` |
| SR-09 | APROVADO | |
| SR-10 | APROVADO | Em NORMAL, a saída pode atrasar até cerca de 30 s |
| SR-11 | APROVADO | SR-11.4 ficou de fora. A integridade vale no instante da conferência |
| SR-12 | APROVADO | Supõe métrica em que maior é melhor, já documentado |
| SR-13 | APROVADO | Falta teste para a limpeza das cópias antigas de tokens |
| SR-14 | APROVADO | A segunda devolução é ignorada em silêncio |
| SR-15 | APROVADO | O dono do recurso esquecido aparece em `leaks()`, não no relatório exportado |
| SR-16 | APROVADO | O descarte repetido, BAIXO, segue aberto |

## Segurança
- **SG-003: SUSTENTADO.** Nenhuma permissão ou dependência nova, e os `gradle.lockfile` continuam iguais aos de `thermal`, salvo o comentário. Os 7 avisos em ferramentas de desenvolvimento precisam constar como limitação. Não refiz a consulta de vulnerabilidades, por falta de rede.
- **SG-006: SUSTENTADO.** Nenhum achado grave aberto. O diff não acrescenta log de produção, rede nem dado pessoal; o novo relatório de ciclos traz só tempos e memória.
- **Seguem abertos, ambos BAIXO:** o repositório aceita qualquer diretório (S1), e `allocations.held()` expõe o dono da reserva (S3).

## Limitações
Não executei testes Android, lint, emulador nem os testes de política em Python. As mudanças em `MemoryHost`, `SystemReserve`, nos avisos do Android e na fila foram só lidas, sem testes novos meus.
