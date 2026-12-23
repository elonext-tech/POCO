# Causa raiz dos erros de linguagem (IR-002.4)

Fonte: falhas da primeira medição dos conjuntos 2 a 9. A separação foi feita por regra sobre a resposta do motor e o texto, não caso a caso. O conjunto 1 não tem lista de falhas guardada.

| Categoria | Erros | Parte |
|---|---|---|
| Estrutura: verbo e objeto conhecidos em combinação não prevista (não entendido) | 43 | 24% |
| Estrutura: mais de uma oração, motivo ou objeto antes do verbo (não entendido) | 40 | 22% |
| Erros fonéticos e de transcrição | 40 | 22% |
| Ambiguidade (perguntou sem precisar) | 17 | 9% |
| Intenção incorreta (outro comando) | 14 | 8% |
| Contexto ("de novo", "mais", "cancela") | 9 | 5% |
| Valores e parâmetros (comando certo, valor diferente) | 8 | 4% |
| Valores e parâmetros (valor não encontrado) | 8 | 4% |
| Negação | 3 | 2% |
| **Total em variações e transcrições** | **182** | |
| Fora das variações, sem ação indevida | 65 | à parte |
| Falso positivo (ação indevida em negativo, sensível ou ambíguo) | 6 | à parte |

**Causa.** O catálogo reconhece frases inteiras: cada comando tem moldes, e um molde novo só existe se alguém o escreveu. Verbo conhecido com objeto conhecido, em ordem ou com conversa que nenhum molde prevê, virava "não entendi". Por isso cada conjunto novo trazia erros novos do mesmo tipo.

**Mudança.** `FrameReader` lê ação, objeto e valor separados, em qualquer ordem, quando o catálogo não entendeu. Só gera comandos simples; com palavra desconhecida ou outra oração, o motor pergunta antes. Negação, condição, adiamento, relato e outro sujeito descartam a leitura. A correção falada ("abre o zap... não, abre o instagram") passou a usar o pedido final. Se o que vem depois da correção não é outro pedido ("desculpa, foi engano"), o motor pergunta antes.

**Resultado no conjunto 9**, reservado, escrito por outro agente e medido uma vez com a linguagem congelada em `6a20b40` (SHA-256 `1d99726850acaa521c6925653a6b4ee6493a5b95c2ea15039eddd0f6bf416036`):

- 94,55% em variações e transcrições (208 de 220), para 98%. **Não atingido.**
- 78 dessas 220 frases já existiam, iguais, em conjuntos anteriores. Nas 142 inéditas: 91,55% (130 de 142). É o número mais fiel à generalização.
- 0 ações indevidas em 65 negativos e sensíveis; 2 em 15 ambíguos ("disca um número aí" abre o discador vazio; "pesquisa um lugar no mapa" buscava "lugar").
- Em variações, 1 ação indevida: "quero ver vídeo de pesca no youtube" buscou "vídeo de pesca" em vez de "pesca". E "abre o spotify pra eu ouvir um som" sugeria o painel de som, com pergunta antes.
- O congelamento é declarado, não provado pelo git: o conjunto entrou no repositório no commit seguinte à medição.

**Auditoria independente** (`reports/instant/audit/pilar-5.md`): em `9d99346` a leitura nova executava perguntas ("como desliga a lanterna"), relatos ("vou ligar a lanterna") e confundia o assunto ("o brilho tá baixo, aumenta" mudava o som). Tudo isso foi corrigido depois, com teste, e ainda não foi reauditado.

As correções feitas depois dessa medição são desenvolvimento: 96,36% no próprio conjunto 9 não prova nada.

**O que ainda falta entender:** aplicativo citado sem verbo ou antes dele ("o app da uber, pode abrir?"), valor em outra oração ("preciso levantar às oito, me acorda"), nome mais número na ligação e verbos fora da lista de ações.
