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
