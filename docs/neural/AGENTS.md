# Agentes e skills do pilar 02

Agentes são papéis de trabalho na construção do código. Nenhum deles roda no telefone nem faz parte do aplicativo.

| Papel | Agente do projeto | Trabalho | Pode verificar? |
|---|---|---|---|
| Coordenação | poco-master | Contratos, núcleo, integração, registro e documentos | Não |
| A | mobile-engineer | Backends LiteRT, GPU, NPU, rotinas ARM, provas no emulador | Não |
| B | ai-solution-architect | Modelos reais, leitor TFLite, CPU de referência, precisão, quantização | Não |
| C | quality-auditor | Testes adversariais, auditoria de segurança e revisão dos critérios | Sim, porque não executou trabalho do pilar |

No máximo três agentes trabalharam ao mesmo tempo, cada um em uma worktree própria. Tarefas e tempos estão no registro (`python3 -m orchestration progress --pillar 02`).

## Skills

As skills disponíveis no repositório ficam em `.claude/skills/`, com origem e hash em `registry/ai-labs.lock.json`. Da lista pedida pelo proprietário, estas **não existem** no repositório com o nome citado e por isso não são declaradas como usadas: model-routing, llm-evaluation, memory-leak-profiling, contract-testing, context-engineering e concurrency-engineering.

| Skill | Situação |
|---|---|
| android-engineer, mobile-performance, performance-engineering, supply-chain-security, security-audit, regression-testing | Lidas na fase de revisão e aplicadas: repetição dos testes de concorrência, medição física só em pacote minificado, dispersão registrada, dependência vulnerável substituída |
| automated-testing, checkpoint-recovery, token-optimization, software-architecture, mobile-testing, mobile-privacy-permissions | Existem, mas não foram carregadas neste pilar |
| Orquestrador Skills, Método Engenheiro, Desempenho Turbo, Economia Tokens, Depurador Causa Raiz, Segurança Auditor, APK Android Build, Refatorar Seguro, Revisor Analista, Documentação Changelog, Entrega Rápida | Não existem no repositório com esses nomes; não foram usadas |
| Context7 | Usado para confirmar a API do LiteRT, a da NPU e a do quantizador |
| Serena | Disponível, não usada: o código do pilar é novo e a busca textual bastou |
