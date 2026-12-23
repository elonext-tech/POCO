# Decisões técnicas do Instant Response

| Decisão | Motivo | Alternativa recusada |
|---|---|---|
| Regras, grafo de frases e dicionários em JSON | Resultado sempre igual, explicável, sem modelo na memória | Modelo de linguagem local: centenas de MB para tarefas fechadas |
| Aproximação própria, por distância de edição e som | Poucas linhas, ajustada ao português e limitada a palavras do catálogo | Biblioteca externa: mais tamanho e licença sem ganho |
| Núcleo em Kotlin puro | Testes no computador em segundos; o Android fica só na ponta | Tudo no módulo Android |
| `kotlinx.serialization` e corrotinas | Já usadas pelos pilares 01 e 02; nenhuma dependência nova | Outra biblioteca de JSON |
| `<queries>` por aplicativo com ícone | Abre qualquer aplicativo pelo nome | `QUERY_ALL_PACKAGES`: permissão ampla, restrita na loja |
| Telas oficiais para Wi-Fi e Bluetooth | O Android não deixa um aplicativo comum mudar essas chaves | Serviço de acessibilidade ou Shizuku: contornaria a proteção |
| Contas por gramática fechada com `BigDecimal` | Resultado exato e nenhum código executado | `ScriptEngine` ou expressão livre |
| Neural Engine só por contrato | O caminho rápido nunca carrega o LiteRT | Dependência direta do pilar 02 |
| Baseline Profile não incluído | O ganho não pode ser medido sem aparelho; perfil sem medição seria palpite | Gerar no emulador e supor o resultado |

Versões em `gradle/libs.versions.toml`, travadas por `gradle.lockfile`. SBOM, licenças e vulnerabilidades em `reports/instant/`.
