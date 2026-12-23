# Schema de capacidades (versão 1)

```json
{
  "id": "gpu.vulkan", "name": "Vulkan", "category": "GPU", "state": "VERIFIED",
  "source": "etapa OPERATION_VERIFIED", "confidence": "HIGH", "evidence": "fill_buffer_ok",
  "version": "1.3.0", "lastCheckedMs": 0, "restrictions": [], "fallback": "CPU"
}
```

| Estado | Significado | Pode ser usado? |
|---|---|---|
| UNKNOWN | Não foi possível saber | não |
| REPORTED | Informado por fabricante ou catálogo | não, é apenas indício |
| DETECTED | Lido do sistema em execução | sim |
| VERIFIED | Operação executada com resultado conferido; exige `evidence` | sim |
| UNAVAILABLE | O sistema respondeu que não existe | não |
| BLOCKED | Acesso negado | não |
| ERROR | A consulta ou a operação falhou | não |

Regras do construtor: identificador em minúsculas; confiança só em estados com informação; VERIFIED sem evidência é recusado.

Prefixos: `device.` `soc.` `cpu.` `gpu.` `npu.` `memory.` `storage.` `abi.` `oem.` `android.` `permission.` `audio.` `camera.` `sensor.` `runtime.<backend>.<operação>`.

O registro publica `CapabilitySnapshot` (schemaVersion, revision, items) por `StateFlow`. Cada publicação é uma única troca atômica. Leitura de versões antigas passa por `SchemaMigrations`; versões futuras são recusadas e o perfil é refeito.
