# Compatibilidade

Nenhum aparelho POCO físico foi testado neste pilar. A coluna "Uso" descreve o código; a comprovação em aparelho está pendente.

| Recurso do Android | Desde | Uso | Sem ele |
|---|---|---|---|
| `getMemoryInfo` | todas | RAM física, disponível e limite do sistema | nível desconhecido, orçamento de até 32 MB |
| PSS e RSS do processo | todas | só a pedido, com intervalo mínimo | campo vazio |
| Avisos `onTrimMemory` durante o uso | até o Android 13 (API 33) | sobem o nível na hora | veja abaixo |
| Avisos de tela oculta e segundo plano | todas | soltam caches, buffers e modelos ociosos | nada é solto por aviso |
| Motivo de encerramento | 11 (API 30) | informa falta de memória na retomada | sem histórico |

A partir do Android 14 o sistema só envia os avisos de tela oculta e segundo plano. A pressão causada por outros aplicativos aparece na leitura feita antes de cada reserva pesada ou, com reserva ativa, em até 30 s.

Nem todo aparelho informa encerramento por falta de memória. Quando só há um sinal genérico, ele é contado à parte, como incerto.

## Famílias

O perfil vem da memória que o aparelho informa, não do nome C, M, X ou F: uma mesma família tem aparelhos de 2 a 16 GB. Os percentuais são ponto de partida, sem calibração em aparelho (SR-05.4). Abaixo de 2,6 GB, com heap pequeno ou marca de pouca RAM, nenhum modelo pesado é aceito.

## MIUI e HyperOS

O código não consulta serviço nem ajuste próprio da interface. A expansão virtual de memória aparece como swap e não aumenta o orçamento. O encerramento agressivo em segundo plano não pode ser impedido por um aplicativo; o pilar reduz o que ocupa e retoma com o mínimo. O comportamento real aguarda homologação.
