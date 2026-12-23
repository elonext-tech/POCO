# Orquestração

Registro, regras de homologação, gate e painel. Python 3.11+, só biblioteca padrão, sem rede e sem chamada de IA.

## Como os dados funcionam

- `registry/events.jsonl` é a fonte: só recebe linhas novas, e cada evento traz o hash do anterior.
- `registry/state.json` é o resultado dos eventos, gravado de forma atômica. Se for perdido ou editado, é refeito a partir do checkpoint mais recente ou do início.
- `requirements.json`, `pillar.json`, `HANDOFF.md`, `ROADMAP.md` e `dashboard/data.js` são atualizados a cada comando que grava.
- `registry/local/` guarda trava, vagas de agentes e cache desta máquina. Fica fora do Git, assim como os checkpoints `-auto`.
- Um evento interrompido no meio é guardado em `registry/local/` e removido do log. Se o log foi adulterado no meio, os comandos de gravação recusam até ele ser recuperado do Git.

## Uso

```bash
# Tarefa
python3 -m orchestration task-start --agent mobile-engineer --title "Device Detector" --requirement PE-001.1
python3 -m orchestration task-finish T-0001 --suite core-unit --files-from-hook

# Testes: contagens lidas do XML do Gradle
python3 -m orchestration test-result --agent mobile-engineer --suite core-unit --environment host \
  --command "./gradlew :core:test" --junit "core/build/test-results/test/*.xml"

# Requisito: quem fez marca IMPLEMENTED ou TESTED; outro agente marca VERIFIED
python3 -m orchestration req-set PE-001.1 --agent mobile-engineer --state TESTED \
  --impl core/src/main/kotlin/Exemplo.kt --test core-unit::ExemploTest
python3 -m orchestration req-set PE-001.1 --agent quality-auditor --state VERIFIED --evidence unit:reports/exemplo.txt

# Evidência física
python3 -m orchestration req-set PG-001 --agent udp-testing --state VERIFIED \
  --evidence physical:reports/x8pro.json --device "POCO X8 Pro / fingerprint"

# Auditoria, bloqueio, checkpoint
python3 -m orchestration audit-record --auditor quality-auditor --scope PE-001 --verdict APPROVED \
  --findings "resumo" --evidence reports/audit-pe-001.md
python3 -m orchestration block --title "Sem aparelho físico" --component PE-010
python3 -m orchestration checkpoint --label marco-1
python3 -m orchestration restore                       # lista; passe o nome para restaurar
```

`req-apply lote.json --agent X` aplica uma lista de `{"id", "state", "implementation", "tests", "evidence", ...}`, tudo ou nada. Em `--test`, use `suite`, `suite::Classe` ou o nome completo da classe; a contagem por classe existe quando a suíte veio de `--junit`.

## Regras aplicadas pelo código

- `VERIFIED` exige implementação e evidência existentes, teste com execução registrada, zero falhas, zero pulados e verificador diferente de quem implementou. Se um arquivo some ou a suíte volta a falhar, o requisito deixa de contar.
- `needsPhysicalDevice` exige evidência `physical` com o aparelho informado.
- `PG-007` e `PG-008` são calculados da auditoria e da lista de `docs-set`.
- A auditoria do pilar perde validade se um requisito `PE-*` mudar depois dela.
- Tokens e minutos do Actions só aparecem quando informados em `task-update` ou `task-finish`.

## Limites conhecidos

- O nome do agente é declarado por quem chama o CLI. O código impede que o mesmo nome execute e audite, mas não prova a identidade.
- `owner-approve` pede confirmação à pessoa pelo hook do Claude Code. Fora do Claude Code essa confirmação não existe; confira o texto e a origem no registro.
- A cadeia de hash revela edição parcial. Quem reescrever log, trava e requisitos juntos só é percebido pelo histórico do Git e pelo hash fixado em `tests/orchestration/test_registry.py`.
