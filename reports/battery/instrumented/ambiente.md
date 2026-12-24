# Estado do emulador nas execuções finais

APK das três versões: `35b6c5cef8dfc0d18379f9824fe82b3bd0d47502bae0e969bf45d109784fd042`, compilado do commit b8c79bb. Os arquivos trazem o commit do repositório na hora da execução; `battery/src` e `battery-core/src` são os mesmos de b8c79bb. Emulação completa por software, sem aceleração. O APK de teste inclui bibliotecas nativas x86_64 (`-Ppoco.emulator=true`).

| Versão | Início do Android | `system_server` antes e depois dos testes |
|---|---|---|
| API 27 | a primeira instalação do APK não respondeu em 4 min e foi repetida; o PID alto indica que o sistema reiniciou antes dos testes, por motivo não apurado | 2465 e 2465 |
| API 30 | normal, com `anr_show_background=1` depois do início | 540 e 540 |
| API 36 | framework parado e iniciado de forma controlada, com `ro.hw_timeout_multiplier=20` | 740 e 740 |
