# Tecnologias

| Tecnologia | Uso | Situação |
|---|---|---|
| Kotlin, corrotinas, serialização | já no projeto | sem versão nova |
| `BatteryManager`, `PowerManager`, `UsageStatsManager`, `ActivityManager` | leitura sem permissão | APIs públicas; cada chamada só na versão em que existe |
| `JobInfo.Builder` | condições de carga e bateria | só preenche; quem agenda é o aplicativo |
| LiteRT | inferência real nos testes de integração | motor do pilar 02, reaproveitado |
| WorkManager | referência | não incluído: `JobInfo` já cobre as condições |
| `BATTERY_STATS`, `PowerProfile`, `/sys/class/power_supply` | referência | não usados: exigem permissão restrita, API oculta ou root |
| `dumpsys batterystats` e Perfetto | roteiro físico | não executados: dependem de aparelho |

Nenhuma biblioteca foi acrescentada e nenhum modelo foi baixado ou convertido.
