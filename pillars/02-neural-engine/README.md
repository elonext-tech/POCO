# Pilar 02: Neural Engine

Motor de inteligência artificial local para toda a família POCO (C, M, X e F). Status e progresso: `python3 -m orchestration progress --pillar 02`.

O proprietário autorizou **antecipar o desenvolvimento**. O pilar 01 continua com a homologação física pendente, e o 02 só pode ser aprovado depois dele.

| Documento | Conteúdo |
|---|---|
| [spec.md](spec.md) | Especificação do proprietário, resumida por seção |
| [planning.md](planning.md) | Ordem de trabalho, responsáveis e dependências |
| [requirements.json](requirements.json) | 25 componentes, 95 critérios travados |
| [docs/neural/ARCHITECTURE.md](../../docs/neural/ARCHITECTURE.md) | Arquitetura e fluxo de uma inferência |
| [docs/neural/TECHNOLOGY.md](../../docs/neural/TECHNOLOGY.md) | Tecnologias comparadas, versões, licenças e escolha |
| [docs/neural/COMPATIBILITY.md](../../docs/neural/COMPATIBILITY.md) | O que está comprovado e o que depende de aparelho |
| [docs/neural/BENCHMARK.md](../../docs/neural/BENCHMARK.md) | Medições com o ambiente identificado |
| [docs/neural/MATRIX.md](../../docs/neural/MATRIX.md) | Matriz dos 25 componentes |

Código: `neural-core/` (Kotlin puro), `neural/` (Android) e `models/` (modelos pequenos reais).
