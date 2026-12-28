# ELONEXT POCO CORE

Fundação tecnológica do ELONEXT para aparelhos POCO, em 20 pilares. O **pilar 01, POCO Engine**, está em homologação; os pilares **02, Neural Engine**, **03, Instant Response**, **04, Thermal Control**, **05, Smart RAM**, **06, Battery Intelligence**, e **07, Voice Engine**, foram antecipados pelo proprietário só para desenvolvimento.

## Começar

1. `python3 -m orchestration handoff --short` mostra o pilar, o progresso e a próxima ação. O completo está em `HANDOFF.md`.
2. Abra só o componente em foco em `pillars/<pilar>/requirements.json`. Skills e detalhes entram sob demanda.
3. Não refaça o que está aprovado sem motivo técnico registrado.

## Regras

- Um pilar por vez. Os pilares 02 a 07 estão ANTICIPATED: aceitam desenvolvimento, mas não gate nem aprovação antes da aprovação dos anteriores. A `main` recebeu os pilares 01 a 06 em 24/12/2026 por ordem do proprietário; isso não aprova nenhum deles, e novo merge exige outra ordem dele. Pilares novos partem da `main`. O 08 e os seguintes estão LOCKED; quem libera é o `gate`, com a aprovação do proprietário.
- Critérios são travados por hash. Não altere id, título, obrigatoriedade nem exigência de aparelho físico.
- Quem executa não verifica, audita nem aprova o próprio trabalho.
- Nenhum resultado inventado. Teste pulado não é aprovado, tarefa bloqueada não é concluída, medição em host ou emulador não é desempenho de POCO.
- Implementação e homologação são porcentagens diferentes; nunca as misture.
- `registry/`, `requirements.json` e os campos `status`, `approval` e `history` de `pillar.json` só mudam pelo CLI.
- Aprovação do proprietário exige o texto literal dele. Nenhum agente aprova em seu lugar.
- Não modifique o JARVIS antigo nem o ELONEXT em produção.
- Sem segredos no repositório. Não colete IMEI, número de série, MAC nem dado pessoal.
- Sem release, assinatura ou APK comercial durante os pilares.
- No máximo 4 agentes simultâneos. Teste local e incremental; GitHub Actions só em marcos.

## Comandos

```bash
./gradlew :core:test :engine:testDebugUnitTest :engine:assembleRelease
./gradlew :neural-core:test :neural:testDebugUnitTest :neural:assembleRelease   # pilar 02
./gradlew :instant-core:test :instant:testDebugUnitTest :instant:assembleRelease   # pilar 03
./gradlew :thermal-core:test :thermal:testDebugUnitTest :thermal:assembleRelease   # pilar 04
./gradlew :memory-core:test :memory:testDebugUnitTest :memory:assembleRelease   # pilar 05
./gradlew :battery-core:test :battery:testDebugUnitTest :battery:assembleRelease   # pilar 06
./gradlew :voice-core:test :voice-onnx:test :voice:testDebugUnitTest :voice:assembleRelease   # pilar 07
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug   # aplicativo; estado em CHECKPOINT.md
python3 -m unittest discover -s tests/orchestration
bash scripts/verify.sh
python3 -m orchestration --help        # todos os comandos
python3 -m orchestration progress      # implementação e homologação
python3 -m orchestration gate          # o que falta para o próximo pilar
python3 -m orchestration validate      # integridade do registro
python3 -m orchestration dashboard-serve
```

Papéis dos agentes: `AGENTS.md`. Ferramentas da máquina: `docs/ENVIRONMENT.md`. Registro: `orchestration/README.md`.
