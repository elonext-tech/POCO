# Conferência final, pilar 06 (energia e segurança), commit 22c9ffe

**Limite:** não tenho terminal, então não rodei `git diff` nem os testes. Li os trechos alterados de `TaskEnergyLedger.kt`, `BatteryController.kt`, `battery_physical.py` e os testes. Que nada mais mudou em `src/main` é declaração sua. A evidência confere: 187 e 60 aprovados, sem falha nem pulado, com data posterior ao commit.

- **G1: resolvido.** `CounterStep` usa o primeiro quarto das quedas, no mínimo a terceira menor. No teste há 16 quedas reais e 3 de 7 µAh: vale a quarta menor, que é o degrau real. Com a regra anterior valeria 7 e o teste falharia. Com menos de 16 quedas vistas a tolerância continua sendo de duas; o passo real deve ser conferido em BI-15.4.
- **G2: resolvido.** As propriedades são lidas antes de compilar. Sobram só os segundos entre escolher o aparelho e lê-las.
- **F1/D4:** aceito a correção do seu relato. A prova retirando só o `pump()` bate com o que li: sem ele, "y" fica na fila.

**Defeito novo: um, baixo (H1), `BatteryController.kt:210`.** Zerar `estimatedAt` em `stop()` permite que o perfil mude entre sessões durante a mesma descarga. Exemplo com capacidade real de 4.450 mAh: iniciar com 40,9%, lido como 40%, estima cerca de 4.550 e dá STANDARD; parar e iniciar com 40,0% estima 4.450 e dá COMPACT. Dentro de uma sessão não alterna, e nenhum limite do pilar 01 é ampliado. É tema de BI-10, do outro auditor. Pode ser aceito ou corrigido.

**Os vereditos da terceira conferência valem para 22c9ffe:**
- **BI-09, 14, 16 a 21 e 23:** aprovados. **BI-15:** aprovado, agora sem a ressalva G1. Os critérios físicos 09.4 e 15.4 seguem bloqueados.
- **BI-24:** 24.2 e 24.3 aprovados; 24.1 pendente (`host.json`); 24.4 bloqueado.
- **BI-25.1 e BI-25.4:** atendidos da minha parte. Nenhum achado grave ou médio meu está aberto. Falta o parecer do outro auditor.
- **BG-006:** **aprovado**, sem achado de segurança aberto. A ressalva G2 caiu.
- **Escopo:** **aprovado**, com H1 registrado.

Não aprovo os instrumentados com o APK final (BG-002), BI-24.1 nem os critérios físicos. Nova mudança em `src/main` exige nova conferência.
