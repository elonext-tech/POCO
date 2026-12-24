# Compatibilidade

Nenhum aparelho POCO físico foi testado neste pilar. A coluna "Uso" descreve o código; a comprovação em aparelho está pendente.

| Recurso do Android | Desde | Uso | Sem ele |
|---|---|---|---|
| Carga, estado, fonte e tensão | todas | nível e fase da carga | nível desconhecido |
| Contador de carga ou de energia | todas, se o fabricante informar | consumo, autonomia e perfil | consumo vazio, com o motivo; autonomia só pela porcentagem |
| Corrente instantânea | todas | só informativa: unidade e sinal variam por fabricante | campo vazio |
| Economia de bateria e sono profundo | todas | nível baixo; segundo plano espera | campo vazio |
| Aviso de bateria baixa na leitura | 9 (API 28) | ao menos nível baixo fora da tomada | vale a porcentagem |
| Tempo até completar a carga | 9 (API 28) | janela de carga | resposta "desconhecido" |
| Classe de uso e restrição de segundo plano | 9 (API 28) | segundo plano espera | campo vazio |
| Tempo restante previsto pelo Android | 12 (API 31) | só no diagnóstico | campo vazio |
| Sono leve | 13 (API 33) | segundo plano espera | campo vazio |

## Famílias

O perfil vem da capacidade estimada, dos núcleos e da memória, nunca do nome C, M, X ou F. Os limites são ponto de partida, sem calibração em aparelho, e cada perfil declara isso.

| Perfil | Quando | Atenção | Baixo | Crítico |
|---|---|---|---|---|
| Compacto | falta dado, menos de 4.500 mAh, 8 núcleos ou 3,5 GB | 35% | 20% | 7% |
| Médio | a partir de 4.500 mAh, 8 núcleos e 3,5 GB | 30% | 15% | 5% |
| Amplo | a partir de 5.500 mAh, 8 núcleos e 7 GB | 25% | 15% | 5% |

## MIUI e HyperOS

- O código não consulta serviço nem ajuste próprio da interface, e não pede para sair da otimização de bateria.
- **A conferir em aparelho:** com limite de carga em 80%, o sistema pode informar "cheia" abaixo de 90%. O pilar trata isso como sinais que se desmentem e fica no nível desconhecido, mais cauteloso, enquanto o cabo estiver ligado (BI-06.4).
- O encerramento agressivo em segundo plano não pode ser impedido por um aplicativo (BI-13.4).
