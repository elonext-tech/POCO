# Estado do emulador nas execuções finais

APK das três versões: `aa6f95721e29a26ec1b725c894b2efe90694f7beaa6e61087c5b37d76ded792e`, do commit 104afd2.

| Versão | Início do Android | `system_server` antes e depois dos testes |
|---|---|---|
| API 27 | normal | não registrado |
| API 30 | limpo, com `anr_show_background=1` | 552 e 552 |
| API 36 | framework parado e iniciado de forma controlada, com `ro.hw_timeout_multiplier=20` | 2411 e 2411 |

## API 36: tentativas em que nenhum teste rodou

Os registros guardados mostram três encerramentos: o vigia do Android derrubou o `system_server` depois de 68, 69 e 76 s de bloqueio no início. Às 23:03 há um quarto bloqueio, sem linha de encerramento. O registro da primeira tentativa não foi guardado. O log completo da execução final aprovada também não: os valores da tabela vêm da saída do roteiro. O Smart RAM não estava em execução.

```
12-23 22:47:01.201 I/watchdog(  727): Blocked in handler on main thread (main) for 68s
12-23 22:48:30.388 W/Watchdog(  727): *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 68s
12-23 22:51:35.659 I/watchdog( 1430): Blocked in handler on main thread (main) for 69s
12-23 22:53:52.781 W/Watchdog( 1430): *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 69s
12-23 23:03:39.441 I/watchdog(  720): Blocked in handler on main thread (main) for 67s
12-23 23:09:22.957 I/watchdog( 1583): Blocked in handler on main thread (main) for 76s
12-23 23:10:07.868 W/Watchdog( 1583): *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 76s
```

## API 30: por que o sistema reiniciava

Houve também uma execução das 21:33 às 21:35, sem resultado final. A tentativa das 21:25, em que 3 testes falharam, não tem o registro do sistema guardado.

```
12-23 22:05:48.250 I/am_anr  (  549): [0,965,com.android.networkstack.process,680050253,executing service com.android.networkstack.tethering/.TetheringService]
12-23 22:05:50.379 E/ActivityManager(  549): ANR in com.android.networkstack.process
12-23 22:05:51.714 E/AndroidRuntime(  549): *** FATAL EXCEPTION IN SYSTEM PROCESS: WifiHandlerThread
12-23 22:05:51.714 E/AndroidRuntime(  549): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:52.100 I/am_crash(  549): [549,0,system_server,-1,android.os.DeadSystemException,android.os.DeadSystemException,NetworkStackClient.java,169]
12-23 22:05:57.143 E/DictionaryFacilitatorImpl( 1357): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.211 E/AndroidRuntime( 1314): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.219 E/AndroidRuntime( 1062): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.370 E/AndroidRuntime( 1357): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.371 E/AndroidRuntime( 1456): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.401 E/AndroidRuntime( 1342): DeadSystemException: The system died; earlier logs will point to the root cause
12-23 22:05:57.798 E/AndroidRuntime(  783): DeadSystemException: The system died; earlier logs will point to the root cause
```
