# Agentes e skills do pilar 03

Agentes são papéis de trabalho na construção do código. Nenhum deles roda no telefone nem faz parte do aplicativo.

| Papel | Agente do projeto | Trabalho | Pode verificar? |
|---|---|---|---|
| Coordenação | poco-master | Contratos, núcleo, integração, amostra, roteiro físico, registro e documentos | Não |
| A: Android | mobile-engineer | Resolver, abertura de aplicativos, lanterna, volume, mídia, links e telas | Não |
| B: linguagem | software-engineer | Normalizador, dicionário, aproximação, catálogo e Fast Intent Engine | Não |
| C: avaliação | udp-testing, quatro agentes distintos | Cinco conjuntos de frases, escritos sem ver a implementação; do terceiro em diante, revisados por outro deles antes da medição | Não |
| Auditoria de segurança | udp-security | Tentativa de furar as barreiras, só leitura | Sim |
| Auditoria do pilar | quality-auditor | Conferência dos critérios e das evidências, só leitura | Sim |

No máximo três trabalharam ao mesmo tempo. O papel de "Intelligence Engineer" foi exercido por `software-engineer`, porque o `ai-solution-architect` do repositório só planeja e não escreve código.

Tarefas e tempos: `python3 -m orchestration progress --pillar 03`.

## Skills

Nenhuma skill do repositório foi carregada especificamente neste pilar. As disponíveis e ligadas ao tema (android-engineer, automated-testing, mobile-testing, mobile-performance, mobile-privacy-permissions, security-audit, supply-chain-security, regression-testing, checkpoint-recovery, token-optimization) ficam em `.claude/skills/`. Modo Turbo, Economia de Tokens e Entrega Rápida orientaram o ritmo da sessão. Context7 e Serena não foram usados: o código só usa interfaces do Android e bibliotecas já presentes no projeto.
