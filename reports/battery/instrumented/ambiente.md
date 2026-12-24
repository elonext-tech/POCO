# Estado do emulador nas execuções finais

APK das três versões: `8fe02b73b69b014a9fa46ee318c47ee1b20a3085affc22133be9b67bd353b5ac`, compilado do commit 22c9ffe. Os arquivos trazem o commit do repositório na hora da execução; `battery/src` e `battery-core/src` são os mesmos de 22c9ffe. Emulação completa por software, sem aceleração.

| Versão | Início do Android | `system_server` antes e depois dos testes |
|---|---|---|
| API 27 | normal | 1557 e 1557 |
| API 30 | normal, com `anr_show_background=1` depois do início | 543 e 543 |
| API 36 | framework parado e iniciado de forma controlada, com `ro.hw_timeout_multiplier=20` | 747 e 747 |

O APK de teste inclui bibliotecas nativas x86_64 (`-Ppoco.emulator=true`). As rodadas anteriores às correções da auditoria também passaram e foram substituídas por estas.
