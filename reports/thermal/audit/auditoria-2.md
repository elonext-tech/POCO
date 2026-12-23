# Reconferência da auditoria do pilar 04 (commit e683b2b)

**Veredito:** os 3 achados graves e os 8 médios estão corrigidos no uso previsto. Sobram 3 achados novos, todos de gravidade baixa. Dos 90 critérios executáveis, considero 89 cumpridos e 1 não cumprido: **TC-24.2**, porque o custo do monitor ainda não foi publicado.

**Correção do meu relatório anterior:** escrevi "13 provas falharam e 2 passaram". O certo é **12 falharam e 3 passaram**. Os achados não mudam.

**Como conferi**
- Rodei a suíte inteira de `:thermal-core` em cópia separada, já removida: 209 testes, sendo 191 do repositório e 18 meus. Os 191 passaram.
- As 12 provas que falhavam agora passam. Uma delas (M7) travou na primeira execução por erro meu: o coletor reagia a cada mudança que ele mesmo causava. Com reação única, passou.
- Os 3 testes que ainda falham são meus e correspondem aos achados novos.
- Módulo Android, emulador e aparelho: **só leitura**, não executei nada.
- Provas em `/tmp/claude-0/s/417590030290/scratchpad/Audit2Test.kt`.

## 1. Situação dos achados

| Achado | Situação | Conferência |
|---|---|---|
| G1 consulta antiga apaga evento | Corrigido | prova |
| G2 falta de leitura como esfriamento | Corrigido, rodando e parado | 2 provas |
| G3 evento desconhecido engolido | Corrigido | prova |
| M1 GPU e NPU voltam cedo | Corrigido | prova |
| M2 reinício a frio punido | Corrigido, 6 ciclos | prova |
| M3 redução dupla | Corrigido quando os dois lados têm o mesmo nível; resta N1 | prova em 3 níveis |
| M4 sondagem recusa comando | Corrigido via `ThermalHost`: 0 de 500.000 | prova |
| M4 com engine direto | **Aberto e documentado**: 8.292 e 17.400 recusas em 500.000, sob disputa forçada | medição |
| M5 interrupção perdida | Corrigido | prova |
| M6 suspensão com controlador parado | Corrigido | prova |
| M7 coletor sob a trava | Corrigido | prova |
| M8 aviso de emergência fora de ordem | Corrigido | leitura e teste de carga |
| B1 | Corrigido | prova |
| B2 | Corrigido, sem teste próprio | leitura |
| B3 | Parcial: um host por engine; após `close()` a política congela, agora documentado | leitura |
| B4, B6, B7, B8, B9 | Corrigidos | leitura |
| B5, B10, B12 | Corrigidos; B12 trouxe N3 | testes do repositório e leitura |
| B11 | Corrigido só na cópia de trabalho; `docs/thermal/*` ainda não está gravado | leitura |

- **Teste de carga:** 30 rodadas, 4 threads misturando eventos, consultas, `stop/start`, `begin` e suspensões. Sem impasse nem ouvinte vazado, e com estado final correto.
- **O teste "M8" do repositório é fraco:** ele já passa o nível atual, então não reproduz o aviso atrasado.
- **A frase nova do `SECURITY.md` sobre o Instant Response tentar de novo é verdadeira:** `InstantEngine.kt:357-363` repete a admissão.

## 2. Achados novos (todos baixos, reproduzidos)

**N1. Redução ainda dobra quando o estado informado é pior que o nível do controlador.** `governor/ThermalBudgetGovernor.kt:26-28`
- A proteção compara o texto do motivo, que inclui o nível. Com o host em MODERATE e SEVERE informado: 409 MB pelo caminho único, 245 MB passando pelos dois.
- Pode ocorrer por instantes, antes de o evento chegar, ou de forma contínua com o controlador parado e o aparelho quente.
- O erro é para o lado seguro, mas a frase nova do `INTEGRATION.md`, "usado junto, não reduz duas vezes", não vale sempre.
- **Correção:** calcular sobre a política original, ou restringir a frase ao mesmo nível.

**N2. Nível alto pode ficar preso em repouso.** `ThermalController.kt:355` (condição de `STATUS_POLL_MS`)
- **Exige tudo junto:** sem ouvinte, sem margem, sem leitura de bateria e uma falha passageira de `status()` em ELEVATED ou acima.
- A condição `level.severity > 0 && readings.status != null` encerra as consultas. `heavy()` é recusado antes de chamar `begin()`, então ele mesmo não destrava.
- **Prova:** 1 hora depois de o serviço voltar com NONE, ainda CRITICAL. Com bateria disponível, voltou a NORMAL.
- `refresh()`, `begin()` ou reiniciar destravam.
- **Correção:** continuar consultando enquanto `level.severity > UNKNOWN.severity`, mesmo sem leitura.

