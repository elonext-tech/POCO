# Encerramento da auditoria: pilares 02 e 03 (código `38c3d81`)

**IG-007: CUMPRE, com ressalva.** Testes de computador sem falha (núcleo 321, motor 231, neural 181). Instrumentados do Neural Engine: 10 de 10 nas APIs 27, 30 e 36. Ressalva: BUG-0002 (falta de prova do XNNPACK sob carga) está aberto, sem causa conhecida; os modelos responderam certo. Nos instrumentados da API 36 a prova apareceu em 10 de 10 aberturas, então a falha não é fixa nessa API.

**NG-005: CUMPRE.** `docs/neural/COMPATIBILITY.md` bate com as provas, declara os dois defeitos e a imagem de 16 KB não repetida. A frase dos testes foi corrigida e não restam campos por preencher.

**Contagem do pilar 03:** CUMPRE 79; PENDENTE_REGISTRO 1 (IG-009: `docs/instant/TESTS.md` ainda sem linhas); NAO_CUMPRE 3; FISICO 7. Total 90.

**Pilar 03: NÃO APROVADO.** Faltam IR-002.4 (92,02% e 95,13%, meta 98%), IR-024.3 (abrir telas: P95 de 1.045 ms) e IG-008. Os 7 critérios físicos exigem aparelho real.

**Pilar 02, parte não física: NÃO APROVADO.** O BUG-0001 é obrigatório e segue aberto. Para encerrar: pelo menos 3 rodadas frias na API 36 com o LiteRT no orçamento e sem `ADMISSION_REFUSED` (há 1 aprovada), de preferência também na imagem de 16 KB.

Limites: li os resultados gravados, não reexecutei suítes. A API 36 rodou em emulador de 4 KB, com `ro.hw_timeout_multiplier=20`.
