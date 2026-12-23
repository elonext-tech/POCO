# Compatibilidade

Nenhum aparelho POCO físico foi testado neste pilar. A coluna "Uso" descreve o código; a comprovação em aparelho está pendente.

| Recurso do Android | Desde | Uso | Sem ele |
|---|---|---|---|
| Estado térmico e ouvinte | 10 (API 29) | sinal principal | nível desconhecido, limites conservadores |
| Margem térmica (`getThermalHeadroom`) | 11 (API 30) | previsão de 10 s | sem previsão |
| Limiares da margem | 15 (API 35) | interpretam a margem | limiar oficial 1,0 e cautela própria em 0,85 e 0,95 |
| `PerformanceHintManager` | 12 (API 31) | dicas ao agendador, quando a sessão é criada | trabalho segue sem dicas |
| Preferência por eficiência | 15 (API 35) | sessão de dicas | ignorada |
| Temperatura da bateria | todas | contexto e tendência | ausente |

No Android 8.1 e 9 não existe estado térmico público: o aparelho fica em desconhecido, com os limites do nível moderado.

## Famílias

C, M, X e F são os perfis do pilar 02. A letra vem da memória, dos núcleos e dos aceleradores comprovados, não do nome comercial. Sem essas informações, vale o C.

## MIUI e HyperOS

O código não consulta serviço nem ajuste próprio da interface. Um serviço térmico que falha ou recusa o ouvinte vira limitação registrada. O comportamento real nas duas interfaces aguarda homologação.
