# Planejamento

| Frente | Agente | Componentes |
|---|---|---|
| Coordenação, núcleo e integração | poco-master | IR-001, 012, 015 a 023, 025 |
| A: Android | mobile-engineer | IR-007 a 011, 013 |
| B: linguagem | software-engineer | IR-002 a 006, 014 |
| C: avaliação independente | udp-testing | conjuntos de `tests/instant/` e IR-024 |
| Auditoria | quality-auditor, udp-security | não executam trabalho do pilar |

Limite de três subagentes ao mesmo tempo. São ferramentas de desenvolvimento: nenhum roda no celular.

Ordem: contratos; critérios; Android, linguagem e avaliação em paralelo; núcleo; integração; emulador; auditoria; correções; documentos.

O proprietário indicou um Intelligence Engineer para a linguagem. O agente `ai-solution-architect` do repositório só planeja e não escreve código; por isso a execução ficou com `software-engineer`.
