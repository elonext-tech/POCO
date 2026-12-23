# Arquitetura do Thermal Control

O pilar decide quanto trabalho de IA o aparelho sustenta agora. `thermal-core` decide, em Kotlin puro; `thermal` lê o Android.

```mermaid
flowchart TB
  subgraph android["thermal (Android)"]
    PM["PowerManager<br/>estado, margem, limiares"]
    BAT["Aviso fixo da bateria"]
    HINT["PerformanceHintManager"]
    PLAT["AndroidThermalPlatform<br/>TC-02, 03, 05, 22"]
    PM --> PLAT
    BAT --> PLAT
    HINT --> PLAT
  end
  subgraph core["thermal-core (sem Android)"]
    SENS["sensing<br/>confiança, tendência, risco, amostragem<br/>TC-04, 06 a 09"]
    CTRL["ThermalController<br/>TC-01"]
    SM["Máquina de estados e recuperação<br/>TC-11, 20"]
    GOV["Orçamento por perfil<br/>TC-10, 12"]
    WORK["CPU, GPU, NPU e inferência<br/>TC-13 a 16"]
    COORD["Coordenador, segundo plano, emergência<br/>TC-18, 19, 21"]
    DIAG["Diagnóstico e medição<br/>TC-23, 24"]
    SENS --> CTRL --> SM --> GOV --> WORK
    GOV --> COORD
    CTRL --> DIAG
  end
  PLAT --> SENS
  HOST["ThermalHost<br/>TC-17"]
  GOV --> HOST
  P1["Pilar 01<br/>POCO Engine"] --> HOST
  HOST --> P2["Pilar 02<br/>Neural Engine"]
  HOST --> P3["Pilar 03<br/>Instant Response"]
```

## Do sinal ao limite

```mermaid
sequenceDiagram
  participant A as Android
  participant C as ThermalController
  participant M as Máquina de estados
  participant G as Orçamento
  participant W as Trabalho em curso
  A->>C: estado térmico (ouvinte)
  C->>C: confere horário, validade e contradição
  C->>M: risco e motivos
  M-->>C: nível (sobe na hora, desce um por vez)
  C->>G: nível e recuperação
  C->>W: cancela o que é pesado, se crítico
  C-->>W: novos limites para os próximos pedidos
```

## Níveis

```mermaid
stateDiagram-v2
  [*] --> Desconhecido
  Desconhecido --> Normal: primeira leitura confiável
  Normal --> Atenção: na hora
  Atenção --> Moderado: na hora
  Moderado --> Elevado: na hora
  Elevado --> Crítico: na hora
  Crítico --> Emergência: na hora
  Emergência --> Crítico: 30 s estáveis
  Crítico --> Elevado: 30 s estáveis
  Elevado --> Moderado: 30 s estáveis
  Moderado --> Atenção: 30 s estáveis
  Atenção --> Normal: 30 s estáveis
```

O aumento pode saltar níveis. Desconhecido tem os limites do moderado. Perder a leitura em elevado ou acima não reduz o nível.

Na recuperação, memória, simultaneidade, threads e trabalho pesado voltam em quatro etapas (40, 60, 80 e 100%). GPU e NPU voltam só no fim. Prazo, contexto, tamanho da resposta e pausas seguem o nível, que desce um por vez.

## Decisões

- **Só reduz.** O ajuste passa por `ResourcePolicy.restrict`, do pilar 01, que toma o menor valor de cada campo.
- **Contagem única.** O `ThermalHost` usa o governador do pilar 01 e nunca mantém contagem paralela. Para aplicar um teto menor, confere se as vagas retiradas continuam livres e as devolve em seguida.
- **Sem consulta em repouso.** O estado chega por ouvinte. A margem só é consultada com trabalho ou calor, no máximo uma vez a cada 10 s.
- **Uma espera por vez.** O controlador mantém no máximo uma corrotina em espera. Parado ou em repouso normal, nenhuma.
- **Nenhum limite em graus.** Não há evidência de um limite que sirva para todos os aparelhos.
