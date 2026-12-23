# Especificação do pilar 04

Resumo do pedido do proprietário de 23/12/2026. Os 25 componentes, o texto de cada um e os 100 critérios estão em `requirements.json`, travados por hash antes da implementação; 10 deles exigem aparelho físico.

O controlador térmico decide quanto trabalho de IA o aparelho sustenta agora. Regras fixas:

- só reduz: nunca amplia um limite do POCO Engine, do Neural Engine ou do Android;
- falta de leitura não é temperatura segura;
- funciona sem internet, sem permissão nova, sem root e sem outro modelo de IA;
- comandos simples do pilar 03 continuam em qualquer nível;
- redução que possa mudar uma resposta é informada, nunca silenciosa;
- número de emulador ou computador não é temperatura, energia nem desempenho de aparelho.

Encaixes para os pilares 05, 06, 17 e 18 existem só como contrato. Pilar 05 não foi iniciado.
