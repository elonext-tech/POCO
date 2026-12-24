# Agentes e skills do pilar 06

Agentes são papéis de trabalho na construção do código. Nenhum roda no telefone.

| Agente no registro | Trabalho | Pode verificar? |
|---|---|---|
| poco-master | critérios, contratos, controlador, nível, perfis, limites, carregador, políticas, integração, medição e registro | Não |
| mobile-engineer | camada Android, eventos, leitura, estado de carga e restrições | Não |
| software-engineer | consumo, autonomia, energia por tarefa, otimizador, motores, fila e despertares | Não |
| udp-testing | cenários escritos contra os contratos (`scenario/`) | Não |
| quality-auditor, em duas execuções separadas | conferência dos critérios e das correções (`reports/battery/audit/`) | Sim |

A mesma sessão fez os três primeiros papéis. Os testes de cenário e as auditorias ficaram com três subagentes que não escreveram o código, no máximo dois ao mesmo tempo.

| Etapa (UTC) | Horário |
|---|---|
| Busca do trabalho anterior: nada recuperável | 24/12/2026, antes do primeiro commit |
| Critérios, contratos, núcleo, Android e cenários | até o commit 37e60e0 |
| Primeira auditoria: reprovado, 1 achado grave | depois do 37e60e0 |
| Correções e segunda rodada: 2 médios | commit 912ec5c |
| Correções e terceira rodada: só achados baixos | commit 5178317 |
| Correções e quarta rodada: energia e segurança aprovado; controle aprovado com ressalvas | commit 22c9ffe |
| Conferência das provas: motivo de leitura atrasada ausente (BI-04.1), corrigido e conferido | commit b8c79bb |
| Emuladores, medição e registro | depois de cada versão do código |

Tarefas e tempos: `python3 -m orchestration progress --pillar 06`.

## Skills e plugins

Usados na sessão: `checkpoint-recovery` na retomada, Modo Turbo, Economia de Tokens, Entrega Rápida, Context7 para as APIs de bateria do Android e Serena só para o manual de início. As leituras e edições usaram as ferramentas comuns. Nada foi instalado.
