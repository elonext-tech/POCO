# TG-002: conferência da auditoria (23/12/2026)

**CUMPRIDO**, com ressalvas. API 27, 30 e 36: 4 de 4 testes, `OK (4 tests)`, término normal, nenhum pulado.

1. Os arquivos não trazem a versão do Android nem o hash do APK. A ligação vem da pasta e do relato de quem executou.
2. O APK foi compilado às 19:11, antes do commit 62ff63a. O código de produção não mudou de 34153cf em diante; a auditoria não verificou se o APK contém exatamente o teste gravado.
3. Android 11: tentativas anteriores foram perdidas porque o sistema do emulador reiniciou, uma delas sem iniciar teste. A execução válida veio depois de apagar os dados e usar 2560 MB. A auditoria não viu os logs das quedas e não confirma que a causa seja só o emulador.
4. Emulador não comprova comportamento térmico, desempenho, POCO, MIUI nem HyperOS.

## Complemento de quem executou

SHA-256 do APK de teste usado nas três: `d7a9d36587449508a1d8dad2a32dfe7a448704fd07ee54239033843d9a3bc42e`. AVDs: a27, a30 e a36d. O relatório do Android 11 nas quedas dizia: `Blocked in handler on main thread`, processo `system_server`.
