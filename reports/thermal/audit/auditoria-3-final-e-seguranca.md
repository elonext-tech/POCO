# Conferência final do pilar 04 (34153cf + mudança não gravada no teste de homologação)

Conferi por leitura, pelos resultados já gravados (`thermal-core` 192/0 falhas, `thermal` 32/0) e rodando só `tests.policy.test_project_policy` (9, OK). Não rodei Gradle, lint nem emulador nesta rodada.

**N1, N2 e N3: resolvidos.** N2 e N3 têm código correto e teste; a frase de N1 agora diz "no mesmo nível". A mudança não gravada só move os logs para antes das asserções.

## 1) TC-24.2: CONFIRMADO
- `host.json` traz `limits()` com mediana de 154 ns e P95 de 179 ns, e `refresh()` com 6,2 µs e 16 µs, 200 amostras cada, rótulo `HOST_JVM`, energia e temperatura nulas. `BENCHMARK.md` bate com o arquivo, mas **precisa ser gravado**.
- Ressalva: `"sdk": 36` vem da plataforma simulada, não de um Android. Diga isso no documento.
- O ensaio no emulador, sob carga, deu `refresh()` com mediana de 60 ms e P95 de 132 ms. Não é número de POCO, mas recomendo orientar a chamar `start()`, `refresh()` e `begin()` fora da thread principal.

## 2) Controle de regex: ACEITO, com um ponto cego pequeno
- Continua pegando `\{x}`, `a}`, `{a` e `${x}b}`, com teste próprio.
- Quando a interpolação tem aspas dentro, o trecho depois delas não é examinado. Antes também não era lido, mas o padrão sempre reprovava. Hoje há um único caso, `FrameReader.kt:31`; li o resto (`)$ENDING`) e não há chave solta.

## 3) Parecer de segurança
**Grave: nenhum. Média: nenhuma.**

**Baixas** (S1 a S3 exigem código já dentro do aplicativo):
- **S1. Integridade dos limites:** `ThermalBudgetGovernor.kt:26-28` reconhece "já reduzido" por um texto em `restrictions`. Uma política com esse texto forjado escapa do corte percentual de memória e prazo. Simultaneidade, trabalho pesado, prioridades e aceleradores continuam limitados. Correção: marca interna em vez de texto.
- **S2. Emergência:** `EmergencyGuard.onLevel(level)` é público. Quem chamar com CRITICAL cancela as tarefas e bloqueia novas até a próxima mudança de limites. Chamar com NORMAL não libera trabalho pesado, porque `maxHeavy` ainda barra. Correção: tornar interno.
- **S3. Negação de serviço:** a fila de `ResourceCoordinator.acquire` e os registros de `begin()` não têm teto, e `suspendGpu` aceita até 24 h. A fila de segundo plano tem limite.
- **S4. Controle ausente:** `test_project_policy.py` não cobre o manifesto do `thermal`. Um teste barra `uses-permission`, mas nada barra componente exportado no futuro.
- **S5. Rastreabilidade:** o ensaio do emulador cita o commit 34153cf, mas a árvore tem o teste alterado e não gravado. Se ele foi feito depois da mudança, o APK de teste não é exatamente o desse commit. Grave e refaça, ou anote.

**Verificado sem achado:**
- **Permissões e componentes:** o manifesto final de release só tem `uses-sdk` 27.
- **Root, comandos e reflexão:** nenhum no código dos dois módulos, com teste que recusa.
- **Dados pessoais:** diagnóstico e log levam só níveis, limites, margem, bateria e contagens. Nome de trabalho não é exportado. O log existe só no teste instrumentado. O roteiro usa modelo e código do aparelho para identificá-lo; o número de série é só argumento de conexão e não aparece no resumo do ensaio.
- **Dependências:** `runtime` sem vulnerabilidade conhecida em 23/12/2026. As listadas são só de desenvolvimento.

**Veredito de segurança: APROVADO, com ressalvas baixas.**

## Veredito final, só do que é executável aqui
**APROVADO: 90 de 90 critérios executáveis cumpridos**, desde que `BENCHMARK.md` e a mudança do teste sejam gravados. Os critérios da camada Android se apoiam nos seus resultados e na minha leitura.

**Não é homologação:** 02.4, 04.4, 05.4, 09.4, 10.4, 13.4, 15.4, 20.4, 22.4 e 24.4 aguardam aparelho físico. O ensaio do emulador não prova nenhum deles: completou 1 bloco e teve 127 recusas. Gate e aprovação seguem com o proprietário.

Mexer em S1 a S3 altera o código e pede nova execução da suíte.
