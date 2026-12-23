# Agentes e skills do pilar 04

Agentes são papéis de trabalho na construção do código. Nenhum roda no telefone.

| Papel do pedido | Agente no registro | Trabalho | Pode verificar? |
|---|---|---|---|
| Master Agent | poco-master | critérios, contratos, controlador, hospedeiro, diagnóstico, medição, registro | Não |
| Thermal Architect | mobile-engineer | sensores, previsão, risco e camada Android | Não |
| Performance Engineer | software-engineer | orçamento, governadores, coordenação e recuperação | Não |
| Quality Engineer (testes) | udp-testing | vinte cenários escritos sem ver a implementação | Não |
| Quality Engineer (auditoria) | quality-auditor, em execução separada | conferência dos critérios e das evidências | Sim |

No máximo três subagentes ao mesmo tempo, cada um em cópia própria do repositório e com arquivos exclusivos.

Tarefas e tempos: `python3 -m orchestration progress --pillar 04`.

| Etapa (23/12/2026, UTC) | Horário |
|---|---|
| Início e inspeção | 18:33 |
| Critérios travados e registro válido | 18:37 |
| Implementação em paralelo e cenários independentes | 18:37 a 18:51 |
| Primeira auditoria: 3 achados graves, 8 médios, 12 baixos | até 18:57 |
| Correções com teste | 18:57 a 19:04 |
| Reconferência, regressão dos quatro pilares e auditoria de segurança | 19:04 a 19:14 |
| Emuladores e registro | a partir de 19:14 |

## Skills e plugins

Conferidos na sessão: Context7 (usado para as APIs térmicas do Android), superpowers `verification-before-completion` (aplicada). Serena, Desktop Commander e os demais nomes do pedido não foram usados. "Orquestrador Skills", "Método Engenheiro", "Desempenho Turbo", "Depurador Causa Raiz", "Economia Tokens", "Modo Turbo", "Entrega Rápida", "Segurança Auditor", "Refatorar Seguro", "APK Android Build", "Git Fluxo", "Documentação Changelog" e "Gráficos Dashboard" não aparecem na lista de skills disponíveis desta sessão.
