# Checkpoint do aplicativo

- **Objetivo:** APK do ELONEXT funcional e integrado para o POCO X8 Pro 8 GB.
- **Branch:** `claude/beautiful-cannon-i7wcnt`. O último commit é o topo do branch.
- **main:** `4c690bd`, pilares 01 a 06. O aplicativo e o pilar 07 ainda não estão nela; merge exige ordem do proprietário.
- **Integrado no APK:** ELONEXT ULTRA 0.11.0 (`app/`, `assistant/`) com os pilares 01, 04, 05 e 06 (`PocoRuntime.kt`) e a leitura do pilar 03 (`InstantWords.kt`).
- **Fora do APK, como biblioteca:** pilares 02 e 07. O motivo está em `app/README.md`.
- **Testes:** 2.743 no computador, 0 falhas, 51 pulados (`reports/app/BUILD.md`). Cenários no emulador API 36: `docs/app/HOMOLOGACAO.md`.
- **Pendente:** homologação no aparelho, assinatura com a chave atual, revisão independente, critérios físicos dos pilares, avaliação final do pilar 07 com voz real.
- **Bloqueios:** nenhum POCO ligado; chave de assinatura só com o proprietário; modelos e voz só rodam em arm64.
- **Próxima ação:** instalar o APK de homologação no POCO e seguir os 12 passos de `docs/app/HOMOLOGACAO.md`. O tempo até a primeira palavra e a memória com o modelo 2B decidem os próximos ajustes.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

```bash
./gradlew :assistant:intelligence-core:test
```

Emulador: acrescente `-Ppoco.emulator=true` para incluir x86_64. Sem isso o APK só instala em arm64.
