# Pilar 01: POCO Engine

Fundação universal do ELONEXT para a família POCO: identifica aparelho, hardware e sistema, registra capacidades e escolhe configuração e fallback seguros. Único pilar liberado.

- `requirements.json`: 25 componentes com o critério do proprietário, os subcritérios e os 9 portões do pilar (`PG-*`). O texto está travado por hash; estados e provas entram só por `python3 -m orchestration req-set`.
- `ai-labs-plan.json`: resultado real do planejador do AI-LABS para esta tarefa.
- `pillar.json`: metadados. `status`, `approval` e `history` são copiados do registro.

Um subcritério só fica `VERIFIED` com implementação e evidência existentes, testes sem falha e sem pulados e um verificador diferente do executor. Os marcados com aparelho físico exigem evidência `physical`.

| Id | Componente | Subcritérios | Aparelho físico |
|---|---|---|---|
| PE-001 | Device Detector | 6 | não |
| PE-002 | Hardware Profiler | 4 | não |
| PE-003 | SoC Detector | 3 | não |
| PE-004 | CPU Profiler | 4 | não |
| PE-005 | GPU Detector | 3 | não |
| PE-006 | NPU Detector | 3 | não |
| PE-007 | RAM Profiler | 3 | não |
| PE-008 | Storage Profiler | 3 | não |
| PE-009 | Android Detector | 3 | não |
| PE-010 | HyperOS Adapter | 3 | sim |
| PE-011 | MIUI Adapter | 3 | não |
| PE-012 | ABI Manager | 3 | não |
| PE-013 | Capability Registry | 4 | não |
| PE-014 | Compatibility Database | 4 | não |
| PE-015 | Performance Profiler | 3 | sim |
| PE-016 | Adaptive Configuration | 4 | não |
| PE-017 | Resource Policy Engine | 3 | não |
| PE-018 | Runtime Selector | 3 | não |
| PE-019 | Safe Fallback | 3 | não |
| PE-020 | System Monitor | 3 | sim |
| PE-021 | Permission Detector | 3 | não |
| PE-022 | Hardware Abstraction | 3 | não |
| PE-023 | Diagnostic Engine | 3 | não |
| PE-024 | Future Device Support | 4 | não |
| PE-025 | Validation Engine | 3 | não |

`PG-007` (revisão independente) e `PG-008` (15 documentos) são calculados: o primeiro vem de `audit-record`, o segundo da lista declarada em `docs-set`.
