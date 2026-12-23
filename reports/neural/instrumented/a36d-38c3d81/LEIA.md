# BUG-0001 no Android 16 (API 36, 2,5 GB, página de 4 KB), emulador

Mesmo emulador ligado, um APK depois do outro. O cache de arquivos foi apagado depois da instalação e logo antes de abrir o app, que é a condição do defeito.

| Código | Horário (UTC) | Resultado |
|---|---|---|
| antigo, `b6db695` | 17:06 a 17:14 | **REPROVADO 2**: `digits-cnn-fp32` com TIMEOUT acima de 442 ms, `digits-mlp-int8` com prazo do pedido esgotado; os outros quatro só saíram pela referência em Kotlin |
| corrigido, `38c3d81` | 17:16 a 17:19 | **APROVADO 6 modelos**, com o motor LiteRT, mas sem prova de que o XNNPACK recebeu os nós (`efetivo=[]` nas 144 execuções) |

O antigo está em `../a36d-b6db695/frio-1`, o corrigido em `frio-1`.

## Esta comparação não prova o BUG-0001

A auditoria independente (`reports/neural/audit/bug-0001-3.md`) mostrou que, na rodada do código antigo, a política ficou conservadora e só liberou `CPU_BASIC`. O LiteRT não foi tentado nos pedidos, então as duas falhas são lentidão do emulador, não o defeito. A falha real do código antigo está em `../a36-807f116/tentativa-1-reprovada`.

## Limites desta prova

- Uma rodada de cada código, a do antigo primeiro. A carga do sistema pode ter ajudado a segunda. Nas APIs 27 e 30 o código corrigido passou em 3 de 3 rodadas com cache frio.
- O Android 16 emulado reiniciava a cada 3 minutos, porque o vigia do próprio sistema vencia sem aceleração de hardware. Para ele ficar de pé foram usados 3 núcleos e `ro.hw_timeout_multiplier=20`, que alonga prazos do Android. Os prazos do Neural Engine não usam essa propriedade.
- As tentativas anteriores a isso não chegaram a instalar o app (`nao-instalou/`). Não são resultado do Neural Engine, nem a favor nem contra. Entre elas está a imagem com página de 16 KB, que **não foi repetida** com o código corrigido.

## Segunda rodada do código corrigido (`frio-2`, 17:28 a 17:33)

APROVADO 6 modelos, mas a política ficou conservadora e só liberou `CPU_BASIC`: tudo rodou na CPU de referência e o LiteRT não foi tentado. Mostra que a alternativa por CPU funciona. **Não conta** para encerrar o BUG-0001, que segue com 1 rodada válida das 3 pedidas pela auditoria.
