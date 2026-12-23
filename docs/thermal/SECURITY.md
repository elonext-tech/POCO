# Segurança e privacidade

- Nenhuma permissão: o módulo não declara manifesto, e um teste recusa root, comando de sistema e frequência no código.
- Sem root, comando de sistema, arquivo de `/sys`, API oculta ou alteração de frequência. As proteções do fabricante continuam no comando.
- O diagnóstico fica na memória do processo. Não é gravado nem enviado.
- A exportação não traz nome de trabalho, texto de pedido, modelo do aparelho nem identificador. Trabalho adiado aparece só como quantidade.
- Mensagens de exceção do sistema não são copiadas; as limitações são frases fixas.
- Funciona sem internet e sem dependência nova.

| Risco | Tratamento |
|---|---|
| Sensor ausente, `NaN` ou antigo tratado como frio | nível desconhecido, com limites conservadores |
| Trabalho que ignora o cancelamento | continua contado em `emergency.stuck()` e ocupa o recurso até parar |
| Aplicativo que não usa o `ThermalHost` | o pilar 01 ainda aplica o corte dele; o reforço térmico não alcança esse trabalho |
| Sensor que some durante calor alto | o nível fica onde estava até uma leitura confiável mostrar melhora; não há liberação por tempo |
| Sondagem de vagas | dura microssegundos; quem usa o POCO Engine direto pode receber uma recusa nesse intervalo, e o Instant Response tenta de novo |
| Ouvinte esquecido | removido em `stop()` e `close()`; evento atrasado é ignorado |

## Achados baixos em aberto

A auditoria de segurança (`reports/thermal/audit/auditoria-3-final-e-seguranca.md`) não encontrou achado grave nem médio. Os três abaixo exigem código que já esteja dentro do aplicativo:

- S1: uma política com o texto de restrição do Thermal Control forjado escapa do corte percentual de memória e prazo. Simultaneidade, trabalho pesado, prioridade e aceleradores continuam limitados.
- S2: `EmergencyGuard.onLevel` é público; quem o chamar pode bloquear tarefas até a próxima mudança de limites. Não consegue liberar trabalho.
- S3: a espera por recurso e os registros de atividade não têm teto de quantidade.
