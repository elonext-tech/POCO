# Agentes

As regras estão em `CLAUDE.md` e valem para qualquer agente ou IA. Limite: **4 agentes simultâneos**, contados pelas tarefas abertas com `task-start`.

| Agente | Papel | Escreve |
|---|---|---|
| `poco-master` | coordena o pilar e escolhe a próxima ação | não |
| `progress-registrar` | lança fatos no registro pelo CLI | só pelo CLI |
| `resource-controller` | evita duplicidade e gasto | não |
| `udp-architecture`, `ai-solution-architect`, `mobile-architect` | planejam | não |
| `mobile-engineer`, `software-engineer` | implementam | sim |
| `udp-testing` | escreve e roda testes | sim |
| `udp-performance` | analisa desempenho | não |
| `mobile-auditor`, `quality-auditor`, `udp-security` | auditam | não; quem coordena salva o relatório e roda `audit-record` |
| `delivery-coordinator` | organiza a entrega | sim |
| `udp-release` | avalia release; sem release nesta fase | não |

Os 12 agentes a partir de `udp-architecture` vieram do AI-LABS (`registry/ai-labs.lock.json` tem commit, licença e hash). `registry/agent-names.json` liga o nome original, com sublinhado, ao nome com hífen usado pelo Claude Code.

Ciclo: planejar, executar, testar, verificar com outro agente, auditar, registrar. O CLI recusa auditoria feita por quem executou no mesmo escopo.
