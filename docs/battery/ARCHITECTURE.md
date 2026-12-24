# Arquitetura do Battery Intelligence

O pilar decide quanto trabalho de IA a bateria sustenta agora. `battery-core` decide, em Kotlin puro; `battery` lê o Android.

```mermaid
flowchart TB
  subgraph android["battery (Android)"]
    BM["BatteryManager, PowerManager,<br/>UsageStatsManager"]
    EV["Avisos de carregador, economia e sono"]
    PLAT["AndroidBatteryPlatform<br/>BI-02, 13"]
    JOB["JobInfo.energy<br/>BI-17"]
    BM --> PLAT
    EV --> PLAT
  end
  subgraph core["battery-core (sem Android)"]
    SENS["sensing<br/>validade, carga, nível<br/>BI-04 a 06"]
    METER["meter<br/>consumo, autonomia, energia por tarefa<br/>BI-07 a 09"]
    CTRL["BatteryController<br/>BI-01, 03, 12"]
    PROF["EnergyProfiles e EnergyBudget<br/>BI-10, 11"]
    OPT["EnergyOptimizer e AcceleratorEnergyGovernor<br/>BI-14, 15"]
    BG["EnergyScheduler, ChargingWindow, WakeupGovernor<br/>BI-16 a 18"]
    CRIT["CriticalBatteryGuard<br/>BI-23"]
    POL["policy<br/>contratos de voz, visão e rede<br/>BI-19 a 21"]
    DIAG["diagnóstico e medição<br/>BI-24"]
    SENS --> CTRL
    METER --> CTRL
    PROF --> CTRL
    CTRL --> OPT
    CTRL --> BG
    CTRL --> CRIT
    CTRL --> DIAG
  end
  PLAT --> SENS
  PLAT --> METER
  P1["Pilar 01<br/>POCO Engine"] --> P5["Pilar 05<br/>MemoryHost"] --> P4["Pilar 04<br/>ThermalHost"] --> HOST["BatteryHost<br/>BI-22"]
  CTRL --> HOST
  HOST --> P2["Pilar 02<br/>Neural Engine"]
  HOST --> P3["Pilar 03<br/>Instant Response"]
```

## Decisões

- **Piora na hora, melhora aos poucos.** Um nível pior vale na mesma leitura. Melhorar exige 2 pontos de folga e 30 s seguidos por degrau. A exceção é a primeira leitura comprovada depois de 30 s ou mais parado, que vale direto.
- **Falta de leitura não é bateria cheia.** Sem leitura confiável, o nível é desconhecido e tem o cuidado do nível de atenção; um nível baixo ou crítico continua valendo. Com sinais que se desmentem, um nível normal vira desconhecido.
- **Estar na tomada não é carregar.** Se a carga cai com o cabo ligado, o aparelho é tratado como fora da tomada.
- **Nada em repouso.** Em nível estável e sem trabalho não há espera agendada; os avisos do Android bastam. Com trabalho, há uma leitura a cada 30 ou 60 s. Na tomada com nível reduzido, uma por minuto até o nível normalizar, exceto quando só a economia de bateria segura o nível. Com fila esperando, uma a cada 5 min, ou no intervalo do nível se for maior, porque nem toda condição tem aviso do Android.
- **Consumo só do medidor da bateria.** A conta é a queda do contador de carga vezes a tensão média, ou a queda do contador de energia. O valor é do aparelho inteiro, tela incluída, e nunca é dividido por componente.
- **Nenhum motor é dito mais econômico sem prova.** A ordem dos motores só muda com três medições de cada lado, no próprio aparelho e no mesmo nível, e diferença maior que o erro do contador.
- **Comando rápido passa direto.** Pedido crítico e leve não espera leitura nem é recusado por causa da bateria.
- **Uma só contagem de vagas.** O `BatteryHost` usa a admissão do POCO Engine e confere se o que a bateria retirou continua livre.
- **Nenhuma mudança no código dos pilares 01 a 05.**
