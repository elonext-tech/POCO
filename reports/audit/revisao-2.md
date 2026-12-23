# Revisão independente 2: vínculo de evidências e correções

Auditor: agente sem participação na implementação, somente leitura. O relatório foi salvo por quem coordena, a partir dos pareceres entregues. Continua `reports/audit/criterios.md` (rodadas 1 a 4).

**Escopo: critérios, não o pilar.** O pilar não está aprovado: faltam os critérios físicos.

## Rodada 5 (commit 299f3b6)

- Diff e0d23dd..299f3b6: correto. Publicar antes de gravar resolve a ressalva da rodada 4 e o teste novo prova isso.
- Vínculo critério, código, teste e evidência conferido nos 84 critérios. Ressalvas aplicadas: `policy` em PE-001.6 e PE-002.4, rotinas nativas em PE-004.1 e PE-004.2, `PocoEngineTest` em PE-022.2, script de repetição em PE-015.1, limitações em PE-009.2 e PE-012.2.
- Resíduo de gravidade baixa, por leitura: cancelar logo após `registry.replaceAll` e antes do fim do escopo ainda deixa o registro mais novo que o snapshot até o próximo `initialize()`.

## Defeito achado pela execução na API 30

O driver Vulkan da imagem `default` da API 30 devolveu `VK_SUCCESS` em `vkMapMemory` com endereço não mapeado, e a sonda derrubou o processo (SIGSEGV em `memset`). A imagem ATD, usada antes, não mostrava o problema.

- Correção em 056d2c9: `isMapped` consulta o kernel com `mincore` antes de tocar no endereço; o resultado passa a ser DRIVER_FAILURE.
- Prova refeita pelo auditor fora do repositório: 28 casos sem falha; sem `isMapped`, SIGSEGV; conferindo só a primeira página, SIGSEGV.
- Limites: endereço mapeado sem permissão de escrita ainda causaria queda, e outro defeito do driver pode encerrar o aplicativo uma vez. Depois o marcador impede a repetição, e a abertura normal não aciona drivers.

## Procedimento físico (`tools/homologation/physical.py`)

| Nº | Achado | Situação |
|---|---|---|
| C1 | PG-009 passava com outros critérios reprovados | corrigido e testado |
| C2 | ensaio em emulador podia sair como PASS | corrigido e testado |
| C3 | tela apagada desligava o monitor sem invalidar a medição | corrigido |
| C4 | bateria ausente contava como medida | corrigido e testado; ganhou linha de base |
| C5 | `repeat_sample.sh` contou a mesma execução duas vezes na API 27 | corrigido; amostras refeitas |
| C6 | JSON anterior podia ser relido | corrigido |
| C7 | identidade incerta podia homologar o X8 Pro | corrigido e testado |
| C8 | APK de outro commit era aceito | corrigido |
| C9, D3 | falha ou ausência de Vulkan não impedia PG-009 | corrigido e testado |
| C10 | recusa de `pm clear` no HyperOS aparecia tarde | mensagem clara e guia atualizado; não testado no HyperOS |
| C11 | zero testes contava como sucesso em `instrument.sh` | corrigido |
| C12 | outros aparelhos virtuais não eram reconhecidos | corrigido no script |
| C13, D2 | relatório de casos aceitava XML antigo | corrigido; testes reexecutados em 056d2c9 |
| D1 | Android 16 informa `appId=`, não `userId=`: a medição de bateria falharia sempre | corrigido e testado nos dois formatos |
| D4, D5, D6 | duração mínima, erro do `git` e commit no `native.json` | corrigidos |

## Rodada final (código 056d2c9)

**84 critérios avaliados: 83 VERIFIED e 1 NÃO VERIFIED (PE-015.1). O pilar continua sem aprovação.**

As APIs 27, 30, 36 (16 KB), 36 ATD (4 KB) e 37 têm 10 PASS, nenhum FAIL e `OK (10 tests)`, com o mesmo commit e o mesmo APK.

| Critério | Parecer | Limite |
|---|---|---|
| PE-002.1 | VERIFIED | Sob lentidão forte o perfil não é salvo |
| PE-002.4, PE-009.1, PE-020.1, PE-020.3, PE-021.1 | VERIFIED | Consumo real de bateria continua em PE-020.2, bloqueado |
| PE-005.1 | VERIFIED | Outro defeito de driver ainda pode encerrar o aplicativo uma vez |
| PE-005.2 | VERIFIED | Na API 36, motor e controle têm 35 descritores cada, do emulador. Após travamento do driver, 6 objetos ficam retidos uma vez por processo |
| PE-009.2 | VERIFIED | APIs 36 e 37 só em emulador |
| PE-012.2 | VERIFIED | x86_64 carregada em 16 KB e 4 KB; da arm64 só o alinhamento do ELF |
| **PE-015.1** | **NÃO VERIFIED** | A variação está registrada, mas o resultado não se reproduz |

**PE-015.1.** `CPU_BASIC` e "referência Kotlin" são a mesma função e diferem até cerca de 25 vezes (API 37: 21226, 438923 e 21296 ns). Causa provável, não provada: aquecimento insuficiente em `BoundedBenchmark` (20 aquecimentos, 200 medições). A rodada 5 de `criterios.md`, de outro auditor, viu a mesma instabilidade e manteve VERIFIED. A divergência fica registrada e vale o parecer mais rigoroso. Correção sugerida: definir o limite de variação, aumentar o aquecimento no aplicativo de diagnóstico e refazer a amostra.

**PE-009.2 em `criterios.md`** aparece como NOT_VERIFIED porque aquela rodada examinou 299f3b6. As execuções em 056d2c9 resolvem o ponto.

### Tentativas reprovadas

`instrumented-api37-lento.txt` (9/1) e `instrumented-api36-16kb-lento.txt` (7/3) foram mantidas e registradas. A repetição não mudou código nem teste. Causa mais provável: emulação sem KVM estourando os limites de 3 s e 10 s. Não está provada para essas duas execuções, porque os arquivos não registram TIMEOUT e na API 36 várias condições mudaram juntas. Não foi achado defeito de correção, mas há uma fragilidade: sob carga forte, a abertura pode não identificar o aparelho nem salvar o perfil.

`sample-api37-descartada.json` não conta: outro teste rodou ao mesmo tempo.

Ajustes só no ambiente de emulação: `ro.hw_timeout_multiplier=20` nas APIs 36 e 37, animações zeradas, aplicativos do Google desativados e 6 GB de memória na 36 de 16 KB, `adb root` na 30 para ler o resultado do aplicativo.

### Ensaio do procedimento físico

Completo na API 30: 10/10, monitor de 302 s e os 6 critérios como NOT_PHYSICAL. Falta ensaiar no Android 16, onde o formato `appId=` e a saída de bateria só foram testados com texto sintético.

### Riscos a acompanhar

- PG-002: a abertura em cache relê memória e armazenamento, com uma gravação pequena. Pode ameaçar o P95 de 50 ms no aparelho.
- O JSON de repetição não diz quais componentes ficaram NOT_EVALUATED (de 2 a 4).
