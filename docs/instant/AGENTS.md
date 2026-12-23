# Agentes e skills do pilar 03

Agentes são papéis de trabalho na construção do código. Nenhum deles roda no telefone nem faz parte do aplicativo.

| Papel | Agente do projeto | Trabalho | Pode verificar? |
|---|---|---|---|
| Coordenação | poco-master | Contratos, núcleo, integração, amostra, roteiro físico, registro e documentos | Não |
| A: Android | mobile-engineer | Resolver, abertura de aplicativos, lanterna, volume, mídia, links e telas | Não |
| B: linguagem | software-engineer | Normalizador, dicionário, aproximação, catálogo e Fast Intent Engine | Não |
| C: avaliação | udp-testing, agentes distintos dos executores | Sete conjuntos de frases, escritos sem ver a implementação; do terceiro ao quinto, revisados por outro deles antes da medição | Não |
| Auditoria de segurança | udp-security | Tentativa de furar as barreiras, só leitura | Sim |
| Auditoria do pilar | quality-auditor | Conferência dos critérios e das evidências, só leitura | Sim |

No máximo três trabalharam ao mesmo tempo; na operação final, o coordenador e dois. O papel de "Intelligence Engineer" foi exercido por `software-engineer`, porque o `ai-solution-architect` do repositório só planeja e não escreve código.

Tarefas e tempos: `python3 -m orchestration progress --pillar 03`.

## Skills

Na operação final foram lidas e aplicadas, de `.claude/skills/`: android-engineer, mobile-performance, mobile-testing, regression-testing, security-audit e token-optimization. Também foi usada a skill instalada `superpowers:verification-before-completion`. Antes dela, nenhuma skill do repositório havia sido carregada neste pilar.

Context7 foi consultado sobre o LiteRT e as interfaces do Android. Serena não foi usada.
