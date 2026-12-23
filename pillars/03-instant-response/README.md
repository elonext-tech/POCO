# Pilar 03: Instant Response

Entende e executa comandos simples em português no próprio celular, sem modelo de linguagem e sem internet, para toda a família POCO (C, M, X e F). Status e progresso: `python3 -m orchestration progress --pillar 03`.

O proprietário autorizou **antecipar o desenvolvimento**. Os pilares 01 e 02 continuam com a homologação física pendente, e o 03 só pode ser aprovado depois deles.

| Documento | Conteúdo |
|---|---|
| [spec.md](spec.md) | Especificação do proprietário, resumida |
| [planning.md](planning.md) | Divisão do trabalho e ordem |
| [requirements.json](requirements.json) | 25 componentes, critérios travados |
| [docs/instant/ARCHITECTURE.md](../../docs/instant/ARCHITECTURE.md) | Arquitetura e fluxo de um comando |
| [docs/instant/INTEGRATION.md](../../docs/instant/INTEGRATION.md) | Como usar, estender e homologar |
| [docs/instant/SECURITY.md](../../docs/instant/SECURITY.md) | O que nunca faz, o que confirma e por quê |
| [docs/instant/COMPATIBILITY.md](../../docs/instant/COMPATIBILITY.md) | Comprovado, previsto e limites do Android |
| [docs/instant/BENCHMARK.md](../../docs/instant/BENCHMARK.md) | Medições com o ambiente identificado |
| [docs/instant/MATRIX.md](../../docs/instant/MATRIX.md) | Matriz dos 25 componentes |
| [instant-core/COMMANDS.md](../../instant-core/COMMANDS.md) | Identificadores e parâmetros dos comandos |

Código: `instant-core/` (Kotlin puro), `instant/` (Android) e `instant-sample/` (aplicativo de teste).
