# Relatório de segurança

Escopo: código do pilar 01 neste repositório. Revisão independente com 11 achados, todos corrigidos com teste de regressão (`reports/audit/revisao-1.md`).

## Superfície

| Item | Situação |
|---|---|
| Permissões do AAR | somente `ACCESS_NETWORK_STATE` |
| Componentes exportados pelo AAR | nenhum |
| Rede | o engine não abre conexões; nada é enviado |
| Dados pessoais | IMEI, série, MAC, Android ID e contas nunca são lidos; textos de diagnóstico passam por máscara |
| Câmera e microfone | apenas presença declarada; nunca abertos |
| Perfil salvo | diretório privado, fora do backup |
| Aplicativo de diagnóstico | o atalho por ADB exige `android.permission.DUMP`; demais aberturas pedem consentimento |

## Ameaças e controles

| Ameaça | Controle | Teste |
|---|---|---|
| Catálogo adulterado | SHA-256 no pacote; atualização só com ECDSA P-256 e versão maior, conferida de novo a cada abertura | `CatalogTest`, `SignedCatalogUpdateTest`, `PocoEngineTest` |
| JSON hostil | limite de tamanho, schema fechado, profundidade e mutações aleatórias | `CatalogTest`, `SnapshotCodecTest` |
| Driver que derruba o processo | marcador em disco antes da operação; não repete no mesmo sistema | `AndroidProvidersTest` |
| Instrução não suportada (SIGILL) | despacho por HWCAP e cpu_features; objetos com extensões isolados | matriz QEMU com controle negativo |
| Esgotamento de recursos | limites absolutos, tempo máximo e disjuntor | `ResourcePolicyTest`, `SafeFallbackTest` |
| Saída de dados para backend externo | exige autorização e é sempre a última opção | `RuntimeSelectorTest` |

Endurecimento nativo: RELRO, BIND_NOW, pilha não executável, símbolos ocultos. ASan e UBSan sem falhas.

## Dependências

Fonte: `reports/sbom.cdx.json` e `reports/vulnerabilities.json` (base OSV, data no arquivo).

- 12 componentes no que é distribuído, todos Apache-2.0, sem vulnerabilidade conhecida.
- 8 avisos em 5 ferramentas de compilação e teste (guava, wire, commons-lang3, httpclient, bouncycastle). Não entram no AAR; atualizar quando o plugin Android e o Robolectric atualizarem.

## Riscos aceitos e pendências

- O hash SHA-256 do Gradle foi calculado do arquivo baixado; não foi possível conferir com a página do fornecedor nesta rede.
- Sem `verification-metadata.xml`: as versões estão travadas, mas os hashes das dependências não.
- Drivers reais de Adreno, Mali e NPU não foram exercitados.
- Não há chave pública de catálogo definida. Sem ela, o engine só usa o catálogo embutido.
