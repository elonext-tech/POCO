# Limitações do HyperOS e da MIUI

Nada aqui foi confirmado em aparelho físico. O texto separa o que o engine lê do que não tem API pública.

| Item | Como o engine trata | Estado quando não há dado |
|---|---|---|
| Versão do HyperOS | `ro.mi.os.version.*` e incremental `OS…` | UNKNOWN; V816 identifica HyperOS sem inventar a versão |
| Versão da MIUI | `ro.miui.ui.version.*` e incremental `V…` | UNKNOWN |
| Região da ROM | sufixo do incremental | UNKNOWN |
| Otimização de bateria | `PowerManager.isIgnoringBatteryOptimizations` | UNKNOWN |
| Restrição em segundo plano | `ActivityManager.isBackgroundRestricted` (API 28+) | UNKNOWN |
| Grupo de uso | `UsageStatsManager.getAppStandbyBucket` (API 28+) | UNKNOWN |
| Início automático | sem API pública; o usuário recebe a orientação do caminho | sempre UNKNOWN |
| Limpeza ao bloquear a tela | sem API pública | sempre UNKNOWN |
| Forçar parada | nada roda até o usuário reabrir o aplicativo | não contornado |

O engine não tenta burlar nenhuma dessas proteções. Recursos em segundo plano dos próximos pilares precisam guardar estado e retomar quando o sistema permitir.
