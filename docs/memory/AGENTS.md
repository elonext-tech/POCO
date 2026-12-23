# Agentes e skills do pilar 05

Agentes são papéis de trabalho na construção do código. Nenhum roda no telefone.

| Papel do pedido | Agente no registro | Trabalho | Pode verificar? |
|---|---|---|---|
| Master Agent (Memory Architect) | poco-master | critérios, contratos, controlador, orçamento, coordenador, integração, medição, registro | Não |
| Android Memory Engineer | mobile-engineer | leitura, classificação, perfis, recuperação e camada Android | Não |
| Neural Memory Engineer | software-engineer | modelos, KV Cache, tensores, recursos nativos e cache | Não |
| Quality & Performance Engineer (testes) | udp-testing | cenários 1 a 22 escritos sem ver a implementação (`scenario/`) | Não |
| Quality & Performance Engineer (auditoria) | quality-auditor, em duas execuções separadas | conferência dos critérios e das correções (`audit/`) | Sim |

No máximo três subagentes ao mesmo tempo, cada um em cópia própria do repositório.

Tarefas e tempos: `python3 -m orchestration progress --pillar 05`.

| Etapa (23/12/2026, UTC) | Horário |
|---|---|
| Início e inspeção | 20:04 |
| Implementação em paralelo e cenários independentes | até 20:28 |
| Primeira auditoria: 3 achados graves, 14 médios | 20:28 a 20:33 |
| Correções e segunda conferência: 8 médios | 20:33 a 20:43 |
| Terceira a sétima conferências, com as correções | 20:43 a 20:55 |
| Emuladores, regressão, medição e registro | a partir de 20:55 |
| Tentativas no Android 11, reprovadas, e fechamento | até 21:39 |
| Causa da falha no Android 11 e repetição nas três versões | depois das 21:39 |

## Skills e plugins

Conferidos na sessão: Context7 (usado para as APIs de memória do Android) e superpowers `verification-before-completion` (aplicada). Os demais nomes do pedido não foram usados: parte não aparece na lista de skills desta sessão e parte não acrescentava nada a este trabalho. Nada foi instalado.