**N3. A escolha explícita do aplicativo é desfeita na sessão de dicas.** `governor/CpuGovernor.kt`, `SafeSession.follow()`
- Com o aparelho frio, `preferEfficiency(true)` seguido de `report()` envia `false`. Sequência observada: `[true, false]`.
- **Correção:** guardar o pedido do aplicativo e usar `pedido || quente`.

## 3. Tabela final (só critérios executáveis)

| TC | Veredito |
|---|---|
| 01 | APROVADO |
| 02 | APROVADO por leitura do Android |
| 03 | APROVADO, parte Android por leitura; ressalva N2 |
| 04 | APROVADO |
| 05 | APROVADO, parte Android por leitura |
| 06 a 11 | APROVADO |
| 12 | APROVADO, ressalva N1 |
| 13 | APROVADO, ressalva N3 |
| 14 a 16 | APROVADO |
| 17 | APROVADO via `ThermalHost`; ressalva para o engine direto |
| 18 a 21 | APROVADO |
| 22 | APROVADO por leitura do Android |
| 23 | APROVADO |
| 24 | **PARCIAL: falta 24.2** |
| 25 | APROVADO |

### CUMPRIDOS (89)
- **TC-01:** 01.1, 01.2, 01.3, 01.4
- **TC-02:** 02.1, 02.2, 02.3
- **TC-03:** 03.1, 03.2, 03.3, 03.4
- **TC-04:** 04.1, 04.2, 04.3
- **TC-05:** 05.1, 05.2, 05.3
- **TC-06:** 06.1, 06.2, 06.3, 06.4
- **TC-07:** 07.1, 07.2, 07.3, 07.4
- **TC-08:** 08.1, 08.2, 08.3, 08.4
- **TC-09:** 09.1, 09.2, 09.3
- **TC-10:** 10.1, 10.2, 10.3
- **TC-11:** 11.1, 11.2, 11.3, 11.4
- **TC-12:** 12.1, 12.2, 12.3, 12.4
- **TC-13:** 13.1, 13.2, 13.3
- **TC-14:** 14.1, 14.2, 14.3, 14.4
- **TC-15:** 15.1, 15.2, 15.3
- **TC-16:** 16.1, 16.2, 16.3, 16.4
- **TC-17:** 17.1, 17.2, 17.3, 17.4
- **TC-18:** 18.1, 18.2, 18.3, 18.4
- **TC-19:** 19.1, 19.2, 19.3, 19.4
- **TC-20:** 20.1, 20.2, 20.3
- **TC-21:** 21.1, 21.2, 21.3, 21.4
- **TC-22:** 22.1, 22.2, 22.3
- **TC-23:** 23.1, 23.2, 23.3, 23.4
- **TC-24:** 24.1, 24.3
- **TC-25:** 25.1, 25.2, 25.3, 25.4

**Condição:** 02.1, 02.2, 02.3, 03.2, 03.3, 03.4, 05.1, 13.3, 22.1 e 22.2 dependem da camada Android. Só registre se a sua execução de `:thermal:testDebugUnitTest` passar.

### NÃO CUMPRIDO (1)
- **24.2:** o custo é medido em teste, mas não está publicado. Não existe `host.json` em `reports/thermal` nem número em `docs/thermal`. Rode com `-Ppoco.thermal.report=…` e grave o arquivo, rotulado como computador; isso basta.

### Aguardando aparelho físico (10)
02.4, 04.4, 05.4, 09.4, 10.4, 13.4, 15.4, 20.4, 22.4, 24.4.

### Critérios que eu tinha listado como não comprovados
- **Agora com teste adequado:** 01.4, 03.4, 07.1, 07.4, 11.3, 14.1, 14.3, 17.2, 21.2, 21.4, 24.1 e 25.3.
- **17.3:** cumprido por estrutura. `instant-core` só depende de `:core`, então o caminho rápido não tem como carregar modelo; o teste existente cobre os sensores.
- **20.1:** cumprido para memória, simultaneidade, threads e trabalho pesado. Prazo, contexto, tamanho da resposta e pausas seguem o nível; o texto novo do `ARCHITECTURE.md` diz isso corretamente, mas ainda precisa ser gravado.

**Antes de registrar:** gravar os documentos e publicar 24.2. N1 a N3 não bloqueiam. Se forem corrigidos, o código muda e precisa de nova execução da suíte.
