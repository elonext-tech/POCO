# Relatório de testes do Instant Response

Gerado por `tools/report/neural_tests.py` a partir do registro. **Nenhuma suíte rodou em aparelho POCO físico.** Teste pulado não conta como aprovado.

| Suíte | Ambiente | Aprovados | Falhas | Pulados | Commit | Evidência |
|---|---|---|---|---|---|---|

## Por classe

## Como repetir

```bash
./gradlew :instant-core:test :instant:testDebugUnitTest :instant:lintRelease -Ppoco.instant.report=build/instant
python3 tools/homologation/instant_physical.py --rehearsal   # emulador ligado
```

Os conjuntos de avaliação de linguagem ficam em `tests/instant/` e foram escritos por quem não viu a implementação.
